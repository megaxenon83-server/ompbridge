package net.nimay.chatompomp

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** The saved token no longer matches the bridge; the user must scan again. */
class PairingExpiredException : java.io.IOException("Paringen er utdatert – skann QR-koden på nytt.")

/**
 * A pairing: which bridge, the pairing token, and — when the bridge offers TLS —
 * the SHA-256 fingerprint of its self-signed certificate. The fingerprint is
 * what makes the connection trustworthy: the app accepts exactly that
 * certificate and nothing else, so a machine in the middle cannot impersonate
 * the PC even though the certificate is not signed by a CA.
 */
data class Pairing(val origin: String, val credential: String, val fingerprint: String = "")

/** Trust manager that only accepts the certificate pinned at pairing time. */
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

internal fun hexToBytes(value: String): ByteArray {
    val clean = value.filter { it.isLetterOrDigit() }
    require(clean.length % 2 == 0) { "Ugyldig fingeravtrykk." }
    return ByteArray(clean.length / 2) { index ->
        clean.substring(index * 2, index * 2 + 2).toInt(16).toByte()
    }
}

/**
 * Minimal HTTP + SSE client for OMP Bridge. Ported from the WebView app's
 * BridgeClient.java; JSON in, JSON out, bearer auth.
 */
class BridgeClient(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // SSE: keep the stream open
        .writeTimeout(70, TimeUnit.SECONDS)
        .build()
    // API calls need a finite timeout; the SSE stream below must stay open forever.
    private val apiClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(70, TimeUnit.SECONDS)
        .build()

    /**
     * The OkHttp client to use for this pairing. When the pairing carries a
     * certificate fingerprint (TLS pairing), the client trusts exactly that
     * certificate and no other — a self-signed certificate is not a weakness
     * when its fingerprint travels with the pairing token.
     */
    fun httpClient(streaming: Boolean = false): OkHttpClient {
        val base = if (streaming) client else apiClient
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


    private val prefs = context.getSharedPreferences("pairing", Context.MODE_PRIVATE)

    var pairing: Pairing? = null
        private set

    var pairings: List<Pairing> = emptyList()
        private set

    init {
        reload()
    }

    /** Rebuild the saved PC list, migrating the old single-pairing keys. */
    private fun reload() {
        val list = mutableListOf<Pairing>()
        val raw = prefs.getString("pcs", null)
        if (!raw.isNullOrBlank()) {
            runCatching {
                val arr = org.json.JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val origin = o.optString("origin")
                    val credential = o.optString("credential")
                    val fingerprint = o.optString("fingerprint")
                    if (origin.isNotBlank() && credential.isNotBlank()) list += Pairing(origin, credential, fingerprint)
                }
            }
        }
        val legacyOrigin = prefs.getString("origin", null)
        val legacyCredential = prefs.getString("credential", null)
        if (!legacyOrigin.isNullOrBlank() && !legacyCredential.isNullOrBlank() && list.none { it.origin == legacyOrigin }) {
            list += Pairing(legacyOrigin, legacyCredential)
        }
        pairings = list
        val active = prefs.getString("active", null)
        pairing = list.firstOrNull { it.origin == active } ?: list.lastOrNull()
        persist()
    }

    private fun persist() {
        val arr = org.json.JSONArray()
        for (p in pairings) {
            arr.put(JSONObject().put("origin", p.origin).put("credential", p.credential).put("fingerprint", p.fingerprint))
        }
        prefs.edit()
            .putString("pcs", arr.toString())
            .putString("active", pairing?.origin ?: "")
            .remove("origin")
            .remove("credential")
            .apply()
    }

    /** Add (or refresh) a PC and make it the active one. */
    fun save(pairing: Pairing) {
        pairings = pairings.filter { it.origin != pairing.origin } + pairing
        this.pairing = pairing
        persist()
    }

    fun activate(origin: String): Boolean {
        val match = pairings.firstOrNull { it.origin == origin } ?: return false
        pairing = match
        persist()
        return true
    }

    fun remove(origin: String): Boolean {
        val before = pairings.size
        pairings = pairings.filter { it.origin != origin }
        if (pairing?.origin == origin) pairing = pairings.lastOrNull()
        persist()
        return pairings.size != before
    }

    /** Disconnect the active PC only; the other PCs and settings stay. */
    fun forget() {
        pairing?.let { remove(it.origin) } ?: persist()
    }
    fun saveDraft(key: String, value: String) {
        prefs.edit().putString("draft:" + key, value).apply()
    }

    fun loadDraft(key: String): String = prefs.getString("draft:" + key, "") ?: ""
    fun loadTheme(): Boolean = prefs.getBoolean("darkTheme", true)

    fun saveTheme(dark: Boolean) { prefs.edit().putBoolean("darkTheme", dark).apply() }

    fun loadLang(): String = prefs.getString("lang", "NB") ?: "NB"


    fun saveLang(value: String) { prefs.edit().putString("lang", value).apply() }


    fun loadThemeId(): String = prefs.getString("themeId", "nimay") ?: "nimay"

    /** The session the user had open, so it survives the activity being recreated. */
    fun loadActiveSession(): String = prefs.getString("activeSessionFile", "") ?: ""

    fun loadActiveCwd(): String = prefs.getString("activeSessionCwd", "") ?: ""

    fun saveActiveSession(file: String, cwd: String) {
        prefs.edit().putString("activeSessionFile", file).putString("activeSessionCwd", cwd).apply()
    }

    fun clearActiveSession() {
        prefs.edit().remove("activeSessionFile").remove("activeSessionCwd").apply()
    }
    /** Settings → Layout: klassisk, liste, prosjekt eller arbeidsbenk. */
    fun loadDrawerLayout(): String = prefs.getString("drawerLayout", "klassisk") ?: "klassisk"

    fun saveDrawerLayout(id: String) { prefs.edit().putString("drawerLayout", id).apply() }

    fun saveThemeId(id: String) { prefs.edit().putString("themeId", id).apply() }

    fun loadChatMode(): String = prefs.getString("chatMode", "build") ?: "build"

    fun saveChatMode(value: String) { prefs.edit().putString("chatMode", value).apply() }

    fun loadChatLight(): Boolean = prefs.getBoolean("chatLight", false)

    fun saveChatLight(value: Boolean) { prefs.edit().putBoolean("chatLight", value).apply() }

    fun loadPullModel(): String = prefs.getString("pullModel", "") ?: ""

    fun savePullModel(value: String) { prefs.edit().putString("pullModel", value).apply() }

    fun loadCopyTarget(): String = prefs.getString("copyTo", "") ?: ""

    fun saveCopyTarget(value: String) { prefs.edit().putString("copyTo", value).apply() }

    fun seenCount(file: String): Int = prefs.getInt("seen:" + file, -1)

    fun markSeen(file: String, count: Int) { prefs.edit().putInt("seen:" + file, count).apply() }

    fun pinnedFiles(): Set<String> = prefs.getStringSet("pinned", emptySet()) ?: emptySet()


    fun loadThinking(provider: String, id: String): String = prefs.getString("thinking:$provider/$id", "") ?: ""


    fun saveThinking(provider: String, id: String, level: String) {

        prefs.edit().putString("thinking:$provider/$id", level).apply()

    }

    fun setPinned(files: Set<String>) { prefs.edit().putStringSet("pinned", files).apply() }


    fun githubLatestRelease(): String? {

        val request = Request.Builder()

            .url("https://api.github.com/repos/megaxenon83-server/ompbridge/releases/latest")

            .header("User-Agent", "chat-omp-omp")

            .build()

        return runCatching {

            OkHttpClient().newCall(request).execute().use { it.body?.string() }

        }.getOrNull()

    }
    /** Open the bridge's terminal PTY over WebSocket (auth via header). */
    fun terminalWebSocket(id: String, onText: (String) -> Unit, onClosed: () -> Unit): okhttp3.WebSocket? {
        val p = pairing ?: return null
        val base = p.origin.replaceFirst("http://", "ws://").replaceFirst("https://", "wss://")
        val url = base + "/ws/terminal?id=" + java.net.URLEncoder.encode(id, "UTF-8")
        val request = Request.Builder().url(url).header("Authorization", "Bearer " + p.credential).build()
        return httpClient(streaming = true).newWebSocket(request, object : okhttp3.WebSocketListener() {
            override fun onMessage(webSocket: okhttp3.WebSocket, text: String) { onText(text) }
            override fun onClosed(webSocket: okhttp3.WebSocket, code: Int, reason: String) { onClosed() }
            override fun onFailure(webSocket: okhttp3.WebSocket, t: Throwable, response: okhttp3.Response?) { onClosed() }
        })
    }

    private fun originOrThrow(): String = pairing?.origin ?: throw IllegalStateException("Ikke koblet til en PC.")

    private fun tokenOrThrow(): String = pairing?.credential ?: throw IllegalStateException("Mangler paringstoken.")

    suspend fun get(path: String, query: Map<String, String> = emptyMap()): JSONObject =
        call("GET", path, query, null)
    suspend fun post(path: String, body: JSONObject? = null): JSONObject =
        call("POST", path, emptyMap(), body)

    suspend fun delete(path: String, query: Map<String, String> = emptyMap()): JSONObject =
        call("DELETE", path, query, null)

    /** Called from a bridge call when the saved token is rejected (HTTP 401). */
    @Volatile var onUnauthorized: (() -> Unit)? = null

    private suspend fun call(method: String, path: String, query: Map<String, String>, body: JSONObject?): JSONObject =
        withContext(Dispatchers.IO) {
            val url = buildUrl(path, query)
            val builder = Request.Builder().url(url).header("Authorization", "Bearer " + tokenOrThrow())
            // OkHttp nekter POST uten body («method POST must have a request body»),
            // saa vi sender tom JSON - broen tar imot det.
            val payload = body?.toString() ?: if (method == "POST" || method == "PUT") "{}" else null
            builder.method(method, payload?.toRequestBody(JSON))
            httpClient().newCall(builder.build()).execute().use { response ->
                val text = response.body?.string() ?: ""
                if (response.code == 401 || response.code == 403) {
                    runCatching { onUnauthorized?.invoke() }
                    throw PairingExpiredException()
                }
                if (!response.isSuccessful) {
                    val message = runCatching { JSONObject(text).optString("error") }.getOrNull()
                    throw IllegalStateException(message?.takeIf { it.isNotBlank() } ?: "HTTP ${response.code}")
                }
                if (text.isBlank()) JSONObject() else JSONObject(text)
            }
        }

    private fun buildUrl(path: String, query: Map<String, String>): String {
        val base = originOrThrow() + path
        if (query.isEmpty()) return base
        val params = query.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }
        return "$base?$params"
    }

    private fun enc(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

    companion object {
        val JSON = "application/json".toMediaType()
    }
}
