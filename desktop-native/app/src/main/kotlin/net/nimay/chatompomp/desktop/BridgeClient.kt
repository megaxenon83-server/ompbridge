package net.nimay.chatompomp.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * A pairing: which bridge, the bearer token, and — when the bridge offers TLS —
 * the SHA-256 fingerprint of its self-signed certificate. The app accepts only
 * that certificate, so an unsigned certificate is still safe to use.
 */
data class Pairing(val origin: String, val token: String, val fingerprint: String = "")

/**
 * Minimal HTTP + SSE client for OMP Bridge, ported from android-native's
 * BridgeClient. JSON in, JSON out, bearer auth. Nothing here knows about
 * Compose, so the same code would work in any JVM client.
 */

/** Hex (with or without separators) to raw bytes, for certificate pins. */
internal fun hexToBytes(value: String): ByteArray {
    val clean = value.filter { it.isLetterOrDigit() }
    require(clean.length % 2 == 0) { "Ugyldig fingeravtrykk." }
    return ByteArray(clean.length / 2) { index ->
        clean.substring(index * 2, index * 2 + 2).toInt(16).toByte()
    }
}

class BridgeClient(private val prefs: Prefs) {

    // API calls need a finite timeout; the SSE stream below must stay open forever.
    private val apiClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(70, TimeUnit.SECONDS)
        .build()

    private val sseClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // SSE: keep the stream open
        .build()

    /**
     * OkHttp client with certificate pinning applied when the pairing carries a
     * fingerprint. Self-signed certificates are fine here: the pin, not a CA, is
     * what proves the bridge is the one that was paired.
     */
    fun httpClient(streaming: Boolean = false): OkHttpClient {
        val base = if (streaming) sseClient else apiClient
        val active = pairing ?: return base
        if (active.fingerprint.isBlank() || !active.origin.startsWith("https://", ignoreCase = true)) return base
        val expected = runCatching { hexToBytes(active.fingerprint) }.getOrNull() ?: return base
        return runCatching {
            val manager = PinnedTrustManager(expected)
            val context = SSLContext.getInstance("TLS")
            context.init(null, arrayOf<javax.net.ssl.TrustManager>(manager), SecureRandom())
            base.newBuilder()
                .sslSocketFactory(context.socketFactory, manager)
                .hostnameVerifier { _, _ -> true }
                .build()
        }.getOrDefault(base)
    }

    private class PinnedTrustManager(private val expected: ByteArray) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("Klient-sertifikater er ikke støttet.")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException("Serveren sendte ikke noe sertifikat.")
            val actual = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
            if (!MessageDigest.isEqual(actual, expected)) {
                throw CertificateException("Sertifikatet stemmer ikke med fingeravtrykket fra paringen.")
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    var pairing: Pairing? = prefs.pairing()
        private set

    fun save(pairing: Pairing) {
        this.pairing = pairing
        prefs.savePairing(pairing)
    }

    fun forget() {
        pairing = null
        prefs.clearPairing()
    }

    suspend fun get(path: String, query: Map<String, String> = emptyMap()): JSONObject =
        call("GET", path, query, null)

    suspend fun post(path: String, body: JSONObject? = null): JSONObject =
        call("POST", path, emptyMap(), body)

    suspend fun delete(path: String, query: Map<String, String> = emptyMap()): JSONObject =
        call("DELETE", path, query, null)

    /** Ping a bridge that is not necessarily the saved pairing yet. */
    suspend fun health(origin: String, token: String): JSONObject = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(origin.trimEnd('/') + "/api/health")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        httpClient().newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IllegalStateException(httpError(response.code, text))
            if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }

    /**
     * Open the bridge's terminal PTY over WebSocket. The bridge authorises the
     * upgrade itself, so the bearer token travels in the header like every other
     * call. Output arrives as text frames; input is sent back as JSON frames.
     */
    fun terminalSocket(
        id: String,
        onText: (String) -> Unit,
        onOpen: () -> Unit,
        onClosed: () -> Unit,
    ): okhttp3.WebSocket? {
        val current = pairing ?: return null
        val base = current.origin.trimEnd('/')
            .replaceFirst("http://", "ws://")
            .replaceFirst("https://", "wss://")
        val url = base + "/ws/terminal?id=" + enc(id)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer " + current.token)
            .build()
        return httpClient(streaming = true).newWebSocket(request, object : okhttp3.WebSocketListener() {
            override fun onOpen(webSocket: okhttp3.WebSocket, response: okhttp3.Response) = onOpen()

            override fun onMessage(webSocket: okhttp3.WebSocket, text: String) = onText(text)

            override fun onClosed(webSocket: okhttp3.WebSocket, code: Int, reason: String) = onClosed()

            override fun onFailure(webSocket: okhttp3.WebSocket, t: Throwable, response: okhttp3.Response?) = onClosed()
        })
    }

    /**
     * Subscribe to /api/events for one conversation. Frames arrive on an OkHttp
     * thread; the caller is responsible for hopping to the UI dispatcher.
     */
    fun openEvents(
        cwd: String,
        file: String,
        onFrame: (JSONObject) -> Unit,
        onClosed: () -> Unit,
    ): EventSource? {
        val current = pairing ?: return null
        val url = current.origin.trimEnd('/') + "/api/events?cwd=" + enc(cwd) + "&file=" + enc(file)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer " + current.token)
            .header("Accept", "text/event-stream")
            .build()
        return EventSources.createFactory(httpClient(streaming = true)).newEventSource(request, object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                runCatching { JSONObject(data) }.getOrNull()?.let(onFrame)
            }

            override fun onClosed(eventSource: EventSource) = onClosed()

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: okhttp3.Response?) = onClosed()
        })
    }

    private suspend fun call(
        method: String,
        path: String,
        query: Map<String, String>,
        body: JSONObject?,
    ): JSONObject = withContext(Dispatchers.IO) {        val current = pairing ?: throw IllegalStateException("Ikke koblet til en PC.")
        // OkHttp krever en body paa POST/PUT og kaster «method POST must have a
        // request body» ellers. Broen tar imot tom JSON, saa vi sender «{}».
        val payload = body?.toString()
            ?: if (method == "POST" || method == "PUT") "{}" else null
        val request = Request.Builder()
            .url(buildUrl(current.origin, path, query))
            .header("Authorization", "Bearer " + current.token)
            .method(method, payload?.toRequestBody(JSON))
            .build()
        httpClient().newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IllegalStateException(httpError(response.code, text))
            if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }

    private fun httpError(code: Int, body: String): String {
        val message = runCatching { JSONObject(body).optString("error") }.getOrNull()
        return message?.takeIf { it.isNotBlank() } ?: "HTTP $code"
    }

    private fun buildUrl(origin: String, path: String, query: Map<String, String>): String {
        val base = origin.trimEnd('/') + path
        if (query.isEmpty()) return base
        val params = query.entries.joinToString("&") { (key, value) -> "${enc(key)}=${enc(value)}" }
        return "$base?$params"
    }

    private fun enc(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

    companion object {
        private val JSON = "application/json".toMediaType()
    }
}
