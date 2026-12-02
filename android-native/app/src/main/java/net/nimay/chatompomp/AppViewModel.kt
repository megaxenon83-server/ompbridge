package net.nimay.chatompomp

import android.app.Application
import android.graphics.Bitmap
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class AppViewModel(app: Application) : AndroidViewModel(app) {

    val bridge = BridgeClient(app)
    private var localSeq = 0

    var pairing by mutableStateOf(bridge.pairing)
        private set
    var pcs by mutableStateOf(bridge.pairings)
        private set
    var pairingExpired by mutableStateOf(false)
        private set

    init {
        bridge.onUnauthorized = {
            runCatching {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (pairing != null) pairingExpired = true
                }
            }
        }
    }
    var sessions by mutableStateOf<List<SessionInfo>>(emptyList())
        private set
    var activeFile by mutableStateOf("")
        private set
    var activeCwd by mutableStateOf("")
        private set
    var activeTitle by mutableStateOf("")
        private set
    var messages by mutableStateOf<List<Entry>>(emptyList())
        private set
    var stream by mutableStateOf(StreamState())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf("")
        private set
    var models by mutableStateOf<List<JSONObject>>(emptyList())
        private set
    var projects by mutableStateOf<List<ProjectInfo>>(emptyList())
        private set
    var registry by mutableStateOf<List<ProjectInfo>>(emptyList())
        private set
    var draft by mutableStateOf("")
        private set
    var fsPath by mutableStateOf("")
        private set
    var fsEntries by mutableStateOf<List<FsEntry>>(emptyList())
        private set
    var fsFile by mutableStateOf<FileContent?>(null)
        private set
    var fsJobRunning by mutableStateOf(false)
        private set
    var fsJobText by mutableStateOf("")
        private set
    var fsJobPercent by mutableStateOf(-1)
        private set
    private var activeFsJobId = ""
    var gitStatus by mutableStateOf<JSONObject?>(null)
        private set
    var gitLog by mutableStateOf<List<JSONObject>>(emptyList())
        private set
    var terminalOutput by mutableStateOf("")
        private set
    var terminalRunning by mutableStateOf(false)
        private set
    var adbStatus by mutableStateOf<JSONObject?>(null)
        private set
    var wolInfo by mutableStateOf<JSONObject?>(null)
        private set
    var approval by mutableStateOf<JSONObject?>(null)
        private set
    var attachments by mutableStateOf<List<String>>(emptyList())
        private set
    var editingContent by mutableStateOf<String?>(null)
        private set
    var turnCards by mutableStateOf<List<JSONObject>>(emptyList())
        private set
    var todoPhases by mutableStateOf<org.json.JSONArray?>(null)
        private set
    var projectChecks by mutableStateOf<List<JSONObject>>(emptyList())
        private set
    var noticeText by mutableStateOf("")
    /** Set when the user tries to send while a turn runs; shown as a status dialog. */
    var turnBusyNotice by mutableStateOf("")
        private set
    var themeId by mutableStateOf("nimay")
        private set
    var lang by mutableStateOf(AppLang.NB)
        private set
    /** Settings → Layout. Remembered in SharedPreferences. */
    var drawerLayout by mutableStateOf(SidebarLayout.KLASSISK)
        private set
    var contextTokens by mutableStateOf(0)
    var contextNoticeLevel by mutableStateOf("")
    var contextNoticeText by mutableStateOf("")
    var reasoningLevel by mutableStateOf("normal")
    var loopGuardText by mutableStateOf("")
    var loopGuardCanRetry by mutableStateOf(false)
        private set
    var contextWindow by mutableStateOf(0)
        private set
    var providers by mutableStateOf<List<JSONObject>>(emptyList())
        private set
    var localModels by mutableStateOf<List<JSONObject>>(emptyList())
        private set
    var thinkingLevels by mutableStateOf<List<String>>(emptyList())
        private set
    var thinkingLevel by mutableStateOf("")
    var compacting by mutableStateOf(false)
    var gpuReleaseState by mutableStateOf("")
    var sending by mutableStateOf(false)
        private set

    // Chat / Plan / Bygg — samme bridge-profil (chatProfile) som Desktop bruker.
    var chatMode by mutableStateOf("build")
        private set
    var chatLight by mutableStateOf(false)
        private set
    private var activeProvider = ""
    private var activeModelId = ""
    private var stateThinkingLevel = ""
    var seenCounts by mutableStateOf<Map<String, Int>>(emptyMap())
        private set
    var pinned by mutableStateOf<Set<String>>(emptySet())
        private set

    val theme: ThemeSpec get() = themeById(themeId)
    var folderPath by mutableStateOf("")
        private set
    var folders by mutableStateOf<List<FsEntry>>(emptyList())
        private set
    var updateTag by mutableStateOf<String?>(null)
        private set
    var diffTitle by mutableStateOf("")
        private set
    var diffText by mutableStateOf<String?>(null)
        private set
    private var freshSessionFile = ""
    var updateStatus by mutableStateOf("")
        private set
    var bridgeVersion by mutableStateOf("")
        private set

    // ---------------------------------------------------------------- rutiner

    private val routineStore = RoutineStore(app)
    private val shiftStore = ShiftStore(app)
    private val placeStore = PlaceStore(app)
    var shifts by mutableStateOf<List<Shift>>(emptyList())
        private set
    var places by mutableStateOf<List<Place>>(emptyList())
        private set
    var routines by mutableStateOf<List<Routine>>(emptyList())
        private set
    var activeRoutineId by mutableStateOf("")
        private set
    var routineRun by mutableStateOf<RoutineRunState?>(null)
        private set
    var routineScreen by mutableStateOf<Bitmap?>(null)
        private set
    var deviceApps by mutableStateOf<List<String>>(emptyList())
        private set
    var routineNotice by mutableStateOf("")
        private set
    private var routineJob: Job? = null

    val activeRoutine: Routine?
        get() = routines.firstOrNull { it.id == activeRoutineId }

    init {
        themeId = bridge.loadThemeId()
        lang = runCatching { AppLang.valueOf(bridge.loadLang()) }.getOrDefault(AppLang.NB)
        drawerLayout = SidebarLayout.from(bridge.loadDrawerLayout())
        // Remember which chat was open. The path is on the PC, so existence is
        // checked against the bridge's session list once it arrives.
        runCatching {
            val storedFile = bridge.loadActiveSession()
            val storedCwd = bridge.loadActiveCwd()
            if (storedFile.isNotBlank() && storedCwd.isNotBlank()) {
                activeFile = storedFile
                activeCwd = storedCwd
            }
        }
        chatMode = bridge.loadChatMode().takeIf { it in CHAT_MODES } ?: "build"
        chatLight = bridge.loadChatLight()
        pinned = bridge.pinnedFiles()
        routines = routineStore.load()
        shifts = shiftStore.load()
        places = placeStore.load()
        TriggerScheduler.schedule(getApplication())
        TriggerAlarms.rescheduleAll(getApplication())
        checkUpdate()
    }
    var activeModelName by mutableStateOf("")
    /** "provider/id" the session itself was last using, restored when models arrive. */
    private var pendingSessionModel by mutableStateOf("")
        private set
    var modelMetrics by mutableStateOf<JSONObject?>(null)
        private set
    var modelSwitchText by mutableStateOf("")
    var modelSwitchPercent by mutableStateOf(-1)
        private set
    var plugins by mutableStateOf<JSONObject?>(null)
        private set

    var pluginsBusy by mutableStateOf(false)
        private set

    private val sseClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private var eventSource: EventSource? = null
    private var terminalSocket: okhttp3.WebSocket? = null
    private var streamingId: String = ""
    private var streamingText: StringBuilder = StringBuilder()
    private var streamingThinking: StringBuilder = StringBuilder()

    private fun token(): String = pairing?.credential ?: ""
    private fun origin(): String = pairing?.origin ?: ""

    // ---------------------------------------------------------------- pairing

    /** Handle a chatomp://pair/<ticket> link: exchange the nonce and store the pairing. */
    suspend fun pair(link: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val direct = Regex("omp2://([^:/?]+):(\\d+)\\?([^\\s]+)").find(link)
            if (direct != null) {
                val host = direct.groupValues[1]
                val port = direct.groupValues[2]
                val query = direct.groupValues[3]
                val token = Regex("(?:^|&)token=([^&]+)").find(query)?.groupValues?.get(1).orEmpty()
                // A fingerprint in the link means the bridge is serving TLS; the
                // app then pins that certificate instead of trusting a CA.
                val fingerprint = Regex("(?:^|&)fp=([^&]+)").find(query)?.groupValues?.get(1).orEmpty()
                val scheme = if (fingerprint.isNotBlank()) "https" else "http"
                require(token.isNotBlank()) { "Paringslenken mangler token." }
                val stored = Pairing("$scheme://$host:$port", token, fingerprint)
                bridge.save(stored)
                pairing = stored
            pcs = bridge.pairings
                return@runCatching Unit
            }
            val start = link.indexOf("chatomp://pair/")
            require(start >= 0) { "Ukjent paringslenke." }
            val ticket = String(Base64.decode(link.substring(start + "chatomp://pair/".length).trim(), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP))
            val data = JSONObject(ticket)
            val address = data.getString("address")
            val port = data.getInt("port")
            val nonce = data.getString("nonce")
            val key = Base64.decode(data.getString("key"), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            android.util.Log.i("ChatOmpPair", "ticket address=$address port=$port nonceLen=${nonce.length} keyLen=${key.size}")
            val url = "http://$address:$port/$nonce"
            val request = Request.Builder().url(url).get().build()
            val sealed = OkHttpClient().newCall(request).execute().use { response ->
                require(response.isSuccessful) { "Paringstjeneren svarte ${response.code}." }
                response.body?.string() ?: ""
            }
            val closed = sealed.trim()
            require(closed.length > 28) { "Tomt paringssvar." }
            val cipherBytes = Base64.decode(closed, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            android.util.Log.i("ChatOmpPair", "cipher bytes=${cipherBytes.size}")
            require(cipherBytes.size > 28) { "Tomt paringssvar." }
            val iv = cipherBytes.copyOfRange(0, 12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            val plain = cipher.doFinal(cipherBytes, 12, cipherBytes.size - 12)
            val payload = JSONObject(String(plain))
            val stored = Pairing(payload.getString("origin"), payload.getString("credential"))
            android.util.Log.i("ChatOmpPair", "paired origin=${stored.origin} credentialLen=${stored.credential.length}")
            bridge.save(stored)
            pairing = stored
            pcs = bridge.pairings
            pairingExpired = false
            Unit
        }.onFailure { android.util.Log.e("ChatOmpPair", "pair failed", it) }
    }

    fun forget() {
        bridge.forget()
        pcs = bridge.pairings
        pairing = bridge.pairing
        if (pairing == null) {
            sessions = emptyList()
            messages = emptyList()
            activeFile = ""
            stopEvents()
        } else {
            resetForPcSwitch()
        }
    }

    /** Switch which paired PC this app talks to. */
    fun switchPc(origin: String) {
        if (bridge.activate(origin)) {
            pairingExpired = false
            pairing = bridge.pairing
            pcs = bridge.pairings
            resetForPcSwitch()
        }
    }

    fun removePc(origin: String) {
        bridge.remove(origin)
        pcs = bridge.pairings
        pairing = bridge.pairing
        if (pairing == null) {
            sessions = emptyList()
            messages = emptyList()
            activeFile = ""
            stopEvents()
        } else {
            resetForPcSwitch()
        }
    }

    private fun resetForPcSwitch() {
        error = ""
        sessions = emptyList()
        messages = emptyList()
        activeFile = ""
        activeCwd = ""
        activeTitle = ""
        stream = StreamState()
        stopEvents()
        startEvents()
        refresh()
    }
    // ---------------------------------------------------------------- data

    /** Called from the activity's onResume: the SSE may have died while we were away. */
    fun onAppResumed() {
        if (pairing == null) return
        refresh()
        if (activeFile.isNotBlank()) {
            val info = sessions.firstOrNull { it.file == activeFile }
            // Reopening reloads transcript, turn cards and the model, exactly as if
            // the user had tapped the chat again.
            if (info != null) openSession(info)
        }
    }
    /**
     * Reopen the chat the user had when the app was last used. Called after the
     * session list arrives, because the stored path lives on the PC and can only
     * be validated against the bridge.
     */
    private fun restoreActiveSession() {
        if (activeFile.isBlank()) return
        val info = sessions.firstOrNull { it.file == activeFile }
        if (info == null) {
            activeFile = ""
            activeCwd = ""
            bridge.clearActiveSession()
            return
        }
        if (messages.isEmpty()) openSession(info)
    }

    fun refresh() {
        val p = pairing ?: return
        viewModelScope.launch {
            runCatching {
                val health = runCatching { bridge.get("/api/health") }.getOrNull()
                if (health != null) {
                    bridgeVersion = health.optString("version").ifBlank { bridgeVersion }
                    // Whether OMP is installed on the PC decides if the app can
                    // offer the guided installation instead of failing every send.
                    health.optJSONObject("omp")?.takeIf { it.has("available") }?.let { omp ->
                        ompMissing = !omp.optBoolean("available")
                        if (!ompMissing) {
                            ompInstall = null
                            ompInstallBusy = false
                        }
                        omp.optJSONObject("install")?.optJSONObject("job")?.let { job ->
                            ompInstall = job
                            ompInstallBusy = job.optString("state") == "running"
                        }
                    }
                }
                val data = bridge.get("/api/sessions", mapOf("archived" to "1"))
                sessions = SessionInfo.list(data.optJSONArray("sessions"))
                seenCounts = sessions.mapNotNull { session ->
                    val seen = bridge.seenCount(session.file)
                    if (seen >= 0) session.file to seen else null
                }.toMap()
                pinned = pinned.filter { file -> sessions.any { it.file == file } }.toSet()
                restoreActiveSession()
            }.onFailure { error = it.message ?: "Kunne ikke hente samtaler." }
        }
    }

    /** True when the PC has no OMP installation. Drives the guided install. */
    var ompMissing by mutableStateOf(false)
        private set

    /** The running (or last finished) installation job reported by the bridge. */
    var ompInstall by mutableStateOf<JSONObject?>(null)
        private set
    var ompInstallBusy by mutableStateOf(false)
        private set
    var ompInstallError by mutableStateOf("")
        private set

    fun installOmp() {
        if (ompInstallBusy) return
        ompInstallBusy = true
        ompInstallError = ""
        viewModelScope.launch {
            runCatching { bridge.post("/api/omp/install", JSONObject()) }
                .onSuccess { ompInstall = it.optJSONObject("job") ?: ompInstall }
                .onFailure {
                    ompInstallBusy = false
                    ompInstallError = it.message ?: tr("Kunne ikke starte installasjonen.",
                        "Could not start the installation.")
                }
        }
    }

    fun dismissOmpInstall() {
        if (ompInstallBusy) return
        ompMissing = false
        ompInstall = null
        ompInstallError = ""
    }

    /** Localised status line for the guided OMP installation. */
    fun ompInstallLabel(): String {
        if (ompInstallError.isNotBlank()) return ompInstallError
        val job = ompInstall ?: return tr("OMP må installeres på PC-en.", "OMP must be installed on the PC.")
        val stage = job.optString("stage")
        val percent = if (job.has("percent") && !job.isNull("percent")) job.optInt("percent", -1) else -1
        val base = when (stage) {
            "resolving" -> tr("Finner riktig OMP-versjon …", "Looking up the right OMP version …")
            "downloading" -> tr("Laster ned OMP", "Downloading OMP")
            "verifying" -> tr("Sjekker nedlastingen …", "Verifying the download …")
            "installing" -> tr("Installerer OMP …", "Installing OMP …")
            "done" -> tr("OMP er installert.", "OMP is installed.")
            "failed" -> job.optString("error").ifBlank {
                tr("Installasjonen feilet.", "The installation failed.")
            }
            else -> tr("Installerer OMP …", "Installing OMP …")
        }
        return if (stage == "downloading" && percent >= 0) "$base $percent %" else base
    }

    fun ompInstallPercent(): Int {
        val job = ompInstall ?: return -1
        if (job.optString("state") != "running") return -1
        return if (job.has("percent") && !job.isNull("percent")) job.optInt("percent", -1) else -1
    }

    fun loadProjects() {
        if (pairing == null) return
        viewModelScope.launch {
            runCatching {
                val data = bridge.get("/api/projects")
                projects = ProjectInfo.list(data.optJSONArray("projects"))
            }.onFailure { error = it.message ?: "Kunne ikke hente prosjekter." }
        }
    }

    fun loadRegistry() {
        if (pairing == null) return
        viewModelScope.launch {
            runCatching {
                val data = bridge.get("/api/projects/registry")
                registry = ProjectInfo.list(data.optJSONArray("projects"))
            }.onFailure { error = it.message ?: "Kunne ikke hente prosjekter." }
        }
    }

    fun createProject(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            runCatching {
                bridge.post("/api/projects/create", JSONObject().apply { put("name", name.trim()) })
                loadRegistry()
                loadProjects()
            }.onFailure { error = it.message ?: "Kunne ikke opprette prosjekt." }
        }
    }

    fun renameProject(id: String, name: String) {
        if (id.isBlank() || name.isBlank()) return
        viewModelScope.launch {
            runCatching {
                bridge.post("/api/projects/rename", JSONObject().apply { put("id", id); put("name", name.trim()) })
                loadRegistry()
                loadProjects()
            }.onFailure { error = it.message ?: "Kunne ikke endre navnet på prosjektet." }
        }
    }

    /** Rename/remove by folder path, which is what the drawer rows know. */
    fun renameProjectByPath(path: String, name: String) {
        if (path.isBlank() || name.isBlank()) return
        viewModelScope.launch {
            runCatching {
                bridge.post("/api/projects/rename", JSONObject().apply { put("path", path); put("name", name.trim()) })
                loadRegistry()
                loadProjects()
            }.onFailure { error = it.message ?: "Kunne ikke endre navnet på prosjektet." }
        }
    }

    fun removeProjectByPath(path: String) {
        if (path.isBlank()) return
        viewModelScope.launch {
            // Files on the PC are never touched; the project leaves the list only.
            runCatching { bridge.delete("/api/projects", mapOf("path" to path, "physical" to "0")) }
                .onFailure { error = it.message ?: "Kunne ikke fjerne prosjektet." }
            loadRegistry()
            loadProjects()
            refresh()
        }
    }
    fun setProjectHidden(id: String, hidden: Boolean) {
        if (id.isBlank()) return
        viewModelScope.launch {
            runCatching {
                bridge.post(if (hidden) "/api/projects/hide" else "/api/projects/unhide", JSONObject().apply { put("id", id) })
                loadRegistry()
                loadProjects()
            }.onFailure { error = it.message ?: "Kunne ikke endre prosjektet." }
        }
    }

    fun newSession(cwd: String) {
        if (cwd.isBlank()) return
        viewModelScope.launch {
            runCatching {
                val data = bridge.post("/api/sessions/new", JSONObject().apply { put("cwd", cwd) })
                val file = data.optString("sessionFile")
                require(file.isNotBlank()) { "Fikk ingen samtale fra OMP." }
                activeFile = file
                activeCwd = cwd
                activeTitle = "Ny samtale"
                activeModelName = data.optJSONObject("session")?.optString("model") ?: ""
                freshSessionFile = file
                messages = emptyList()
                stream = StreamState()
                error = ""
                turnCards = emptyList()
                todoPhases = null
                projectChecks = emptyList()
                noticeText = ""
                busy = false
                streamingId = ""
                streamingText = StringBuilder()
                streamingThinking = StringBuilder()
                refresh()
        loadModels()
        startEvents()
            }.onFailure { error = it.message ?: "Kunne ikke lage ny samtale." }
        }
    }

    /**
     * Each chat keeps the model it was using. The PC can only hold one model at a
     * time, so this is the single place that reconciles the two: when the chat's
     * saved model differs from what the PC is running, switch — unless a turn is
     * running, in which case it waits for the next open.
     */
    private fun restoreSessionModel() {
        val wanted = pendingSessionModel
        if (wanted.isBlank() || busy) return
        val provider = wanted.substringBefore("/")
        val id = wanted.substringAfter("/", wanted)
        if (provider.isBlank() || id.isBlank()) return
        if (provider == activeProvider && id == activeModelId) { pendingSessionModel = ""; return }
        val known = models.firstOrNull { it.optString("id") == id && it.optString("provider") == provider }
        pendingSessionModel = ""
        if (known == null) {
            // The model is gone from the PC: keep working and say so instead of failing.
            noticeText = tr(
                "Samtalen brukte $id, men den finnes ikke lenger på PC-en.",
                "This chat used $id, but that model is no longer on the PC.",
            )
            return
        }
        chooseModel(provider, id, known.optString("name").ifBlank { id }, known.optInt("contextWindow"))
    }

    fun loadModels() {
        if (pairing == null) return
        val cwd = activeCwd.ifBlank { sessions.firstOrNull()?.cwd.orEmpty() }
        if (cwd.isBlank()) {
            models = emptyList()
            error = tr("Velg en samtale først, så kan du bytte modell.", "Open a chat first to switch models.")
            return
        }
        viewModelScope.launch {
            runCatching {
                val data = bridge.get("/api/models", mapOf("cwd" to cwd))
                val array = data.optJSONArray("models")
                models = if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optJSONObject(it) }
                if (activeProvider.isNotBlank() && activeModelId.isNotBlank()) syncThinking(activeProvider, activeModelId)
                restoreSessionModel()
            }.onFailure { error = it.message ?: "Kunne ikke hente modeller." }
        }
    }

    /**
     * PC-side settings that belong to the bridge rather than this phone: the
     * local model-server addresses, the bridge port and the model new chats
     * should start with. Everything else stays in config.json on the PC.
     */
    var serverSettings by mutableStateOf<JSONObject?>(null)
        private set
    var serverSettingsError by mutableStateOf("")
        private set
    var serverSettingsSaved by mutableStateOf("")
        private set

    fun loadServerSettings() {
        if (pairing == null) return
        viewModelScope.launch {
            runCatching { bridge.get("/api/settings") }
                .onSuccess {
                    serverSettings = it.optJSONObject("values")
                    serverSettingsError = ""
                }
                .onFailure { serverSettingsError = it.message ?: "" }
        }
    }

    fun saveServerSettings(ollamaUrl: String, strataUrl: String, port: String, defaultModel: Pair<String, String>?) {
        if (pairing == null) return
        viewModelScope.launch {
            val body = JSONObject().apply {
                put("ollamaUrl", ollamaUrl.trim())
                put("strataUrl", strataUrl.trim())
                port.trim().toIntOrNull()?.let { put("port", it) }
                if (defaultModel == null) put("defaultModel", JSONObject.NULL)
                else put("defaultModel", JSONObject().put("provider", defaultModel.first).put("modelId", defaultModel.second))
            }
            runCatching { bridge.post("/api/settings", body) }
                .onSuccess { result ->
                    serverSettings = result.optJSONObject("values") ?: serverSettings
                    serverSettingsError = ""
                    val restart = result.optJSONArray("restartRequired")
                    serverSettingsSaved = if (restart != null && restart.length() > 0) {
                        tr("Lagret. Start OMP Bridge på nytt for at den nye porten skal gjelde.",
                            "Saved. Restart OMP Bridge for the new port to apply.")
                    } else {
                        tr("Lagret.", "Saved.")
                    }
                }
                .onFailure { serverSettingsError = it.message ?: tr("Kunne ikke lagre.", "Could not save.") }
        }
    }

    fun clearServerSettingsMessage() {
        serverSettingsError = ""
        serverSettingsSaved = ""
    }

    /** Free a GPU lease left behind by a hung or foreign local run. */
    fun releaseGpu() {
        if (gpuReleaseState == "busy") return
        gpuReleaseState = "busy"
        viewModelScope.launch {
            runCatching {
                val data = bridge.post("/api/local/gpu/release", JSONObject())
                val lease = data.optJSONObject("lease")
                val model = lease?.optString("model").orEmpty()
                error = ""
                noticeText = if (model.isNotBlank()) {
                    tr("GPU frigjort – $model er avlastet. Du kan bytte modell nå.",
                       "GPU released – $model was unloaded. You can switch models now.")
                } else {
                    tr("GPU frigjort. Du kan bytte modell nå.", "GPU released. You can switch models now.")
                }
                gpuReleaseState = "ok"
            }.onFailure {
                gpuReleaseState = "error"
                error = it.message ?: "Kunne ikke frigjøre GPU-en."
            }
        }
    }

    fun chooseModel(provider: String, modelId: String, name: String, windowTokens: Int = 0) {
        val cwd = activeCwd.ifBlank { sessions.firstOrNull()?.cwd.orEmpty() }
        if (cwd.isBlank()) {
            error = tr("Velg en samtale først, så kan du bytte modell.", "Open a chat first to switch models.")
            return
        }
        viewModelScope.launch {
            modelSwitchText = tr("Bytter til $name …", "Switching to $name …")
            runCatching {
                val switched = bridge.post("/api/model", JSONObject().apply {
                    put("cwd", cwd)
                    put("provider", provider)
                    put("modelId", modelId)
                    if (activeFile.isNotBlank()) put("file", activeFile)
                })
                // The bridge may answer with another model when the server runs a
                // different one (two ids, one server). Follow the answer, and say why.
                val active = switched.optJSONObject("model")
                activeModelName = active?.optString("name").orEmpty().ifBlank { name.ifBlank { modelId } }
                activeProvider = active?.optString("provider").orEmpty().ifBlank { provider }
                activeModelId = active?.optString("id").orEmpty().ifBlank { modelId }
                val servedNotice = switched.optString("notice")
                if (servedNotice.isNotBlank()) turnBusyNotice = servedNotice
                // The meter must follow the model: a cloud model often has a much
                // larger window than the local one we switched from.
                if (windowTokens > 0) {
                    contextWindow = windowTokens
                    contextTokens = 0
                }
                syncThinking(provider, modelId)
            }.onFailure {
                val failureText = it.message.orEmpty()
                if (isTurnBusyMessage(failureText)) {
                    // The bridge is still finishing the previous answer; the
                    // switch itself is fine, it just has to wait.
                    turnBusyNotice = failureText
                } else {
                    error = it.message ?: "Kunne ikke bytte modell."
                }
            }
            modelSwitchText = ""
        }
    }

    fun loadPlugins() {
        if (activeCwd.isBlank()) return
        pluginsBusy = true
        viewModelScope.launch {
            runCatching {
                val query = buildMap {
                    put("cwd", activeCwd)
                    if (activeFile.isNotBlank()) put("file", activeFile)
                }
                plugins = bridge.get("/api/omp/workspace/plugins", query)
            }.onFailure { error = it.message ?: "Kunne ikke hente plugins." }
            pluginsBusy = false
        }
    }

    fun togglePlugin(id: String, enabled: Boolean, scope: String) {
        if (activeCwd.isBlank()) return
        viewModelScope.launch {
            runCatching {
                bridge.post("/api/omp/workspace/plugins", JSONObject().apply {
                    put("cwd", activeCwd)
                    put("action", if (enabled) "enable" else "disable")
                    put("target", id)
                    if (scope.isNotBlank()) put("scope", scope)
                    if (activeFile.isNotBlank()) put("file", activeFile)
                })
                loadPlugins()
            }.onFailure { error = it.message ?: "Kunne ikke endre plugin." }
        }
    }

    fun toggleSkill(name: String, scope: String, enabled: Boolean) {
        if (activeCwd.isBlank()) return
        viewModelScope.launch {
            runCatching {
                bridge.post("/api/omp/workspace/plugins", JSONObject().apply {
                    put("cwd", activeCwd)
                    put("action", "set-skill-scope")
                    put("target", name)
                    put("scope", scope)
                    put("enabled", enabled)
                    if (activeFile.isNotBlank()) put("file", activeFile)
                })
                loadPlugins()
            }.onFailure { error = it.message ?: "Kunne ikke endre skill." }
        }
    }

    fun openSession(info: SessionInfo) {
        activeFile = info.file
        activeCwd = info.cwd
        // Survive the activity being recreated (Android may drop it in background).
        bridge.saveActiveSession(info.file, info.cwd)
        activeTitle = info.title
        activeModelName = info.model
        draft = bridge.loadDraft(info.file)
        markSeen(info.file, info.messageCount)
        turnCards = emptyList()
        todoPhases = null
        projectChecks = emptyList()
        noticeText = ""
        busy = false
        streamingId = ""
        streamingText = StringBuilder()
        streamingThinking = StringBuilder()
        messages = emptyList()
        stream = StreamState()
        error = ""
        viewModelScope.launch {
            runCatching {
                val data = bridge.get("/api/session/messages", mapOf("file" to info.file))
                data.optJSONObject("chatProfile")?.let { profile -> applyChatProfile(profile) }
                data.optJSONObject("model")?.let { saved ->
                    val provider = saved.optString("provider")
                    val id = saved.optString("id")
                    if (provider.isNotBlank() && id.isNotBlank()) pendingSessionModel = "$provider/$id"
                }
                val array = data.optJSONArray("messages")
                messages = if (array == null) emptyList() else (0 until array.length()).mapNotNull { index ->
                    val item = array.optJSONObject(index) ?: return@mapNotNull null
                    Entry(
                        id = item.optString("id"),
                        role = item.optString("role"),
                        text = item.optString("text"),
                        thinking = item.optString("thinking"),
                        toolName = item.optString("toolName"),
                        command = item.optString("command"),
                        isError = item.optBoolean("isError"),
                        timestamp = item.optLong("timestamp"),
                    )
                }
            }.onFailure { error = it.message ?: "Kunne ikke hente samtalen." }
        }
        loadTurnCards(info.file)
        loadModels()
        startEvents()
        viewModelScope.launch {
            runCatching {
                val snapshot = bridge.get("/api/state", mapOf("cwd" to info.cwd))
                snapshot.optJSONObject("chatProfile")?.let { profile -> applyChatProfile(profile) }
                snapshot.optJSONObject("state")?.optJSONObject("contextUsage")?.let { usage ->
                    contextTokens = usage.optInt("tokens", 0)
                    val window = usage.optInt("contextWindow", 0)
                    if (window > 0) contextWindow = window
                }
            }
        }
    }

    // ---------------------------------------------------------------- events

    private fun startEvents() {
        stopEvents()
        val p = pairing ?: return
        if (activeFile.isBlank()) return
        val query = "cwd=" + enc(activeCwd) + "&file=" + enc(activeFile)
        val request = Request.Builder()
            .url(p.origin + "/api/events?" + query)
            .header("Authorization", "Bearer " + p.credential)
            .build()
        // The SSE stream must follow the same certificate pinning as the API calls.
        eventSource = EventSources.createFactory(bridge.httpClient(streaming = true)).newEventSource(request, object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                runCatching { onFrame(JSONObject(data)) }
            }
        })
    }

    private fun stopEvents() {
        eventSource?.cancel()
        eventSource = null
    }
    private fun onFrame(frame: JSONObject) {
        val type = frame.optString("type")
        val frameFile = frame.optString("sessionFile")
        if (type != "hello" && type != "state" && frameFile.isNotBlank() &&
            activeFile.isNotBlank() && !frameFile.equals(activeFile, ignoreCase = true)) {
            return
        }
        when (type) {
            "hello", "state" -> {
                frame.optString("version").takeIf { it.isNotBlank() }?.let {
                    bridgeVersion = it
                    if (!reasoningLoaded) { reasoningLoaded = true; loadReasoning() }
                }
                val state = frame.optJSONObject("state") ?: return
                val compactingNow = state.optBoolean("isCompacting")
                compacting = compactingNow
                stream = StreamState(
                    active = state.optBoolean("isStreaming") || compactingNow,
                    phase = if (compactingNow) "Komprimerer kontekst …" else stream.phase,
                    tokensPerSecond = state.optDouble("tokensPerSecond", 0.0),
                )
                busy = state.optBoolean("isStreaming") || compactingNow || state.optBoolean("working")
                frame.optJSONObject("turn")?.let { turn ->
                    if (turn.optBoolean("active")) {
                        // Reconnected (or opened) while a turn runs: restore the
                        // real phase instead of a generic "OMP arbeider".
                        busy = true
                        stream = stream.copy(active = true, phase = turnPhaseText(turn))
                    }
                }
                state.optString("thinkingLevel").takeIf { it.isNotBlank() }?.let { stateThinkingLevel = it }
                state.optJSONObject("contextUsage")?.let { usage ->
                    contextTokens = usage.optInt("tokens", 0)
                    val window = usage.optInt("contextWindow", 0)
                    if (window > 0) contextWindow = window
                    maybeWarnContext()
                    updateContextNotice()
                }
                val model = state.optJSONObject("model")
                val provider = model?.optString("provider").orEmpty()
                val modelId = model?.optString("id").orEmpty()
                if (provider.isNotBlank() && modelId.isNotBlank()) {
                    model?.optString("name")?.takeIf { it.isNotBlank() }?.let { activeModelName = it }
                    syncThinking(provider, modelId)
                }            }
            "loop_guard" -> {
                busy = false
                stream = StreamState()
                loopGuardText = frame.optString("message").ifBlank {
                    tr("Modellen begynte å gjenta seg – svaret ble stoppet.", "The model started repeating itself – the answer was stopped.")
                }
                loopGuardCanRetry = frame.optBoolean("canRetry")
            }
            "context_usage" -> {
                contextNoticeLevel = frame.optString("level")
                contextNoticeText = frame.optString("message")
                val tokens = frame.optInt("tokens", 0)
                if (tokens > 0) contextTokens = tokens
            }
            "context_compacted" -> {
                contextNoticeLevel = ""
                contextNoticeText = ""
                noticeText = frame.optString("message")
            }
            "reasoning" -> frame.optString("level").takeIf { it.isNotBlank() }?.let { reasoningLevel = it }
            "turn_stalled" -> {
                busy = false
                stream = StreamState()
                error = tr("Forrige svar stoppet – klar for nytt forsøk.", "The previous answer stalled – ready to retry.")
            }
            "turn_status" -> {
                if (frame.optBoolean("active")) {
                    busy = true
                    stream = stream.copy(active = true, phase = turnPhaseText(frame))
                } else {
                    busy = false
                    stream = stream.copy(active = false, phase = "")
                }
            }
            "turn_settled" -> {
                   turnBusyNotice = ""
                // Say why a turn ended when it was not a normal answer: a silent
                // stop is what makes the app feel broken.
                val settledWhy = when (frame.optString("reason")) {
                    "hang" -> tr("OMP sluttet å svare, så turen ble avsluttet.", "OMP stopped responding, so the turn was ended.")
                    "stale" -> tr("OMP ga ikke livstegn, så turen ble avsluttet.", "OMP stopped reporting, so the turn was ended.")
                    "abort_failed" -> tr("Avbruddet fikk ikke svar fra OMP, så turen ble avsluttet.", "The abort got no answer from OMP, so the turn was ended.")
                    "abort_preparing" -> tr("Turen ble avbrutt mens modellen ble lastet.", "The turn was aborted while the model was loading.")
                    "not_invoked" -> tr("OMP startet aldri turen. Prøv igjen.", "OMP never started the turn. Try again.")
                    "prompt_failed" -> tr("Meldingen nådde ikke OMP. Prøv igjen.", "The message never reached OMP. Try again.")
                    "retry_failed" -> tr("Nytt forsøk feilet. Prøv igjen.", "The retry failed. Try again.")
                    "regenerate_failed" -> tr("Regenereringen feilet. Prøv igjen.", "Regenerating failed. Try again.")
                    else -> ""
                }
                if (settledWhy.isNotBlank() && !frame.optBoolean("ok", true)) noticeText = settledWhy
                // Every turn ends with this frame, including the ones that never
                // get agent_end/session_settled (stop, loop guard, hang). The
                // spinner used to keep running when a terminal frame went missing.
                busy = false
                stream = stream.copy(active = false, phase = "")
                modelMetrics = null
            }
            "omp_install" -> {
                ompInstall = frame
                val state = frame.optString("state")
                when (state) {
                    "running" -> {
                        ompInstallBusy = true
                        ompMissing = true
                        ompInstallError = ""
                    }
                    "done" -> {
                        ompInstallBusy = false
                        ompMissing = false
                        ompInstallError = ""
                        noticeText = tr("OMP er installert og klar til bruk.",
                            "OMP is installed and ready.")
                        refresh()
                    }
                    else -> {
                        ompInstallBusy = false
                        ompInstallError = frame.optString("error").ifBlank {
                            tr("Installasjonen feilet.", "The installation failed.")
                        }
                    }
                }
            }
            "message_start" -> {
                if (frame.optString("role") == "assistant" || frame.optJSONObject("message")?.optString("role") == "assistant") {
                    streamingId = frame.optString("messageId")
                    streamingText = StringBuilder()
                    streamingThinking = StringBuilder()
                    busy = true
                    stream = stream.copy(active = true, phase = "OMP skriver")
                    upsert(Entry(id = streamingId, role = "assistant", text = "", streaming = true, timestamp = System.currentTimeMillis()))
                }
            }
            "message_delta" -> {
                val delta = frame.optString("delta")
                val kind = frame.optString("kind")
                if (!streamingId.isBlank()) {
                    if (kind == "thinking") streamingThinking.append(delta) else streamingText.append(delta)
                    val partial = frame.optJSONObject("partial")
                    val partialText = partial?.optString("text").orEmpty()
                    val partialThinking = partial?.optString("thinking").orEmpty()
                    if (partialText.length > streamingText.length) streamingText = StringBuilder(partialText)
                    if (partialThinking.length > streamingThinking.length) streamingThinking = StringBuilder(partialThinking)
                    updateStreaming()
                }
            }
            "message_end" -> {
                val role = frame.optJSONObject("message")?.optString("role") ?: frame.optString("role")
                if (role == "user") {
                    val text = frame.optJSONObject("message")?.optString("text") ?: ""
                    val messageId = frame.optString("messageId")
                    if (text.isNotBlank()) {
                        val optimistic = messages.indexOfFirst { it.role == "user" && it.id.startsWith("local-") && it.text == text }
                        if (optimistic >= 0) {
                            val existing = messages[optimistic]
                            messages = messages.toMutableList().also { it[optimistic] = existing.copy(id = messageId.ifBlank { existing.id }) }
                        } else {
                            add(Entry(id = messageId + "-u", role = "user", text = text, timestamp = System.currentTimeMillis()))
                        }
                    }
                } else if (role == "assistant") {
                    if (!streamingId.isBlank()) {
                        finalizeStreaming()
                    }
                    if (streamingThinking.isBlank()) {
                        val blockThinking = frame.optJSONObject("message")?.optString("thinking").orEmpty()
                        if (blockThinking.isNotBlank()) {
                            val index = messages.indexOfLast { it.role == "assistant" }
                            if (index >= 0) {
                                messages = messages.toMutableList().also { it[index] = it[index].copy(thinking = blockThinking) }
                            }
                        }
                    }
                    busy = false
                    stream = stream.copy(active = false)
                }
            }
            "tool_start", "tool_update", "tool_end" -> {
                val id = frame.optString("toolCallId").ifBlank { "tool-" + System.nanoTime() }
                val name = frame.optString("toolName")
                val result = frame.opt("result") ?: frame.opt("partial")
                val text = when (result) {
                    is JSONObject -> result.optString("content", result.toString())
                    null -> ""
                    else -> result.toString()
                }
                val existing = messages.indexOfFirst { it.role == "tool" && it.id == id }
                val entry = Entry(
                    id = id,
                    role = "tool",
                    text = text,
                    toolName = name,
                    command = frame.optJSONObject("args")?.optString("command") ?: "",
                    isError = frame.optBoolean("isError"),
                    timestamp = System.currentTimeMillis(),
                    streaming = frame.optString("type") == "tool_start",
                )
                messages = if (existing >= 0) messages.toMutableList().also { it[existing] = entry } else messages + entry
                if (frame.optString("type") != "tool_end") {
                    stream = stream.copy(active = true, phase = phaseFor(name))
                    busy = true
                }
            }
            "agent_end", "session_settled" -> {
                modelMetrics = null
                val endedFile = frame.optString("sessionFile")
                if (endedFile.isNotBlank() && endedFile != activeFile) {
                    val endedTitle = sessions.firstOrNull { it.file == endedFile }?.title ?: activeTitle
                    runCatching {
                        Notifications.answer(
                            getApplication(),
                            endedTitle,
                            tr("Svaret er klart", "The answer is ready"),
                        )
                    }
                }
                if (activeFile.isNotBlank()) markSeen(activeFile, messages.size)
                busy = false
                stream = stream.copy(active = false, phase = "")
                if (!streamingId.isBlank()) finalizeStreaming()
                speakLastAnswer()
            }
            "model_preparing" -> {
                val phase = frame.optString("phase")
                val label = frame.optString("name").ifBlank { activeModelName }
                val detail = frame.optString("detail")
                val percent = if (frame.has("percent") && !frame.isNull("percent")) frame.optInt("percent", -1) else -1
                modelSwitchPercent = percent
                modelSwitchText = when {
                    phase == "ready" -> tr("Modell klar", "Model ready")
                    phase == "cloud" -> tr("Skyen er klar", "Cloud ready")
                    phase == "failed" -> tr("Kunne ikke klargjøre modellen", "Could not prepare the model")
                    detail.isNotBlank() && percent in 0..99 -> "$detail $percent %"
                    detail.isNotBlank() -> detail
                    else -> modelSwitchText
                }
            }
            "model_metrics" -> {
                val live = frame.optJSONObject("live")
                if (live?.optString("state") == "idle" && !busy) modelMetrics = null else modelMetrics = frame
            }
            "ui_request", "extension_ui_request" -> approval = frame
            "turn_changes" -> frame.optJSONObject("card")?.let { card ->
                val id = card.optString("id")
                turnCards = turnCards.filter { it.optString("id") != id } + card
            }
            "todo_phases" -> todoPhases = frame.optJSONArray("phases")
            "project_check" -> frame.optJSONObject("check")?.let { check ->
                val id = check.optString("id")
                projectChecks = projectChecks.filter { it.optString("id") != id } + check
            }
            "schedule_status" -> noticeText = frame.optString("status").ifBlank { frame.optString("error") }
            "notice" -> noticeText = frame.optString("message").ifBlank {
                frame.optJSONObject("notice")?.optString("message").orEmpty()
            }
            "rpc_error" -> noticeText = frame.optString("error")            "ui_cancel" -> if (approval?.optString("id") == frame.optString("targetId")) approval = null
        }
    }

    /** Live status from the model server's own metrics, or empty when it exposes none. */
    fun metricsLabel(): String {
        val live = modelMetrics?.optJSONObject("live") ?: return ""
        val phase = live.optString("phase")
        val queued = live.optInt("queued", 0)
        if (phase.contains("think", true) || phase.contains("reason", true)) {
            val rate = live.optDouble("tok_s", 0.0)
            return "Resonerer" + if (rate > 0) " · ${rate.toInt()} tok/s" else ""
        }
        val total = live.optInt("prompt_total", 0).takeIf { it > 0 } ?: live.optInt("prompt_tokens", 0)
        val read = live.optInt("prompt_read", 0)
        if (phase.contains("prefill", true) || phase.contains("prompt", true) || phase.contains("reading", true) || (total > 0 && read > 0 && read < total)) {
            val percent = if (total > 0) ((read * 100) / total).coerceIn(0, 100) else 0
            val rate = live.optDouble("prefill_tok_s_mean", 0.0)
            return "Behandler kontekst ${count(total)}" + (if (percent > 0) " · $percent %" else "") + (if (rate > 0) " · ${rate.toInt()} tok/s" else "")
        }
        if (phase.contains("decode", true) || phase.contains("generat", true) || phase.contains("answer", true) || phase.contains("respond", true)) {
            val rate = live.optDouble("tok_s", 0.0)
            return "Genererer" + if (rate > 0) " · ${rate.toInt()} tok/s" else ""
        }
        if (queued > 0) return "I kø · $queued"
        val reused = live.optInt("reused", 0).takeIf { it > 0 } ?: (modelMetrics?.optJSONObject("request")?.optInt("reused", 0) ?: 0)
        if (reused > 0) {
            val tokens = live.optInt("prompt_tokens", 0).takeIf { it > 0 } ?: (modelMetrics?.optJSONObject("request")?.optInt("prompt_tokens", 0) ?: 0)
            val percent = if (tokens > 0) ((reused * 100) / tokens).coerceIn(0, 100) else 0
            return "Cache · ${count(reused)}" + (if (percent > 0) " · $percent %" else "")
        }
        return ""
    }

    private fun count(value: Int): String = when {
        value >= 1_000_000 -> "%.1fM".format(value / 1_000_000.0).replace(".0M", "M")
        value >= 10_000 -> "${value / 1000}K"
        else -> value.toString()
    }

    private fun phaseFor(tool: String): String = when (tool) {
        "bash" -> tr("Kjører Bash", "Running Bash")
        "read" -> tr("Leser filer", "Reading files")
        "edit", "write", "patch" -> tr("Endrer kode", "Editing code")
        "web_search" -> tr("Søker på nettet", "Searching the web")
        else -> tr("OMP arbeider", "OMP is working")
    }

    /**
     * The bridge tells us what the model is actually doing (loading, reading the
     * context, reasoning, writing, running a tool) and how long the turn has
     * been running. Showing that instead of a generic spinner is what makes a
     * slow prefill on a weak machine look like work instead of a hang.
     */
    private fun turnPhaseText(turn: JSONObject): String {
        val phase = turn.optString("phase")
        val tool = turn.optString("tool")
        val model = turn.optString("model")
        val seconds = turn.optLong("elapsedMs", 0L) / 1000
        val percent = if (turn.has("percent") && !turn.isNull("percent")) turn.optInt("percent", -1) else -1
        val rate = turn.optDouble("tokPerSec", 0.0)
        val parts = mutableListOf<String>()
        when (phase) {
            "starting" -> parts.add(tr("Forbereder", "Preparing"))
            "preparing" -> parts.add(tr("Forbereder OMP", "Preparing OMP"))
            "loading" -> parts.add(tr("Laster modellen", "Loading the model"))
            "unloading" -> parts.add(tr("Avlaster forrige modell", "Unloading the previous model"))
            "waiting_gpu" -> parts.add(tr("Venter på ledig GPU", "Waiting for a free GPU"))
            "prefill" -> parts.add(tr("Leser konteksten", "Reading the context"))
            "reasoning" -> parts.add(tr("Resonnerer", "Reasoning"))
            "generating" -> parts.add(tr("Skriver svaret", "Writing the answer"))
            "tool" -> parts.add(
                if (tool.isNotBlank()) tr("Bruker ", "Using ") + tool
                else tr("Bruker et verktøy", "Using a tool")
            )
            "compacting" -> parts.add(tr("Komprimerer konteksten", "Compacting the context"))
            "waiting_input" -> parts.add(tr("Venter på svar fra deg", "Waiting for your answer"))
            "stalled" -> parts.add(tr("Venter på motoren", "Waiting for the engine"))
            else -> parts.add(tr("Arbeider", "Working"))
        }
        if ((phase == "loading" || phase == "preparing") && model.isNotBlank()) parts.add(model)
        if (percent in 0..99) parts.add("$percent %")
        if (rate > 0) parts.add("${rate.toInt()} tok/s")
        if (seconds >= 5) parts.add("$seconds s")
        if (turn.optBoolean("slow")) parts.add(tr("fortsatt i gang", "still running"))
        return parts.joinToString(" · ")
    }

    private fun upsert(entry: Entry) {
        val index = messages.indexOfFirst { it.role == entry.role && it.id == entry.id }
        messages = if (index >= 0) messages.toMutableList().also { it[index] = entry } else messages + entry
    }

    private fun add(entry: Entry) {
        messages = messages + entry
    }

    private fun updateStreaming() {
        updateStreamingEntry(streamingText.toString(), streamingThinking.toString())
    }

    private fun updateStreamingEntry(text: String, thinking: String) {
        val index = messages.indexOfFirst { it.role == "assistant" && it.id == streamingId }
        if (index < 0) return
        messages = messages.toMutableList().also {
            it[index] = it[index].copy(text = text, thinking = thinking, streaming = true)
        }
    }

    private fun finalizeStreaming() {
        updateStreamingEntry(streamingText.toString(), streamingThinking.toString())
        val index = messages.indexOfFirst { it.role == "assistant" && it.id == streamingId }
        if (index >= 0) messages = messages.toMutableList().also { it[index] = it[index].copy(streaming = false) }
        streamingId = ""
    }

    // ---------------------------------------------------------------- actions

    fun send(text: String) {
        if (contextWindow > 0 && contextTokens > contextWindow) {
            error = tr(
                "Konteksten er full ($contextTokens av $contextWindow tok). Start en ny samtale for å fortsette.",
                "The context is full ($contextTokens of $contextWindow tokens). Start a new chat to continue.",
            )
            return
        }
        val p = pairing ?: return
        if (text.isBlank() || activeFile.isBlank()) return
        if (isVoiceMode()) phase(AssistantPhase.Thinking, tr("Tenker …", "Thinking …"))
        val optimistic = Entry(id = "local-" + System.currentTimeMillis() + "-" + (localSeq++), role = "user", text = text, timestamp = System.currentTimeMillis())
        messages = messages + optimistic
        modelSwitchText = ""
        turnCards = emptyList()
        projectChecks = emptyList()
        noticeText = ""
        modelMetrics = null
        draft = ""
        if (activeFile.isNotBlank()) bridge.saveDraft(activeFile, "")
        if (activeFile == freshSessionFile) {
            val computed = deriveTitle(text)
            if (computed.isNotBlank()) {
                activeTitle = computed
                viewModelScope.launch {
                    runCatching {
                        bridge.post("/api/sessions/name", JSONObject().apply {
                            put("file", activeFile)
                            put("cwd", activeCwd)
                            put("name", computed)
                        })
                    }
                }
                refresh()
            }
            freshSessionFile = ""
        }
        val attached = attachments
        attachments = emptyList()
        val promptText = if (attached.isEmpty()) text else text + "\n\nVedlegg:\n" + attached.joinToString("\n") { "- $it" }
        stream = StreamState(active = true, phase = "Klargjør OMP")
        viewModelScope.launch {
            kotlinx.coroutines.delay(45_000)
            if (stream.active && streamingId.isBlank() &&
                (stream.phase == "Klargjør OMP" || stream.phase.startsWith("Komprimerer"))) {
                error = if (compacting) {
                    "OMP komprimerer konteksten. Bruk stopp for å avbryte."
                } else {
                    "OMP klargjør fortsatt. Bruk stopp for å avbryte."
                }
            }
        }
        viewModelScope.launch {
            runCatching {
                val antallFoer = messages.size
                val fil = activeFile
                val promptBody = JSONObject().apply {
                    put("cwd", activeCwd)
                    put("file", activeFile)
                    put("text", promptText)
                    put("chatProfile", chatProfileJson())
                    if (thinkingLevel.isNotBlank() && activeProvider.isNotBlank() && activeModelId.isNotBlank()) {
                        put("thinking", JSONObject().apply {
                            put("provider", activeProvider)
                            put("id", activeModelId)
                            put("level", thinkingLevel)
                        })
                    }
                }
                // A model switch can still be finishing; wait for it instead of failing the send.
                var attempt = 0
                while (true) {
                    try {
                        bridge.post("/api/prompt", promptBody)
                        break
                    } catch (e: Exception) {
                        val msg = e.message.orEmpty()
                        if (attempt < 8 && (msg.contains("modellbytte") || msg.contains("modellbyttet"))) {
                            attempt++
                            kotlinx.coroutines.delay(1000)
                            continue
                        }
                        throw e
                    }
                }
                // Hvis stroemmen faller ut, henter denne svaret fra oekten.
                watchTurnInFile(fil, antallFoer)
            }.onFailure {
                val failureText = it.message.orEmpty()
                // Nothing reached the PC: take the optimistic bubble back and put
                // the text in the composer so it is not lost and not shown as sent.
                messages = messages.filterNot { entry -> entry.id == optimistic.id }
                draft = text
                if (activeFile.isNotBlank()) bridge.saveDraft(activeFile, text)
                if (isTurnBusyMessage(failureText)) {
                    // The previous answer is still running (usually a long prefill).
                    // Keep the progress on screen and say so, instead of failing.
                    busy = true
                    if (stream.phase.isBlank()) {
                        stream = stream.copy(active = true, phase = tr("Leser konteksten …", "Reading the context …"))
                    }
                    // A dialog is clearer than a banner here: the user asked for a
                    // message and there is nothing they did wrong.
                    turnBusyNotice = failureText
                    error = ""
                    return@onFailure
                }
                error = it.message ?: "Kunne ikke sende."
                busy = false
                stream = StreamState()
                // The bridge answers OMP_MISSING with an install hint; offer the
                // button instead of only showing the text.
                val message = it.message.orEmpty()
                if (message.contains("OMP", ignoreCase = true) && message.contains("install", ignoreCase = true)) {
                    ompMissing = true
                }
            }
            }
            sending = false
            // Vakt: hvis stroemmen tier (f.eks. naar OMP-runtimen restartes av
            // utlastingen), henter vi svaret fra oekten i stedet for aa bli
            // staaende i «Tenker».
            viewModelScope.launch {
                val file = activeFile
                var elapsed = 0
                while (elapsed < 150_000) {
                    delay(1500)
                    elapsed += 1500
                    if (file != activeFile) return@launch
                    if (!busy && !stream.active) {
                        if (elapsed >= 3000) reloadMessages(file)
                        return@launch
                    }
                }
                if (file == activeFile) {
                    busy = false
                    stream = StreamState()
                    error = tr("OMP svarte ikke i tide.", "OMP did not answer in time.")
                    reloadMessages(file)
                }
            }
    }

    /** Henter meldingene paa nytt - brukes naar stroemmen har gaatt glipp av svaret. */
    private suspend fun reloadMessages(file: String) {
        runCatching {
            val data = bridge.get("/api/session/messages", mapOf("file" to file))
            val array = data.optJSONArray("messages")
            messages = if (array == null) emptyList() else (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                Entry(
                    id = item.optString("id"),
                    role = item.optString("role"),
                    text = item.optString("text"),
                    thinking = item.optString("thinking"),
                    toolName = item.optString("toolName"),
                    command = item.optString("command"),
                    isError = item.optBoolean("isError"),
                    timestamp = item.optLong("timestamp"),
                )
            }.filter { it.text.isNotBlank() || it.thinking.isNotBlank() || it.toolName.isNotBlank() }
            data.optJSONObject("model")?.let { model ->
                model.optString("name").takeIf { it.isNotBlank() }?.let { activeModelName = it }
            }
        }
    }

    fun stop() {
        if (activeFile.isBlank()) return
        viewModelScope.launch {
            runCatching { bridge.post("/api/abort", JSONObject().apply { put("cwd", activeCwd); put("file", activeFile) }) }
            busy = false
            sending = false
            modelMetrics = null
            stream = StreamState(active = false)
        }
    }

    fun clearModelSwitchText() {
        if (modelSwitchPercent !in 0..99) modelSwitchText = ""
    }

    fun dismissError() { error = "" }

    fun reportError(message: String) { error = message }
    fun updateDraft(value: String) {
        draft = value
        if (activeFile.isNotBlank()) bridge.saveDraft(activeFile, value)
    }

    fun loadFs(path: String) {
        fsPath = path
        fsFile = null
        viewModelScope.launch {
            runCatching {
                val data = bridge.get("/api/fs/list", mapOf("path" to path))
                val array = data.optJSONArray("entries")
                fsEntries = if (array == null) emptyList() else (0 until array.length()).mapNotNull { index ->
                    val item = array.optJSONObject(index) ?: return@mapNotNull null
                    FsEntry(item.optString("name"), item.optString("path"), item.optString("type") == "dir", item.optLong("size"))
                }
            }.onFailure { error = it.message ?: "Kunne ikke lese mappen." }
        }
    }

    fun readFile(path: String) {
        viewModelScope.launch {
            runCatching {
                val data = bridge.get("/api/files/read", mapOf("path" to path))
                fsFile = FileContent(data.optString("path"), data.optString("content"), data.optLong("size"))
            }.onFailure { error = it.message ?: "Kunne ikke lese filen." }
        }
    }
    fun loadGit() {
        viewModelScope.launch {
            runCatching {
                val candidates = ArrayList<String>()
                if (activeCwd.isNotBlank()) candidates.add(activeCwd)
                val list = runCatching { bridge.get("/api/projects") }.getOrNull()
                list?.optJSONArray("projects")?.let { array ->
                    for (index in 0 until array.length()) {
                        array.optJSONObject(index)?.optString("path")?.takeIf { it.isNotBlank() }?.let { candidates.add(it) }
                    }
                }
                var loaded = false
                for (path in candidates.distinct()) {
                    val status = runCatching { bridge.get("/api/git/status", mapOf("path" to path)) }.getOrNull() ?: continue
                    gitStatus = status
                    val log = runCatching { bridge.get("/api/git/log", mapOf("path" to path)) }.getOrNull()
                    val commits = log?.optJSONArray("commits")
                    gitLog = if (commits == null) emptyList() else (0 until commits.length()).mapNotNull { commits.optJSONObject(it) }
                    loaded = true
                    break
                }
                if (!loaded) {
                    gitStatus = null
                    gitLog = emptyList()
                    error = "Fant ingen Git-repo blant prosjektene."
                }
            }.onFailure { gitStatus = null; error = it.message ?: "Git feilet." }
        }
    }

    fun stageAll() {
        if (activeCwd.isBlank()) return
        val files = ArrayList<String>()
        gitStatus?.optJSONArray("files")?.let { array ->
            for (index in 0 until array.length()) array.optJSONObject(index)?.optString("path")?.takeIf { it.isNotBlank() }?.let { files.add(it) }
        }
        viewModelScope.launch {
            runCatching {
                bridge.post("/api/git/stage", JSONObject().apply {
                    put("cwd", activeCwd)
                    put("files", org.json.JSONArray(files))
                })
            }.onFailure { error = it.message ?: "Kunne ikke stage filer." }
            loadGit()
        }
    }

    fun commit(message: String) {
        if (activeCwd.isBlank() || message.isBlank()) return
        viewModelScope.launch {
            runCatching { bridge.post("/api/git/commit", JSONObject().apply { put("cwd", activeCwd); put("message", message.trim()) }) }
                .onFailure { error = it.message ?: "Commit feilet." }
            loadGit()
        }
    }

    fun runCommand(command: String) {
        if (command.isBlank()) return
        terminalRunning = true
        viewModelScope.launch {
            runCatching {
                val cwd = if (activeCwd.isNotBlank()) activeCwd else {
                    bridge.get("/api/projects").optJSONArray("projects")?.optJSONObject(0)?.optString("path").orEmpty()
                }
                if (cwd.isBlank()) {
                    terminalOutput = "Ingen prosjektmappe valgt."
                    terminalRunning = false
                    return@launch
                }
                val data = bridge.post("/api/bash", JSONObject().apply { put("cwd", cwd); put("command", command) })
                val result = data.opt("result")
                terminalOutput = when (result) {
                    is JSONObject -> result.optString("output", result.toString())
                    null -> ""
                    else -> result.toString()
                }
            }.onFailure { terminalOutput = it.message ?: "Kommandoen feilet." }
            terminalRunning = false
        }
    }

    fun clearTerminal() { terminalOutput = "" }

    fun loadAdb() {
        viewModelScope.launch {
            runCatching { adbStatus = bridge.get("/api/adb/status") }
                .onFailure { error = it.message ?: "Kunne ikke hente ADB-status." }
        }
    }

    fun installAdb() {
        viewModelScope.launch {
            runCatching { bridge.post("/api/adb/install") }
                .onFailure { error = it.message ?: "Kunne ikke installere ADB." }
            loadAdb()
        }
    }

    fun loadWol() {
        viewModelScope.launch {
            runCatching { wolInfo = bridge.get("/api/wol/pairing") }
                .onFailure { wolInfo = null; error = it.message ?: "Kunne ikke hente Wake-on-LAN-status." }
        }
    }
    fun closeFile() { fsFile = null }
    fun canGoUp(): Boolean {
        if (fsPath.isBlank()) return false
        val trimmed = fsPath.trimEnd('\\', '/')
        val parent = trimmed.substringBeforeLast('\\', "").substringBeforeLast('/', "")
        return parent.isNotBlank() && parent != trimmed
    }

    fun fsUp() {
        if (fsPath.isBlank()) return
        val trimmed = fsPath.trimEnd('\\', '/')
        val parent = trimmed.substringBeforeLast('\\', "").substringBeforeLast('/', "")
        if (parent.isNotBlank() && parent != trimmed) loadFs(parent)
    }

    fun respondApproval(confirmed: Boolean? = null, value: String? = null, allowAlways: Boolean = false, cancelled: Boolean = false, answers: org.json.JSONArray? = null) {
        val pending = approval ?: return
        approval = null
        viewModelScope.launch {
            runCatching {
                bridge.post("/api/ask", JSONObject().apply {
                    put("cwd", activeCwd)
                    put("id", pending.optString("id"))
                    if (answers != null) put("answers", answers)
                    if (allowAlways) put("allowAlways", true)
                    if (cancelled) put("cancelled", true)
                    if (confirmed != null) put("confirmed", confirmed)
                    else if (value != null) put("value", value)
                })
            }.onFailure { error = it.message ?: "Kunne ikke svare på forespørselen." }
        }
    }

    fun uploadAttachment(name: String, bytes: ByteArray) {
        if (activeCwd.isBlank() || bytes.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                val data = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                val result = bridge.post("/api/upload", JSONObject().apply {
                    put("cwd", activeCwd)
                    put("files", org.json.JSONArray().apply {
                        put(JSONObject().apply { put("name", name); put("data", data) })
                    })
                })
                val saved = result.optJSONArray("files")
                if (saved != null) {
                    val list = attachments.toMutableList()
                    for (index in 0 until saved.length()) {
                        saved.optJSONObject(index)?.optString("relative")?.takeIf { it.isNotBlank() }?.let { list.add(it) }
                    }
                    attachments = list
                }
            }.onFailure { error = it.message ?: "Kunne ikke laste opp vedlegget." }
        }
    }

    fun clearAttachments() { attachments = emptyList() }

    fun renameSession(file: String, name: String) {
        if (file.isBlank() || name.isBlank()) return
        viewModelScope.launch {
            runCatching {
                bridge.post("/api/sessions/name", JSONObject().apply {
                    put("file", file); put("cwd", activeCwd); put("name", name.trim())
                })
            }.onFailure { error = it.message ?: "Kunne ikke endre navnet på samtalen." }
            refresh()
        }
    }

    fun archiveSession(file: String, archived: Boolean) {
        if (file.isBlank()) return
        viewModelScope.launch {
            runCatching { bridge.post("/api/sessions/archive", JSONObject().apply { put("file", file); put("archived", archived) }) }
                .onFailure { error = it.message ?: "Kunne ikke arkivere samtalen." }
            refresh()
        }
    }

    fun startEditing(path: String) {
        viewModelScope.launch {
            runCatching {
                val data = bridge.get("/api/files/read", mapOf("path" to path))
                editingContent = data.optString("content")
            }.onFailure { error = it.message ?: "Kunne ikke åpne filen." }
        }
    }

    fun updateEditing(value: String) { editingContent = value }


    fun stopEditing() { editingContent = null }

    fun saveFile(path: String, content: String) {
        viewModelScope.launch {
            runCatching {
                bridge.post("/api/files/write", JSONObject().apply { put("path", path); put("content", content) })
                editingContent = null
                readFile(path)
            }.onFailure { error = it.message ?: "Kunne ikke lagre filen." }
        }
    }

    fun deleteEntry(path: String) {
        viewModelScope.launch {
            runCatching {
                bridge.post("/api/fs/delete", JSONObject().apply { put("path", path) })
                loadFs(fsPath)
            }.onFailure { error = it.message ?: "Kunne ikke slette." }
        }
    }

    fun makeDir(path: String) {
        viewModelScope.launch {
            runCatching {
                bridge.post("/api/fs/mkdir", JSONObject().apply { put("path", path) })
                loadFs(fsPath)
            }.onFailure { error = it.message ?: "Kunne ikke opprette mappen." }
        }
    }

    // ------------------------------------------------------------ filjobber

    /** Kopierer en fil/mappe til [toDir] via bridgens jobb-API og følger fremdriften. */
    fun copyEntry(from: String, toDir: String) {
        if (from.isBlank() || toDir.isBlank() || fsJobRunning) return
        fsJobRunning = true
        fsJobText = "Starter kopiering …"
        fsJobPercent = -1
        bridge.saveCopyTarget(toDir)
        val name = java.io.File(from).name
        if (name.isBlank()) return
        val target = toDir.trimEnd('\\', '/') + "\\" + name
        viewModelScope.launch {
            runCatching {
                val data = bridge.post("/api/fs/copy", JSONObject().apply {
                    put("from", from)
                    put("to", target)
                })
                val id = data.optString("id")
                require(id.isNotBlank()) { "Bridgen startet ingen kopijobb." }
                activeFsJobId = id
                pollFsJob(id)
            }.onFailure {
                fsJobRunning = false
                fsJobText = ""
                error = it.message ?: "Kunne ikke kopiere."
            }
        }
    }

    private suspend fun pollFsJob(id: String) {
        while (true) {
            val data = runCatching { bridge.post("/api/fs/job", JSONObject().apply { put("id", id) }) }.getOrNull()
                ?: break
            val job = data.optJSONObject("job") ?: break
            val finished = job.optBoolean("finished")
            val jobError = job.optString("error")
            val stage = job.optString("stage").ifBlank {
                when {
                    !finished -> "running"
                    jobError.isNotBlank() -> "error"
                    else -> "done"
                }
            }
            val bytes = job.optLong("bytes")
            val total = job.optLong("total")
            fsJobPercent = if (total > 0) ((bytes * 100) / total).toInt().coerceIn(0, 100) else -1
            fsJobText = when {
                stage == "running" && total > 0 -> "Kopierer ${fsSize(bytes)} av ${fsSize(total)}"
                stage == "running" -> "Kopierer …"
                stage == "done" -> "Kopiert ${fsSize(total.coerceAtLeast(bytes))}"
                stage == "cancelled" -> "Kopieringen ble stoppet"
                stage == "error" -> "Kopieringen feilet"
                else -> fsJobText
            }
            if (stage == "done" || stage == "cancelled" || stage == "error" || job.optBoolean("finished")) {
                fsJobRunning = false
                if (stage == "error") error = job.optString("error").ifBlank { "Kopieringen feilet." }
                if (stage == "done") loadFs(fsPath)
                kotlinx.coroutines.delay(2200)
                if (!fsJobRunning) fsJobText = ""
                break
            }
            kotlinx.coroutines.delay(300)
        }
    }

    fun cancelFsJob() {
        val id = activeFsJobId
        if (id.isBlank()) return
        fsJobText = "Stopper …"
        viewModelScope.launch {
            runCatching { bridge.post("/api/fs/job", JSONObject().apply { put("id", id); put("action", "cancel") }) }
        }
    }

    fun lastCopyTarget(): String = bridge.loadCopyTarget()

    private fun fsSize(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
        bytes >= 1024L * 1024 -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
        bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f kB", bytes / 1024.0)
        else -> "$bytes B"
    }

    fun terminalStart() {
        if (terminalSocket != null) return
        viewModelScope.launch {
            runCatching {
                val cwd = if (activeCwd.isNotBlank()) activeCwd else {
                    bridge.get("/api/projects").optJSONArray("projects")?.optJSONObject(0)?.optString("path").orEmpty()
                }
                require(cwd.isNotBlank()) { "Ingen prosjektmappe valgt." }
                val data = bridge.post("/api/terminal/create", JSONObject().apply {
                    put("cwd", cwd); put("cols", 120); put("rows", 30)
                })
                val id = data.optString("id")
                require(id.isNotBlank()) { "Fikk ingen terminal." }
                terminalOutput = ""
                terminalRunning = true
                terminalSocket = bridge.terminalWebSocket(
                    id,
                    onText = { text -> terminalOutput += text },
                    onClosed = { terminalRunning = false; terminalSocket = null },
                )
            }.onFailure { terminalOutput = it.message ?: "Kunne ikke starte terminal." }
        }
    }

    fun terminalSend(input: String) {
        val socket = terminalSocket ?: return
        if (input.isBlank()) return
        socket.send(JSONObject().apply { put("type", "input"); put("data", input + "\r") }.toString())
    }

    fun terminalStop() {
        terminalSocket?.close(1000, "bye")
        terminalSocket = null
        terminalRunning = false
    }
    // ---------------------------------------------------------------- rutiner

    fun openRoutine(id: String) {
        activeRoutineId = id
    }

    fun createRoutine(name: String): String {
        val routine = Routine(id = UUID.randomUUID().toString(), name = name.ifBlank { "Ny rutine" })
        routines = routines + routine
        routineStore.save(routines)
        activeRoutineId = routine.id
        return routine.id
    }

    fun addTemplate() {
        if (routines.any { it.name == "Stemple inn" }) return
        routines = routines + stempleInnTemplate()
        routineStore.save(routines)
        routineNotice = "Malen «Stemple inn» er lagt til."
    }

    fun renameRoutine(id: String, name: String) {
        if (name.isBlank()) return
        updateRoutine(id) { it.copy(name = name.trim()) }
    }

    fun deleteRoutine(id: String) {
        routines = routines.filterNot { it.id == id }
        routineStore.save(routines)
        if (activeRoutineId == id) activeRoutineId = ""
    }

    fun addStep(routineId: String, step: RoutineStep) {
        updateRoutine(routineId) { it.copy(steps = it.steps + step) }
    }

    fun updateStep(routineId: String, index: Int, step: RoutineStep) {
        updateRoutine(routineId) { routine ->
            if (index !in routine.steps.indices) {
                routine
            } else {
                routine.copy(steps = routine.steps.toMutableList().also { it[index] = step })
            }
        }
    }

    fun deleteStep(routineId: String, index: Int) {
        updateRoutine(routineId) { routine ->
            if (index !in routine.steps.indices) routine else routine.copy(steps = routine.steps.filterIndexed { at, _ -> at != index })
        }
    }

    fun moveStep(routineId: String, index: Int, delta: Int) {
        updateRoutine(routineId) { routine ->
            val target = index + delta
            if (index !in routine.steps.indices || target !in routine.steps.indices) {
                routine
            } else {
                val steps = routine.steps.toMutableList()
                val moved = steps.removeAt(index)
                steps.add(target, moved)
                routine.copy(steps = steps)
            }
        }
    }

    private fun updateRoutine(id: String, block: (Routine) -> Routine) {
        routines = routines.map { if (it.id == id) block(it) else it }
        routineStore.save(routines)
    }

    /** Runs the routine step by step; STOPP cancels the job between (and during) steps. */
    fun startRoutine(routine: Routine) {
        if (routineJob?.isActive == true) return
        if (routine.steps.isEmpty()) {
            routineNotice = "Rutinen «${routine.name}» har ingen steg ennå."
            return
        }
        routineNotice = ""
        routineRun = RoutineRunState(routine.name, routine.steps.size, 0, "Starter …", running = true)
        updateRoutineNotification()
        routineJob = viewModelScope.launch {
            try {
                for ((index, step) in routine.steps.withIndex()) {
                    routineRun = routineRun?.copy(
                        index = index + 1,
                        label = stepSummary(step, lang == AppLang.NB),
                        running = true,
                        error = "",
                    )
                    updateRoutineNotification()
                    runRoutineStep(step)
                    kotlinx.coroutines.delay(220)
                }
                routineRun = routineRun?.copy(index = routine.steps.size, running = false, done = true, label = "Ferdig")
                Notifications.routineFinished(getApplication())
                markRoutineResult(routine.id, "OK")
            } catch (cancelled: CancellationException) {
                routineRun = routineRun?.copy(running = false, done = true, stopped = true, label = "Stoppet")
                Notifications.routineFinished(getApplication())
                markRoutineResult(routine.id, "Stoppet")
                throw cancelled
            } catch (failure: Exception) {
                routineRun = routineRun?.copy(
                    running = false,
                    done = true,
                    error = failure.message ?: "Steget feilet.",
                )
                Notifications.routineFinished(getApplication())
                markRoutineResult(routine.id, "Feil")
            }
        }
    }

    /** Keeps a STOPP action reachable while the routine opens other apps. */
    private fun updateRoutineNotification() {
        val run = routineRun ?: return
        if (!run.running) return
        val body = if (run.total > 0) {
            "Steg ${run.index.coerceAtLeast(1)} av ${run.total} · ${run.label}"
        } else {
            run.label
        }
        Notifications.routineRunning(getApplication(), body)
    }

    fun stopRoutine() {
        routineJob?.cancel()
        routineJob = null
        routineRun = routineRun?.copy(running = false, done = true, stopped = true, label = "Stoppet")
        Notifications.routineFinished(getApplication())
    }

    fun dismissRoutineRun() {
        routineRun = null
        Notifications.routineFinished(getApplication())
    }

    // ---- Fase 16b: tilgjengelighetstjeneste og innspilling ----

    var recording by mutableStateOf(false)
        private set
    var recordedSteps by mutableStateOf<List<RoutineStep>>(emptyList())
        private set
    var recordingNotice by mutableStateOf("")
        private set

    fun openAccessibilitySettings() {
        val intent = android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { getApplication<Application>().startActivity(intent) }
    }

    fun startRecording() {
        if (!RoutineDevice.isReady()) {
            recordingNotice = tr("Slå på tilgjengelighetstjenesten først.", "Turn on the accessibility service first.")
            return
        }
        RoutineRecorder.start()
        recordedSteps = emptyList()
        recordingNotice = ""
        recording = true
        Notifications.recording(getApplication(), 0)
    }

    fun stopRecording() {
        val steps = RoutineRecorder.stop()
        recordedSteps = steps
        recording = false
        Notifications.recordingFinished(getApplication())
        if (steps.isEmpty()) {
            recordingNotice = tr("Fant ingen handlinger å lagre.", "No actions were recorded.")
            return
        }
        val stamp = java.text.SimpleDateFormat("d.MM HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
        val routine = Routine(
            id = UUID.randomUUID().toString(),
            name = tr("Innspilling ", "Recording ") + stamp,
            steps = steps,
        )
        routines = listOf(routine) + routines
        routineStore.save(routines)
        recordingNotice = tr(
            "Lagret «${routine.name}» med ${steps.size} steg.",
            "Saved «${routine.name}» with ${steps.size} steps.",
        )
    }

    fun cancelRecording() {
        RoutineRecorder.cancel()
        recording = false
        recordedSteps = emptyList()
        Notifications.recordingFinished(getApplication())
        recordingNotice = tr("Innspillingen ble avbrutt.", "Recording cancelled.")
    }

    fun clearRecordingNotice() {
        recordingNotice = ""
    }

    // ---- Fase 16c/16d: triggere, steder og skiftplan ----

    fun triggerSummary(routine: Routine): String =
        TriggerEngine.describe(routine.trigger, places, lang == AppLang.NB)

    fun setRoutineTrigger(id: String, trigger: Trigger) {
        updateRoutine(id) { it.copy(trigger = trigger) }
        TriggerScheduler.schedule(getApplication())
        TriggerAlarms.rescheduleAll(getApplication())
    }

    fun setRoutineAutoRun(id: String, autoRun: Boolean) {
        updateRoutine(id) { it.copy(autoRun = autoRun) }
    }

    fun addPatternShifts(days: Set<Int>, startHour: Int, endHour: Int, weeks: Int) {
        val generated = ShiftStore.pattern(days, startHour, endHour, weeks)
        shifts = (shifts + generated).distinctBy { it.start }.sortedBy { it.start }
        shiftStore.save(shifts)
        recordingNotice = tr("La til ${generated.size} skift.", "Added ${generated.size} shifts.")
    }

    fun importShifts(text: String) {
        val (parsed, rejects) = ShiftStore.parse(text)
        shifts = (shifts + parsed).distinctBy { it.start }.sortedBy { it.start }
        shiftStore.save(shifts)
        recordingNotice = if (rejects.isEmpty()) {
            tr("La til ${parsed.size} skift.", "Added ${parsed.size} shifts.")
        } else {
            tr(
                "La til ${parsed.size} skift. ${rejects.size} linjer ble ikke forstått.",
                "Added ${parsed.size} shifts. ${rejects.size} lines were not understood.",
            )
        }
    }

    fun deleteShift(id: String) {
        shifts = shifts.filterNot { it.id == id }
        shiftStore.save(shifts)
    }

    fun clearShifts() {
        shifts = emptyList()
        shiftStore.save(shifts)
    }

    fun addPlace(name: String, lat: Double, lng: Double, radius: Int) {
        places = places + Place(UUID.randomUUID().toString(), name.ifBlank { "Sted" }, lat, lng, radius)
        placeStore.save(places)
    }

    fun deletePlace(id: String) {
        places = places.filterNot { it.id == id }
        placeStore.save(places)
    }

    fun currentLocation(): Pair<Double, Double>? = TriggerEngine.lastLocation(getApplication())

    suspend fun requestLocation(): Pair<Double, Double>? = TriggerEngine.currentLocation(getApplication())

    fun startRoutineById(id: String) {
        routines.firstOrNull { it.id == id }?.let { startRoutine(it) }
    }

    fun checkTriggersNow() {
        val now = System.currentTimeMillis()
        val location = TriggerEngine.lastLocation(getApplication())
        val due = routines.filter {
            it.trigger.type != "manual" &&
                TriggerEngine.dueNow(it.trigger, now, shifts, places, location, it.lastRunAt)
        }
        if (due.isEmpty()) {
            recordingNotice = tr("Ingen triggere er klare nå.", "No triggers are due right now.")
            return
        }
        due.forEach { startRoutine(it) }
    }

    private suspend fun runRoutineStep(step: RoutineStep) {
        RoutineRunner.runStep(getApplication(), step)
    }
    private suspend fun devicePost(action: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        bridge.post("/api/device/action", JSONObject().apply {
            put("device", "android")
            put("action", action)
            extra()
        })

    private fun markRoutineResult(id: String, result: String) {
        updateRoutine(id) { it.copy(lastRunAt = System.currentTimeMillis(), lastResult = result) }
    }

    fun loadDeviceApps() {
        viewModelScope.launch {
            runCatching {
                val data = devicePost("apps")
                val array = data.optJSONArray("apps")
                deviceApps = if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.isNotBlank() } }
            }.onFailure { routineNotice = "Kunne ikke hente apper: ${it.message}" }
        }
    }

    fun loadDeviceScreen() {
        viewModelScope.launch {
            runCatching {
                val data = devicePost("screen")
                val encoded = data.optString("image")
                require(encoded.isNotBlank()) { "Tomt skjermbilde." }
                val bytes = Base64.decode(encoded, Base64.DEFAULT)
                val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                requireNotNull(bitmap) { "Kunne ikke lese skjermbildet." }
                routineScreen = bitmap
                routineNotice = ""
            }.onFailure {
                routineScreen = null
                routineNotice = "Kunne ikke hente skjermbilde: ${it.message}"
            }
        }
    }

    fun selectTheme(id: String) { themeId = id; bridge.saveThemeId(id) }

    /** Bruker bridgens chatProfile (chat | plan | build), likt Desktop. */
    private fun applyChatProfile(profile: JSONObject) {
        val mode = profile.optString("mode")
        if (mode in CHAT_MODES) chatMode = mode
        chatLight = profile.optBoolean("light", chatLight)
    }

    fun chooseChatMode(mode: String) {
        if (mode !in CHAT_MODES || mode == chatMode) return
        chatMode = mode
        bridge.saveChatMode(mode)
    }

    fun chooseReasoning(level: String) {
        if (level == reasoningLevel) return
        reasoningLevel = level
        viewModelScope.launch {
            runCatching { bridge.post("/api/reasoning", JSONObject().put("level", level)) }
        }
    }

    fun loadReasoning() {
        viewModelScope.launch {
            runCatching {
                bridge.get("/api/reasoning").optString("level").takeIf { it.isNotBlank() }?.let { reasoningLevel = it }
            }
        }
    }

    fun clearLoopGuard() {
        loopGuardText = ""
        loopGuardCanRetry = false
    }

    fun retryLast() {
        loopGuardText = ""
        loopGuardCanRetry = false
        viewModelScope.launch {
            runCatching {
                bridge.post("/api/retry", JSONObject().apply {
                    put("cwd", activeCwd)
                    put("file", activeFile)
                })
            }.onFailure { error = it.message ?: "Kunne ikke prøve igjen" }
        }
    }

    fun compactContext() {
        contextNoticeLevel = ""
        contextNoticeText = ""
        viewModelScope.launch {
            runCatching { bridge.post("/api/context/compact", JSONObject().put("cwd", activeCwd)) }
                .onSuccess { noticeText = tr("Konteksten er komprimert. Neste melding starter med et sammendrag.", "Context compacted. The next message starts with a summary.") }
                .onFailure { error = it.message ?: "Kunne ikke komprimere" }
        }
    }

    private fun updateContextNotice() {
        if (contextWindow <= 0 || contextTokens <= 0) { contextNoticeLevel = ""; return }
        val percent = contextTokens * 100 / contextWindow
        val level = when {
            percent >= 90 -> "critical"
            percent >= 75 -> "warning"
            else -> ""
        }
        if (level.isBlank()) { contextNoticeLevel = ""; contextNoticeText = ""; return }
        if (contextNoticeLevel == level) return
        contextNoticeLevel = level
        contextNoticeText = if (level == "critical") {
            tr("Konteksten er $percent % full. Komprimer eller start en ny samtale.", "Context is $percent% full. Compact or start a new chat.")
        } else {
            tr("Konteksten er $percent % full. Du kan komprimere for å beholde oversikten.", "Context is $percent% full. You can compact to keep the overview.")
        }
    }

    fun chooseChatLight(light: Boolean) {
        if (light == chatLight) return
        chatLight = light
        bridge.saveChatLight(light)
    }

    fun chatProfileJson(): JSONObject = JSONObject().apply {
        put("mode", chatMode)
        put("light", chatLight)
    }

    fun selectLang(value: AppLang) {
        lang = value
        bridge.saveLang(value.name)
    }

    fun chooseDrawerLayout(layout: SidebarLayout) {
        drawerLayout = layout
        bridge.saveDrawerLayout(layout.id)
    }

    fun tr(nb: String, en: String): String = if (lang == AppLang.EN) en else nb
    fun dismissNotice() { noticeText = "" }

    fun dismissTurnBusyNotice() { turnBusyNotice = "" }

    /**
     * The bridge answers with TURN_ACTIVE when a previous answer is still running
     * (often a long prefill). That is not an error: the app must keep showing the
     * progress and the message, not clear it and paint a red banner.
     */
    private fun isTurnBusyMessage(message: String): Boolean {
        val text = message.lowercase()
        return text.contains("fortsatt (") || text.contains("vent til") || text.contains("venter p\u00e5 svar")
    }

    fun togglePin(file: String) {
        val next = pinned.toMutableSet()
        if (!next.add(file)) next.remove(file)
        pinned = next
        bridge.setPinned(next)
    }

    fun isUnread(session: SessionInfo): Boolean {
        val seen = seenCounts[session.file] ?: return false
        return session.messageCount > seen
    }

    fun markSeen(file: String, count: Int) {
        if (file.isBlank()) return
        seenCounts = seenCounts + (file to count)
        bridge.markSeen(file, count)
    }

    fun markAllRead() {
        sessions.forEach { markSeen(it.file, it.messageCount) }
    }

    fun regenerate() {
        val entry = messages.lastOrNull { it.role == "user" && !it.id.startsWith("local-") } ?: return
        if (activeCwd.isBlank() || activeFile.isBlank()) return
        viewModelScope.launch {
            runCatching {
                bridge.post("/api/regenerate", JSONObject().apply {
                    put("cwd", activeCwd)
                    put("file", activeFile)
                    put("entryId", entry.id)
                    put("text", entry.text)
                })
            }.onFailure { error = it.message ?: "Kunne ikke regenerere." }
        }
    }

    private fun loadTurnCards(file: String) {
        viewModelScope.launch {
            runCatching {
            val data = bridge.get("/api/omp/turns", mapOf("cwd" to activeCwd, "file" to file))
            val cards = data.optJSONArray("cards")
            turnCards = if (cards == null) emptyList() else (0 until cards.length()).mapNotNull { cards.optJSONObject(it) }
            val checks = data.optJSONArray("checks")
            projectChecks = if (checks == null) emptyList() else (0 until checks.length()).mapNotNull { checks.optJSONObject(it) }
                val todos = data.optJSONArray("todos")
                if (todos != null) todoPhases = todos
            }
        }
    }
    fun loadLocalModels() {
        viewModelScope.launch {
            runCatching {
                val data = bridge.get("/api/local/models")
                val array = data.optJSONArray("models")
                localModels = if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            }.onFailure { error = it.message ?: "Kunne ikke hente lokale modeller." }
        }
    }

    fun startLocalModel(id: String) {
        if (id.isBlank()) return
        viewModelScope.launch {
            runCatching { bridge.post("/api/local/models/start", JSONObject().apply { put("id", id) }) }
                .onFailure { error = it.message ?: "Kunne ikke starte modellen." }
            loadLocalModels()
        }
    }

    fun stopLocalModel(id: String) {
        if (id.isBlank()) return
        viewModelScope.launch {
            runCatching { bridge.post("/api/local/models/stop", JSONObject().apply { put("id", id) }) }
                .onFailure { error = it.message ?: "Kunne ikke stoppe modellen." }
            loadLocalModels()
        }
    }
    // ------------------------------------------------- leverandører og modeller

    var providerCatalog by mutableStateOf<List<JSONObject>>(emptyList())
        private set
    var providerStatus by mutableStateOf("")
        private set
    var providerModels by mutableStateOf<List<String>>(emptyList())
        private set
    var providerBusy by mutableStateOf(false)
        private set
    var installedModels by mutableStateOf<List<JSONObject>>(emptyList())
        private set
    var modelPullText by mutableStateOf("")
        private set
    var modelPullPercent by mutableStateOf(-1)
        private set
    var modelPullBusy by mutableStateOf(false)
        private set

    /** Katalogen fra bridgen: samme liste som Desktop viser i Innstillinger. */
    fun loadProviderCatalog() {
        viewModelScope.launch {
            runCatching {
                val data = bridge.get("/api/providers")
                val array = data.optJSONArray("providers") ?: return@runCatching
                providerCatalog = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            }.onFailure { error = it.message ?: "Kunne ikke hente leverandørene." }
        }
    }

    fun saveProvider(id: String, apiKey: String, baseUrl: String, model: String) {
        if (id.isBlank()) return
        providerBusy = true
        viewModelScope.launch {
            runCatching {
                bridge.post("/api/providers/save", JSONObject().apply {
                    put("id", id)
                    put("apiKey", apiKey.trim())
                    put("baseUrl", baseUrl.trim())
                    put("model", model.trim())
                })
                providerStatus = "Lagret"
                loadProviderCatalog()
            }.onFailure { providerStatus = it.message ?: "Kunne ikke lagre nøkkelen." }
            providerBusy = false
        }
    }

    fun fetchProviderModels(id: String) {
        if (id.isBlank()) return
        providerBusy = true
        providerStatus = "Henter modeller …"
        providerModels = emptyList()
        viewModelScope.launch {
            runCatching {
                val data = bridge.post("/api/providers/models", JSONObject().put("id", id))
                val array = data.optJSONArray("models")
                providerModels = if (array == null) emptyList() else (0 until array.length()).map { array.optString(it) }
                providerStatus = if (data.optBoolean("ok")) {
                    "${providerModels.size} modeller funnet"
                } else {
                    data.optString("error").ifBlank { "Fant ingen modeller." }
                }
            }.onFailure { providerStatus = it.message ?: "Kunne ikke hente modellene." }
            providerBusy = false
        }
    }

    fun clearProviderModels() {
        providerModels = emptyList()
        providerStatus = ""
    }

    fun loadInstalledModels() {
        viewModelScope.launch {
            runCatching {
                val data = bridge.get("/api/models/installed")
                val array = data.optJSONArray("models") ?: return@runCatching
                installedModels = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            }.onFailure { error = it.message ?: "Kunne ikke hente modellene på PC-en." }
        }
    }

    fun pullModel(name: String) {
        val target = name.trim()
        if (target.isBlank() || modelPullBusy) return
        modelPullBusy = true
        modelPullPercent = -1
        modelPullText = "Starter nedlasting av $target …"
        bridge.savePullModel(target)
        viewModelScope.launch {
            runCatching {
                val start = bridge.post("/api/models/pull", JSONObject().put("name", target))
                val id = start.optString("id")
                while (true) {
                    kotlinx.coroutines.delay(1200)
                    val state = bridge.get("/api/models/job", mapOf("id" to id)).optJSONObject("job") ?: break
                    modelPullPercent = state.optInt("percent", -1)
                    modelPullText = when (state.optString("state")) {
                        "done" -> "Ferdig: $target"
                        "failed" -> state.optString("error").ifBlank { "Nedlastingen feilet." }
                        else -> "Laster ned $target … $modelPullPercent %"
                    }
                    if (state.optString("state") != "running") break
                }
                loadInstalledModels()
            }.onFailure { modelPullText = it.message ?: "Nedlastingen feilet." }
            modelPullBusy = false
        }
    }

    fun deleteInstalledModel(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            runCatching {
                val data = bridge.post("/api/models/delete", JSONObject().put("name", name))
                modelPullText = if (data.optBoolean("ok")) "Slettet $name" else data.optString("error")
                loadInstalledModels()
            }.onFailure { modelPullText = it.message ?: "Kunne ikke slette modellen." }
        }
    }

    fun lastPullModel(): String = bridge.loadPullModel()

    fun loadProviders() {
        viewModelScope.launch {
            runCatching {
                val data = bridge.get("/api/omp/credentials")
                val array = data.optJSONArray("credentials")
                providers = if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            }.onFailure { error = it.message ?: "Kunne ikke hente leverandører." }
        }
    }

    fun addProvider(id: String, key: String, baseUrl: String) {
        if (id.isBlank() || key.isBlank()) return
        viewModelScope.launch {
            runCatching {
                bridge.post("/api/omp/credentials", JSONObject().apply {
                    put("provider", id.trim().lowercase())
                    put("apiKey", key.trim())
                })
                loadProviders()
            }.onFailure { error = it.message ?: "Kunne ikke lagre nøkkelen." }
        }
    }

    fun deleteProvider(id: String) {
        if (id.isBlank()) return
        viewModelScope.launch {
            runCatching {
                bridge.delete("/api/omp/credentials", mapOf("id" to id))
                loadProviders()
            }.onFailure { error = it.message ?: "Kunne ikke slette leverandøren." }
        }
    }
    fun loadFolders(path: String) {
        folderPath = path
        viewModelScope.launch {
            runCatching {
                val data = bridge.get("/api/folders", mapOf("path" to path))
                val array = data.optJSONArray("dirs")
                folders = if (array == null) emptyList() else (0 until array.length()).mapNotNull { index ->
                    val item = array.optJSONObject(index) ?: return@mapNotNull null
                    FsEntry(item.optString("name"), item.optString("path"), true, 0)
                }
            }.onFailure { error = it.message ?: "Kunne ikke lese mappen." }
        }
    }

    fun makeFolder(path: String) {
        viewModelScope.launch {
            runCatching { bridge.post("/api/fs/mkdir", JSONObject().apply { put("path", path) }) }
                .onFailure { error = it.message ?: "Kunne ikke opprette mappen." }
            loadFolders(folderPath)
        }
    }

    fun deleteFolder(path: String) {
        viewModelScope.launch {
            runCatching { bridge.post("/api/fs/delete", JSONObject().apply { put("path", path) }) }
                .onFailure { error = it.message ?: "Kunne ikke slette mappen." }
            loadFolders(folderPath)
        }
    }

    fun renameFolder(from: String, to: String) {
        if (from.isBlank() || to.isBlank()) return
        viewModelScope.launch {
            runCatching { bridge.post("/api/fs/rename", JSONObject().apply { put("from", from); put("to", to) }) }
                .onFailure { error = it.message ?: "Kunne ikke endre navnet på mappen." }
            loadFolders(folderPath)
        }
    }

    fun registerProject(path: String) {
        if (path.isBlank()) return
        viewModelScope.launch {
            runCatching { bridge.post("/api/projects/create", JSONObject().apply { put("path", path) }) }
                .onFailure { error = it.message ?: "Kunne ikke registrere prosjektet." }
            loadRegistry()
        }
    }

    fun checkUpdate() {
        viewModelScope.launch(Dispatchers.IO) {
            val body = bridge.githubLatestRelease() ?: return@launch
            runCatching {
                val release = JSONObject(body)
                val assets = release.optJSONArray("assets") ?: return@runCatching
                val pattern = Regex("Chat-OMP-OMP-Native-([0-9.]+)\\\\.apk")
                var latest: String? = null
                for (index in 0 until assets.length()) {
                    val name = assets.optJSONObject(index)?.optString("name").orEmpty()
                    latest = pattern.find(name)?.groupValues?.get(1) ?: latest
                }
                if (latest != null && latest != BuildConfig.VERSION_NAME) {
                    updateTag = latest
                    updateStatus = "Ny versjon $latest tilgjengelig"
                } else {
                    updateStatus = "Du kjører nyeste versjon"
                }
            }
        }
    }

    fun dismissUpdate() { updateTag = null }
    fun thinkingLabel(level: String): String = when (level) {
        "off" -> "Av"
        "minimal" -> "Minimalt"
        "low" -> "Lavt"
        "medium" -> "Middels"
        "high" -> "Høyt"
        "xhigh" -> "Ekstra høyt"
        "max" -> "Maks"
        "on" -> "På"
        else -> level
    }

    fun selectThinkingLevel(level: String) {
        thinkingLevel = level
        if (activeProvider.isNotBlank() && activeModelId.isNotBlank()) {
            bridge.saveThinking(activeProvider, activeModelId, level)
        }
    }

    private fun syncThinking(provider: String, modelId: String) {
        activeProvider = provider
        activeModelId = modelId
        val model = models.firstOrNull {
            it.optString("provider") == provider && it.optString("id") == modelId
        }
        val metadata = model?.optJSONObject("thinking")
        val efforts = mutableListOf<String>()
        val array = metadata?.optJSONArray("efforts")
        if (array != null) {
            for (index in 0 until array.length()) {
                array.optString(index).takeIf { it.isNotBlank() }?.let { efforts.add(it) }
            }
        }
        if (efforts.isEmpty() && metadata?.optString("mode") == "toggle") efforts.add("on")
        // Local engines do not always advertise their levels; never hide the selector for them.
        if (efforts.isEmpty() && provider.lowercase() in listOf("llama.cpp", "ollama", "strata", "llamacpp")) {
            efforts.addAll(listOf("minimal", "low", "medium", "high"))
        }
        thinkingLevels = efforts.distinct()
        val stored = bridge.loadThinking(provider, modelId)
        thinkingLevel = when {
            stored.isNotBlank() && stored in thinkingLevels -> stored
            stateThinkingLevel.isNotBlank() && stateThinkingLevel in thinkingLevels -> stateThinkingLevel
            else -> thinkingLevels.firstOrNull() ?: ""
        }
    }
    fun openDiff(path: String, diff: String) {
        diffTitle = path
        diffText = diff.ifBlank { "Ingen diff tilgjengelig for denne filen." }
    }

    fun closeDiff() { diffText = null }

    fun deleteSession(file: String) {
        if (file.isBlank()) return
        viewModelScope.launch {
            runCatching { bridge.delete("/api/session", mapOf("file" to file)) }
                .onFailure { error = it.message ?: "Kunne ikke slette samtalen." }
            pinned = pinned - file
            seenCounts = seenCounts - file
            if (file == activeFile) {
                activeFile = ""
                activeTitle = ""
                messages = emptyList()
            }
            refresh()
        }
    }

    fun deleteProject(id: String) {
        if (id.isBlank()) return
        viewModelScope.launch {
            runCatching { bridge.delete("/api/projects", mapOf("id" to id, "physical" to "1")) }
                .onFailure { error = it.message ?: "Kunne ikke slette prosjektet." }
            loadRegistry()
            loadProjects()
            refresh()
        }
    }

    private fun deriveTitle(text: String): String {
        var value = text.trim().lineSequence().firstOrNull().orEmpty().trim()
        val fillers = listOf(
            "hvis du kan ", "hvis du kunne ", "hvis dere kan ", "kan du ", "kunne du ", "kan dere ",
            "kunne dere ", "jeg vil at du ", "jeg vil ", "jeg trenger at du ", "jeg trenger ",
            "vennligst ", "vær så snill ", "er det mulig å ", "er det mulig at du ", "please ",
            "could you ", "can you ", "i want you to ", "i want ", "i need you to ", "i need ",
        )
        var changed = true
        while (changed) {
            changed = false
            for (filler in fillers) {
                if (value.length > filler.length && value.lowercase().startsWith(filler)) {
                    value = value.substring(filler.length).trim()
                    changed = true
                }
            }
        }
        value = value.replace(Regex("^(en|ei|noen) (bra|god|fin) ", RegexOption.IGNORE_CASE), "")
        val imperative = mapOf(
            "finne" to "Finn", "sjekke" to "Sjekk", "lage" to "Lag", "skrive" to "Skriv",
            "sette" to "Sett", "vise" to "Vis", "forklare" to "Forklar", "hjelpe" to "Hjelp",
            "endre" to "Endre", "rette" to "Rett", "legge" to "Legg", "teste" to "Test",
            "installere" to "Installer", "oppdatere" to "Oppdater", "søke" to "Søk", "kjøre" to "Kjør",
            "bygge" to "Bygg", "fjerne" to "Fjern", "slette" to "Slett", "lese" to "Les",
        )
        val firstWord = value.substringBefore(' ').lowercase()
        imperative[firstWord]?.let { value = it + value.substring(firstWord.length) }
        value = value
            .replace(Regex("\\bai\\b", RegexOption.IGNORE_CASE), "AI")
            .replace(Regex("\\bgpu\\b", RegexOption.IGNORE_CASE), "GPU")
            .replace(Regex("\\bcpu\\b", RegexOption.IGNORE_CASE), "CPU")
            .replace(Regex("\\bapi\\b", RegexOption.IGNORE_CASE), "API")
            .replace(Regex("\\bpc\\b", RegexOption.IGNORE_CASE), "PC")
            .replace(Regex("\\barc\\b", RegexOption.IGNORE_CASE), "Arc")
            .replace(Regex("\\b(b\\d{3,4})\\b", RegexOption.IGNORE_CASE)) { it.groupValues[1].uppercase() }
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimEnd('.', '?', '!', ',', ':', ';')
        if (value.isBlank()) value = text.trim().take(40)
        if (value.length > 48) {
            val cut = value.substring(0, 48)
            val lastSpace = cut.lastIndexOf(' ')
            value = (if (lastSpace > 24) cut.substring(0, lastSpace) else cut).trimEnd(',', '.', ':', ';', '-') + "…"
        }
        return value.replaceFirstChar { if (it.isLowerCase()) it.titlecase(java.util.Locale.getDefault()) else it.toString() }
    }

    override fun onCleared() {
        stopEvents()
        super.onCleared()
    }

    private fun enc(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

    // ------------------------------------------------------------- assistenten

    private val assistantMic = AssistantAudio.Mic()
    private var listenJob: Job? = null
    private var partialJob: Job? = null
    private var bargeJob: Job? = null
    private var voiceUntil = 0L
    @Volatile private var partialBusy = false

    var assistantPhase by mutableStateOf(AssistantPhase.Idle)
        private set
    var assistantStep by mutableStateOf("")
        private set
    var assistantListening by mutableStateOf(false)
        private set
    var assistantLevel by mutableStateOf(0f)
        private set
    var assistantNotice by mutableStateOf("")
        private set
    /** Modellene broen lastet ut da talemodus startet - vises naar du avslutter. */
    var assistantUnloaded by mutableStateOf<List<String>>(emptyList())
        private set
    var assistantConfirmExit by mutableStateOf(false)
        private set
    var assistantVoice by mutableStateOf("")
        private set
    /**
     * Modellen som svarer i talemodus. Sky-modellen er standard fordi den alltid
     * passer i VRAM sammen med stemmen; lokale modeller kan velges.
     */
    var voiceModel by mutableStateOf("")
        private set
    /** True naar samtalen faktisk bruker talemodellen. */
    var assistantModelReady by mutableStateOf(false)
        private set
    /** Satt naar konteksten er stor nok til at hun har sagt fra: 75 eller 90. */
    var assistantContextWarn by mutableStateOf(0)
        private set

    private var lastContextWarn = 0
    private var reasoningLoaded = false

    val assistantContextPercent: Int
        get() = if (contextWindow > 0) (contextTokens * 100 / contextWindow) else 0

    /** Sier fra naar konteksten blir stor, men bare én gang per terskel. */
    private fun maybeWarnContext() {
        if (!isVoiceMode()) return
        val percent = assistantContextPercent
        val threshold = when {
            percent >= CONTEXT_WARN_HIGH -> CONTEXT_WARN_HIGH
            percent >= CONTEXT_WARN_LOW -> CONTEXT_WARN_LOW
            else -> 0
        }
        if (threshold == 0 || threshold <= lastContextWarn) return
        lastContextWarn = threshold
        assistantContextWarn = threshold
        speakAssistant(
            if (threshold >= CONTEXT_WARN_HIGH) {
                tr("Konteksten er nesten full. Start en ny talesamtale, eller bytt til en sky-modell.",
                   "The context is almost full. Start a new voice chat, or switch to a cloud model.")
            } else {
                tr("Konteksten begynner å bli full. Vil du starte en ny talesamtale, eller bytte til en sky-modell?",
                   "The context is getting full. Start a new voice chat, or switch to a cloud model?")
            },
        )
    }

    /** Ny samtale uten aa forlate talemodus. */
    fun startNewVoiceChat() {
        val cwd = activeCwd.ifBlank { sessions.firstOrNull()?.cwd.orEmpty() }
        if (cwd.isBlank()) return
        lastContextWarn = 0
        assistantContextWarn = 0
        newSession(cwd)
        voiceUntil = System.currentTimeMillis() + 120_000
        viewModelScope.launch {
            var waited = 0
            while (activeFile.isBlank() && waited < 50) {
                delay(100)
                waited += 1
            }
            if (!assistantListening && assistantPhase != AssistantPhase.Speaking) beginListening()
        }
    }

    /** Bytter til en sky-modell og frigjoer samtidig VRAM. */
    fun switchToCloudVoiceModel() {
        lastContextWarn = 0
        assistantContextWarn = 0
        switchVoiceModelSafely(preferCloud = true)
    }

    private fun isLocalProvider(provider: String): Boolean =
        provider.lowercase() in setOf("ollama", "llama.cpp", "llamacpp", "strata", "polystrata")

    /** Fornuftig talemodell paa denne maskinen: helst en liten lokal, ellers sky. */
    private fun defaultVoiceModel(): org.json.JSONObject? {
        val local = models.filter { isLocalProvider(it.optString("provider")) }
        return local.firstOrNull {
            it.optString("id").contains("4b", true) || it.optString("name").contains("4b", true)
        } ?: local.firstOrNull {
            !it.optString("id").contains("20b", true) && !it.optString("name").contains("20b", true)
        } ?: models.firstOrNull { !isLocalProvider(it.optString("provider")) }
    }

    /** Venter til hun er ferdig for hun bytter - broen avviser bytte midt i en runde. */
    fun switchVoiceModelSafely(preferCloud: Boolean = false) {
        viewModelScope.launch {
            if (models.isEmpty()) {
                runCatching {
                    val cwd = activeCwd.ifBlank { sessions.firstOrNull()?.cwd.orEmpty() }
                    val data = bridge.get("/api/models", mapOf("cwd" to cwd))
                    val array = data.optJSONArray("models")
                    models = if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optJSONObject(it) }
                }
            }
            if (preferCloud) {
                models.firstOrNull { !isLocalProvider(it.optString("provider")) }
                    ?.let { voiceModel = it.optString("id").ifBlank { it.optString("name") } }
            } else if (voiceModel.isBlank() || voiceTarget() == null) {
                defaultVoiceModel()?.let { voiceModel = it.optString("id").ifBlank { it.optString("name") } }
            }
            var waited = 0
            while ((busy || stream.active) && waited < 600) {
                delay(200)
                waited += 1
            }
            switchVoiceModelNow()
        }
    }

    fun setVoiceModel(model: org.json.JSONObject) {
        voiceModel = model.optString("id").ifBlank { model.optString("name") }
        chooseModel(model.optString("provider"), model.optString("id").ifBlank { voiceModel }, model.optString("name"), model.optInt("contextWindow"))
    }

    private fun voiceTarget(): org.json.JSONObject? = models.firstOrNull {
        it.optString("id").equals(voiceModel, true) || it.optString("name").contains(voiceModel, true)
    }

    /** Gjoer talemodellen klar for OMP for vi sender noe. Uten dette ble turen staaende. */
    private suspend fun ensureVoiceModelReady() {
        if (models.isEmpty()) {
            runCatching {
                val cwd = activeCwd.ifBlank { sessions.firstOrNull()?.cwd.orEmpty() }
                val data = bridge.get("/api/models", mapOf("cwd" to cwd))
                val array = data.optJSONArray("models")
                models = if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            }
        }
        if (voiceModel.isBlank() || voiceTarget() == null) {
            defaultVoiceModel()?.let { voiceModel = it.optString("id").ifBlank { it.optString("name") } }
        }
        val target = voiceTarget() ?: return
        val name = target.optString("name")
        if (activeModelName == name) {
            assistantModelReady = true
            return
        }
        phase(AssistantPhase.Starting, tr("Gjør klar $name …", "Preparing $name …"))
        chooseModel(target.optString("provider"), target.optString("id"), name, target.optInt("contextWindow"))
        var waited = 0
        while (waited < 150) {
            delay(200)
            waited += 1
            if (waited % 5 == 0) runCatching { refresh() }
            if (activeModelName == name) break
        }
        assistantModelReady = activeModelName == name
        voiceTrace("modell: klar=$assistantModelReady aktiv=$activeModelName valgt=$voiceModel")
        if (!assistantModelReady) {
            assistantNotice = tr(
                "Fikk ikke gjort klar $name (står som «${activeModelName.ifBlank { "ingen" }}»).",
                "Could not prepare $name (currently «${activeModelName.ifBlank { "none" }}»).",
            )
        }
    }

    /** Sjekker hvilken modell som faktisk svarer. Bytter ikke av seg selv. */
    private suspend fun checkVoiceModel() {
        if (models.isEmpty()) {
            runCatching {
                val cwd = activeCwd.ifBlank { sessions.firstOrNull()?.cwd.orEmpty() }
                val data = bridge.get("/api/models", mapOf("cwd" to cwd))
                val array = data.optJSONArray("models")
                models = if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            }.onFailure { assistantNotice = "Kunne ikke hente modellisten: ${it.message}" }
        }
        if (models.isEmpty()) return
        if (voiceModel.isBlank() || voiceTarget() == null) {
            defaultVoiceModel()?.let { voiceModel = it.optString("id").ifBlank { it.optString("name") } }
        }
        val target = voiceTarget()
        assistantModelReady = target != null && activeModelName == target.optString("name")
        if (target == null) assistantNotice = "Talemodellen «$voiceModel» finnes ikke i OMPs liste."
    }

    /** Bytter samtalen til talemodellen, og sier fra hvis det ikke gikk. */
    fun switchVoiceModelNow() {
        val target = voiceTarget() ?: run {
            assistantNotice = "Finner ikke «$voiceModel» i modellisten."
            return
        }
        viewModelScope.launch {
            val name = target.optString("name")
            chooseModel(target.optString("provider"), target.optString("id"), name, target.optInt("contextWindow"))
            delay(1500)
            runCatching { refresh() }
            delay(500)
            assistantModelReady = activeModelName == name
            if (!assistantModelReady) {
                assistantNotice = "Byttet gikk ikke: står som «${activeModelName.ifBlank { "ingen" }}»."
            }
        }
    }

    /** Avslutter talemodus. Alltid med bekreftelse, fordi modellene skal tilbake i VRAM. */
    fun requestExitVoiceMode() { assistantConfirmExit = true }
    fun cancelExitVoiceMode() { assistantConfirmExit = false }
    fun confirmExitVoiceMode() {
        assistantConfirmExit = false
        stopAssistantConversation()
        viewModelScope.launch { runCatching { bridge.post("/assistant/stop") } }
    }

    /** Skriver et steg til logcat, saa feil kan finnes med adb logcat. */
    private fun voiceTrace(step: String) {
        android.util.Log.i("NimayVoice", step)
    }

    private fun phase(next: AssistantPhase, text: String = "") {
        assistantPhase = next
        assistantStep = text
        // Overlegget styres av assistantOverlay, ikke av fasen. En vanlig
        // chatmelding setter fasen til «Tenker» og skal ikke dekke appen.
    }

    /** True naar en talesamtale faktisk er i gang (ikke bare vinduet). */
    var assistantOverlay by mutableStateOf(false)
        private set

    fun clearAssistantNotice() { assistantNotice = "" }

    private fun isVoiceMode(): Boolean = System.currentTimeMillis() < voiceUntil && assistantOverlay

    /** Ett trykk: hun lytter. Hun sender selv naar du blir stille, og lytter igjen. */
    fun toggleAssistantMic() {
        // En tidligere oekt kan ha etterlatt flagget paa uten at mikrofonen
        // faktisk lyttet. Da skal trykket starte paa nytt, ikke avslutte.
        val live = assistantListening && listenJob?.isActive == true
        if (live) {
            finishUtterance(send = true)
            return
        }
        assistantListening = false
        startListening()
    }

    fun stopAssistantConversation() {
        assistantOverlay = false
        assistantListening = false
        listenJob?.cancel(); listenJob = null
        partialJob?.cancel(); partialJob = null
        bargeJob?.cancel(); bargeJob = null
        partialBusy = false
        assistantMic.cancel()
        assistantLevel = 0f
        AssistantAudio.stopPlayback()
        phase(AssistantPhase.Idle)
    }

    private fun startListening() {
        if (assistantListening) return
        viewModelScope.launch {
            // Rydd all gammel tilstand for vi starter, saa en tidligere oekt
            // ikke kan blokkere en ny.
            listenJob?.cancel()
            listenJob = null
            partialJob?.cancel()
            partialJob = null
            bargeJob?.cancel()
            bargeJob = null
            assistantMic.cancel()
            assistantListening = false
            assistantNotice = ""
            voiceTrace("start: ryddet")
            phase(AssistantPhase.Starting, tr("Tømmer VRAM og starter talemotoren …", "Freeing VRAM and starting the voice engine …"))
            // Sikkerhetsnett: blir starten staaende, skal appen aldri laase seg.
            viewModelScope.launch {
                delay(180_000)
                if (assistantPhase == AssistantPhase.Starting && !assistantOverlay) {
                    assistantNotice = tr("Tale startet ikke. Prøv igjen.", "Voice did not start. Try again.")
                    phase(AssistantPhase.Idle)
                }
            }
            // Tale skal virke uten at du først har åpnet en samtale.
            if (activeFile.isBlank()) {
                val cwd = activeCwd.ifBlank { sessions.firstOrNull()?.cwd.orEmpty() }
                if (cwd.isBlank()) {
                    assistantNotice = tr("Fant ingen prosjekter å starte samtalen i.", "No projects to start a chat in.")
                    phase(AssistantPhase.Idle)
                    return@launch
                }
                phase(AssistantPhase.Starting, tr("Lager en ny samtale …", "Creating a new chat …"))
                newSession(cwd)
                // OMP bruker 10-15 sekunder paa en ny samtale, saa vi venter
                // lenge nok - foer ga vi opp etter fem og avbrøt hele starten.
                var waited = 0
                while (activeFile.isBlank() && error.isBlank() && waited < 600) {
                    delay(100)
                    waited += 1
                }
                voiceTrace("samtale: fil=" + activeFile.isNotBlank() + " etter " + (waited / 10.0) + "s")
                if (activeFile.isBlank()) {
                    assistantNotice = tr("Fikk ikke startet en samtale.", "Could not start a chat.")
                    phase(AssistantPhase.Idle)
                    return@launch
                }
            }
            // Forst tommer vi kortet, saa sjekker vi modellen - motsatt rekkefolge
            // provde aa laste talemodellen mens OMP-modellen fortsatt la i VRAM.
            val started = runCatching { bridge.post("/assistant/start") }.getOrNull()
            val reachable = started?.optJSONObject("engine")?.optBoolean("reachable") == true
            voiceTrace("assistant/start: reachable=" + reachable)
            assistantVoice = started?.optJSONObject("engine")?.optString("voice").orEmpty()
            assistantUnloaded = runCatching {
                val list = started?.optJSONArray("released") ?: org.json.JSONArray()
                (0 until list.length()).mapNotNull { index ->
                    val item = list.optJSONObject(index) ?: return@mapNotNull null
                    val model = item.optString("model").ifBlank { item.optString("engine") }
                    model + if (item.optString("via") == "stop") " (stoppet)" else ""
                }
            }.getOrElse { emptyList() }
            checkVoiceModel()
            ensureVoiceModelReady()
            if (!reachable) {
                assistantNotice = tr("Assistenten svarer ikke.", "The assistant is not responding.")
                phase(AssistantPhase.Idle)
                return@launch
            }
            if (!assistantMic.start()) {
                assistantNotice = tr("Fant ingen mikrofon.", "No microphone found.")
                stopAssistantConversation()
                return@launch
            }
            assistantOverlay = true
            assistantListening = true
            voiceTrace("mic: lytter")
            voiceUntil = System.currentTimeMillis() + 120_000
            phase(AssistantPhase.Listening, tr("Lytter – bare snakk", "Listening – just speak"))
            listenJob = viewModelScope.launch { listenLoop() }
        }
    }

    /**
     * Starter mikrofonen paa nytt i samme talesamtale, uten aa laste motor og
     * modell paa nytt. Brukes etter hvert svar.
     */
    private fun beginListening() {
        voiceTrace("lytter igjen")
        if (assistantListening || !assistantOverlay) return
        if (!assistantMic.start()) {
            assistantNotice = tr("Mistet mikrofonen.", "Lost the microphone.")
            stopAssistantConversation()
            return
        }
        assistantListening = true
        assistantLevel = 0f
        voiceUntil = System.currentTimeMillis() + 120_000
        phase(AssistantPhase.Listening, tr("Lytter – bare snakk", "Listening – just speak"))
        listenJob = viewModelScope.launch { listenLoop() }
    }

    private suspend fun listenLoop() {
        var heard = false
        var silence = 0
        var quiet = 0
        var ticks = 0
        while (assistantListening) {
            delay(60)
            ticks += 1
            val level = assistantMic.level
            assistantLevel = level
            if (level > 0.08f) {
                heard = true
                silence = 0
                quiet = 0
            } else {
                quiet += 60
                if (heard) silence += 60
            }
            if (heard && ticks % 20 == 0) requestPartial()
            if (heard && silence >= PAUSE_MS) {
                finishUtterance(send = true)
                return
            }
            if (!heard && quiet >= 15_000) {
                stopAssistantConversation()
                return
            }
        }
        assistantLevel = 0f
    }

    private fun requestPartial() {
        if (partialBusy) return
        val wav = assistantMic.snapshotWav()
        if (wav.size < 12000) return
        partialBusy = true
        partialJob = viewModelScope.launch {
            runCatching {
                val heard = bridge.post(
                    "/assistant/transcribe",
                    JSONObject().apply { put("audio", Base64.encodeToString(wav, Base64.NO_WRAP)) },
                )
                val text = heard.optString("text").trim()
                if (text.isNotBlank() && assistantListening) updateDraft(text)
            }
            partialBusy = false
        }
    }

    private fun finishUtterance(send: Boolean) {
        if (!assistantListening) return
        assistantListening = false
        listenJob?.cancel(); listenJob = null
        partialJob?.cancel(); partialJob = null
        partialBusy = false
        val wav = assistantMic.stop()
        voiceTrace("lytt: " + wav.size + " byte")
        assistantLevel = 0f
        if (wav.size < 4000) {
            assistantNotice = tr("Hørte ikke noe – prøv igjen.", "I did not hear anything – try again.")
            if (assistantOverlay) beginListening() else phase(AssistantPhase.Idle)
            return
        }
        viewModelScope.launch {
            phase(AssistantPhase.Transcribing, tr("Tolker det du sa …", "Reading back what you said …"))
            val text = runCatching {
                val heard = bridge.post(
                    "/assistant/transcribe",
                    JSONObject().apply { put("audio", Base64.encodeToString(wav, Base64.NO_WRAP)) },
                )
                heard.optString("text").trim()
            }.getOrNull().orEmpty()
            if (text.isBlank()) {
                assistantNotice = tr("Hørte ikke noe – prøv igjen.", "I did not hear anything – try again.")
                if (assistantOverlay) beginListening() else phase(AssistantPhase.Idle)
                return@launch
            }
            voiceTrace("tekst: " + text.length + " tegn")
            updateDraft(text)
            if (send) send(text) else phase(AssistantPhase.Idle)
        }
    }

    /** Leser en tekst hoyt i hennes stemme. */
    private var lastSpokenText = ""
    private var lastSpokenAt = 0L

    /** Tale skal vaere kort: lange svar tar 40 sekunder aa generere. */
    private fun spokenPart(text: String, maks: Int = 100): String {
        if (text.length <= maks) return text
        val kut = text.take(maks)
        val slutt = listOf(kut.lastIndexOf(". "), kut.lastIndexOf("! "), kut.lastIndexOf("? "))
            .maxOrNull() ?: -1
        return if (slutt > 120) kut.take(slutt + 1) else kut
    }


    /**
     * Henter svaret fra oekten hvis stroemmen har falt ut. Uten dette ble appen
     * staaende i «Tenker» naar et hendelsesvarsel forsvant paa veien.
     */
    private fun watchTurnInFile(file: String, antallFoer: Int) {
        viewModelScope.launch {
            var ventet = 0
            while (ventet < 120_000) {
                delay(3000)
                ventet += 3000
                if (file != activeFile) return@launch
                val cwd = activeCwd.ifBlank { sessions.firstOrNull()?.cwd.orEmpty() }
                val st = runCatching {
                    bridge.get("/api/state", mapOf("cwd" to cwd, "file" to file)).optJSONObject("state")
                }.getOrNull()
                val streaming = st?.optBoolean("isStreaming") ?: continue
                val working = st?.optBoolean("working") ?: false
                if (streaming || working) continue
                val antall = st?.optInt("messageCount", 0) ?: 0
                if (antall <= antallFoer) {
                    if (ventet >= 25_000 && ventet % 25_000 < 3_000) {
                        // Runden kom aldri i gang - si fra i stedet for aa spinne.
                        assistantNotice = tr(
                            "OMP svarte ikke paa denne. Proev igjen.",
                            "OMP did not answer this one. Try again.",
                        )
                        busy = false
                        stream = StreamState()
                        phase(AssistantPhase.Idle)
                        return@launch
                    }
                    continue
                }
                reloadMessages(file)
                busy = false
                stream = StreamState()
                voiceTrace("innhentet svar fra filen (" + antall + " meldinger)")
                if (assistantOverlay) {
                    val svar = messages.lastOrNull { it.role == "assistant" }?.text?.trim().orEmpty()
                    if (svar.isNotBlank()) speakAssistant(svar) else beginListening()
                }
                return@launch
            }
        }
    }

    fun speakAssistant(text: String) {
        val clean = text.trim()
        if (clean.isBlank()) return
        val now = System.currentTimeMillis()
        if (clean == lastSpokenText && now - lastSpokenAt < 15_000) return
        lastSpokenText = clean
        lastSpokenAt = now
        val lastUser = messages.lastOrNull { it.role == "user" }?.text?.trim()
        if (lastUser != null && clean == lastUser) return
        voiceTrace("les opp: " + clean.length + " tegn")
        viewModelScope.launch {
            // Stroemmende opplesing: hun begynner paa forste setning mens resten
            // lages. Hele svaret tok 40-87 sekunder foer forste lyd hoertes.
            phase(AssistantPhase.Thinking, tr("Lager lyd …", "Making audio …"))
            val biter = speechChunks(spokenPart(clean), 160)
            val kanal = kotlinx.coroutines.channels.Channel<ByteArray>(2)
            val produsent = launch {
                try {
                    var forste = true
                    for (bit in biter) {
                        val svar = runCatching {
                            bridge.post("/assistant/say", JSONObject().apply { put("text", bit) })
                        }
                        if (svar.isFailure) {
                            voiceTrace("opplesing feilet: " + svar.exceptionOrNull()?.message)
                            break
                        }
                        val spoken = svar.getOrNull() ?: break
                        val b64 = spoken.optString("audio")
                        if (b64.isBlank()) break
                        if (forste) {
                            phase(
                                AssistantPhase.Speaking,
                                tr("Leser opp – snakk hvis du vil avbryte", "Speaking – talk to interrupt"),
                            )
                            forste = false
                        }
                        kanal.send(Base64.decode(b64, Base64.DEFAULT))
                    }
                } finally {
                    kanal.close()
                }
            }
            // Halv-dupleks: mikrofonen hoerer hennes egen stemme gjennom
            // hoyttaleren og avbryter forste ord. Hun snakker ferdig; du
            // stopper henne ved aa trykke paa mikrofonen.
            // watchForBargeIn()
            try {
                for (wav in kanal) playAndWait(wav)
            } catch (_: Exception) {
                // avbrutt av brukeren
            } finally {
                produsent.cancel()
                if (assistantOverlay) beginListening() else phase(AssistantPhase.Idle)
            }
        }
    }

    /** Spiller av og venter til lyden er ferdig. */
    private suspend fun playAndWait(wav: ByteArray) =
        kotlinx.coroutines.suspendCancellableCoroutine<Unit> { cont ->
            AssistantAudio.play(wav) {
                if (cont.isActive) cont.resumeWith(Result.success(kotlin.Unit))
            }
        }

    /** Deler svaret i setningsbiter som kan leses fortlopende. */
    private fun speechChunks(text: String, maks: Int): List<String> {
        val renset = text.replace(Regex("\\s+"), " ").trim()
        if (renset.isEmpty()) return emptyList()
        val biter = ArrayList<String>()
        var naa = StringBuilder()
        for (del in renset.split(Regex("(?<=[.!?])\\s+"))) {
            if (naa.isNotEmpty() && naa.length + del.length + 1 > maks) {
                biter.add(naa.toString())
                naa = StringBuilder()
            }
            if (naa.isNotEmpty()) naa.append(' ')
            naa.append(del)
        }
        if (naa.isNotEmpty()) biter.add(naa.toString())
        return biter
    }

    /** Kutter henne naar du tar ordet, og fortsetter opptaket. */
    private fun watchForBargeIn() {
        if (!isVoiceMode()) return
        bargeJob?.cancel()
        bargeJob = viewModelScope.launch {
            if (!assistantMic.start()) return@launch
            var hits = 0
            try {
                while (AssistantAudio.isPlaying) {
                    delay(60)
                    if (assistantMic.level > 0.15f) {
                        hits++
                        if (hits >= 2) {
                            AssistantAudio.stopPlayback()
                            assistantListening = true
                            voiceUntil = System.currentTimeMillis() + 120_000
                            phase(AssistantPhase.Listening, tr("Lytter – bare snakk", "Listening – just speak"))
                            listenJob = viewModelScope.launch { listenLoop() }
                            return@launch
                        }
                    } else {
                        hits = 0
                    }
                }
            } finally {
                if (!assistantListening) assistantMic.cancel()
            }
        }
    }

    private fun speakLastAnswer() {
        if (!assistantOverlay) return
        val text = messages.lastOrNull { it.role == "assistant" }?.text?.trim().orEmpty()
        if (text.isNotBlank()) speakAssistant(text) else beginListening()
    }

    fun stopAssistantSpeech() {
        bargeJob?.cancel()
        AssistantAudio.stopPlayback()
    }
}

/** Arbeidsmodusene bridgen godtar i chatProfile.mode. */
private val CHAT_MODES = setOf("chat", "plan", "build")

/** Hva assistenten holder paa med, vist over skrivefeltet. */
/** Terskler for naar hun sier fra om konteksten. */
private const val CONTEXT_WARN_LOW = 75
private const val CONTEXT_WARN_HIGH = 90

/**
 * Hvor lenge hun venter paa mer tale for hun avslutter setningen. 700 ms var
 * for kort: et vanlig aandepause mellom to setningsledd er 0,8-1,2 s, og hun
 * begynte aa tolke midt i setningen. OpenAI sin sanntids-VAD bruker 500 ms som
 * minimum og anbefaler mer naar brukeren tenker seg om.
 */
private const val PAUSE_MS = 1_500

enum class AssistantPhase { Idle, Starting, Listening, Transcribing, Thinking, Speaking }
