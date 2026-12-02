package net.nimay.chatompomp.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.sse.EventSource
import org.json.JSONArray
import org.json.JSONObject

/**
 * The desktop twin of android-native's AppViewModel: same state names, same
 * bridge calls, same SSE handling, minus the phone-only features (files, git,
 * terminal, adb, wake-on-LAN, QR scanning).
 *
 * Everything the UI reads is Compose state, so a frame arriving from the bridge
 * repaints the chat without any adapter layer.
 */
/** Hva assistenten holder paa med, vist rett over skrivefeltet. */
/**
 * Hvor lenge hun venter paa mer tale for hun avslutter setningen. 700 ms var
 * for kort: et vanlig aandepause mellom to setningsledd er 0,8-1,2 s, og hun
 * begynte aa tolke midt i setningen. OpenAI sin sanntids-VAD bruker 500 ms som
 * minimum og anbefaler mer naar brukeren tenker seg om.
 */
private const val PAUSE_MS = 1_500

enum class AssistantPhase { Idle, Starting, Ready, Listening, Transcribing, Thinking, Speaking }

class ChatViewModel {

    val prefs = Prefs()
    val bridge = BridgeClient(prefs)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun tr(nb: String, en: String): String = if (lang == AppLang.EN) en else nb

    // ---------------------------------------------------------------- connection

    var pairing by mutableStateOf(bridge.pairing)
        private set
    var connected by mutableStateOf(false)
        private set
    var connecting by mutableStateOf(false)
        private set
    var detected by mutableStateOf<BridgeLocation?>(null)
        private set
    var bridgeVersion by mutableStateOf("")
        private set

    // ---------------------------------------------------------------- transcript

    var sessions by mutableStateOf<List<SessionInfo>>(emptyList())
        private set
    var projects by mutableStateOf<List<ProjectInfo>>(emptyList())
        private set
    var models by mutableStateOf<List<ModelInfo>>(emptyList())
        private set
    var activeFile by mutableStateOf("")
        private set
    var activeCwd by mutableStateOf("")
        private set
    var activeTitle by mutableStateOf("")
        private set
    var activeModelName by mutableStateOf("")
    /** "provider/id" the session itself last used; restored when the model list arrives. */
    private var pendingSessionModel by mutableStateOf("")
        private set
    var messages by mutableStateOf<List<Entry>>(emptyList())
        private set
    var stream by mutableStateOf(StreamState())
        private set
    var busy by mutableStateOf(false)
    var reasoningLevel by mutableStateOf("normal")
    var loopGuardText by mutableStateOf("")
    var loopGuardCanRetry by mutableStateOf(false)
    var contextNoticeLevel by mutableStateOf("")
    var contextNoticeText by mutableStateOf("")
        private set
    var error by mutableStateOf("")
        private set
    var noticeText by mutableStateOf("")
    /** Shown as a status dialog when the user sends while a turn is running. */
    var turnBusyNotice by mutableStateOf("")
        private set
    var approval by mutableStateOf<JSONObject?>(null)
        private set
    var draft by mutableStateOf("")
        private set
    var contextTokens by mutableStateOf(0)
    private var reasoningLoaded = false
    var modelSwitchText by mutableStateOf("")
    var modelSwitchPercent by mutableStateOf(-1)
    var modelSwitchUntil by mutableStateOf(Long.MAX_VALUE)
        private set
    fun expireModelSwitch() {
        modelSwitchText = ""
        modelSwitchPercent = -1
        modelSwitchUntil = Long.MAX_VALUE
    }
    var contextWindow by mutableStateOf(0)
        private set
    var themeId by mutableStateOf("nimay")
        private set
    var lang by mutableStateOf(AppLang.NB)
        private set
    /** Settings → Layout. Remembered in settings.json. */
    var sidebarLayout by mutableStateOf(SidebarLayout.KLASSISK)
        private set
    var pinned by mutableStateOf<Set<String>>(emptySet())
        private set
    var seenCounts by mutableStateOf<Map<String, Int>>(emptyMap())
        private set
    var thinkingLevels by mutableStateOf<List<String>>(emptyList())
        private set
    var thinkingLevel by mutableStateOf("")
    var compacting by mutableStateOf(false)
        private set

    /**
     * Chat / Plan / Bygg — the same bridge chatProfile the Android app uses.
     * The bridge stores it per project (chat-profiles.json) and applies it on the
     * next prompt, so the chips are sent along with every /api/prompt call.
     */
    var chatMode by mutableStateOf("build")
        private set
    var chatLight by mutableStateOf(false)
        private set

    // ------------------------------------------------------------------- files

    var fsPath by mutableStateOf("")
        private set
    var fsEntries by mutableStateOf<List<FsEntry>>(emptyList())
        private set
    var fsRoots by mutableStateOf<List<FsEntry>>(emptyList())
        private set
    var fsPlaces by mutableStateOf<List<FsEntry>>(emptyList())
        private set
    var fsFile by mutableStateOf<FileContent?>(null)
        private set
    var editingContent by mutableStateOf<String?>(null)
        private set
    var fsError by mutableStateOf("")
        private set
    var fsBusy by mutableStateOf(false)
        private set
    var fsNotice by mutableStateOf("")
        private set
    var fsJobRunning by mutableStateOf(false)
        private set
    var fsJobText by mutableStateOf("")
        private set
    var fsJobPercent by mutableStateOf(-1)
        private set
    private var activeFsJobId = ""

    // --------------------------------------------------------------------- git

    var gitPath by mutableStateOf("")
        private set
    var gitStatus by mutableStateOf<JSONObject?>(null)
        private set
    var gitLog by mutableStateOf<List<JSONObject>>(emptyList())
        private set
    var gitDiffText by mutableStateOf<String?>(null)
        private set
    var gitDiffTitle by mutableStateOf("")
        private set
    var gitError by mutableStateOf("")
        private set
    var gitBusy by mutableStateOf(false)
        private set

    // ---------------------------------------------------------------- terminal

    var terminalOutput by mutableStateOf("")
        private set
    var terminalRunning by mutableStateOf(false)
        private set
    var terminalCwd by mutableStateOf("")
        private set
    var terminalId by mutableStateOf("")
        private set
    var terminalError by mutableStateOf("")
        private set

    // --------------------------------------------------------------------- adb

    var adbStatus by mutableStateOf<JSONObject?>(null)
        private set
    var adbError by mutableStateOf("")
        private set
    var adbBusy by mutableStateOf(false)
        private set

    val theme: ThemeSpec get() = themeById(themeId)

    // ---------------------------------------------------------------- internals

    private var eventSource: EventSource? = null
    private var eventsToken = 0
    private var retryJob: Job? = null
    private var terminalSocket: okhttp3.WebSocket? = null
    private var streamingId = ""
    private var streamingText = StringBuilder()
    private var streamingThinking = StringBuilder()
    private var freshSessionFile = ""
    private var activeProvider = ""
    private var activeModelId = ""

    init {
        themeId = prefs.themeId()
        lang = prefs.lang()
        sidebarLayout = SidebarLayout.from(prefs.sidebarLayout())
        pinned = prefs.pinned()
        chatMode = prefs.string("chatMode", "build").takeIf { it in CHAT_MODES } ?: "build"
        chatLight = prefs.bool("chatLight", false)
        detected = BridgeConfig.detect()
        scope.launch { autoConnect() }
    }

    // ---------------------------------------------------------------- pairing

    /** Try the saved pairing first, then whatever config.json we can find. */
    private suspend fun autoConnect() {
        val saved = bridge.pairing
        if (saved != null && tryPairing(saved)) return
        val found = detected ?: return
        tryPairing(Pairing(found.origin, found.token))
    }

    /** Connect from the bridge's own config.json on this PC. */
    fun connectDetected() {
        val found = detected ?: run {
            error = "Fant ingen bridge-config.json på denne PC-en."
            return
        }
        scope.launch { connecting = true; tryPairing(Pairing(found.origin, found.token)); connecting = false }
    }

    /** Connect from a pasted pairing link (omp2://, chatomp://pair/…, origin|token). */
    fun connectWithLink(link: String) {
        scope.launch {
            connecting = true
            error = ""
            val candidate = runCatching { BridgeConfig.resolveLink(link) }
                .onFailure { error = it.message ?: "Kunne ikke lese paringslenken." }
                .getOrNull()
            if (candidate != null) tryPairing(candidate)
            connecting = false
        }
    }

    /** Free a GPU lease that a hung or foreign local run left behind. */
    fun releaseGpu() {
        scope.launch {
            runCatching {
                bridge.post("/api/local/gpu/release")
                clearError()
                modelSwitchText = "GPU frigjort"
                modelSwitchPercent = 100
                modelSwitchUntil = System.currentTimeMillis() + 2500
            }.onFailure { error = it.message ?: "Kunne ikke frigjøre GPU-en." }
        }
    }

    fun clearModelSwitchText() {
        if (modelSwitchPercent !in 0..99) modelSwitchText = ""
    }

    fun clearError() { error = "" }

    fun dismissTurnBusyNotice() { turnBusyNotice = "" }

    /** A 409 TURN_ACTIVE means the previous answer is still running, not that the send failed. */
    private fun isTurnBusyMessage(message: String): Boolean {
        val text = message.lowercase()
        return text.contains("fortsatt (") || text.contains("vent til") || text.contains("venter p\u00e5 svar")
    }

    fun retry() {
        scope.launch { connecting = true; autoConnect(); connecting = false }
    }

    private suspend fun tryPairing(candidate: Pairing): Boolean {
        connecting = true
        return try {
            val health = bridge.health(candidate.origin, candidate.token)
            bridge.save(candidate)
            pairing = candidate
            bridgeVersion = health.optString("version")
            applyOmpHealth(health)
            connected = true
            error = ""
            // Sessions must be loaded before we can auto-open the newest chat.
            fetchSessions()
            loadProjects()
            autoOpenLatest()
            true
        } catch (failure: Throwable) {
            connected = false
            error = failure.message?.takeIf { it.isNotBlank() }
                ?: "Fikk ikke kontakt med bridgen på ${candidate.origin}. Sjekk at OMP Bridge kjører."
            false
        } finally {
            connecting = false
        }
    }

    // ------------------------------------------------------------ OMP install

    /** True when the PC has no OMP installation. Drives the guided install. */
    var ompMissing by mutableStateOf(false)
        private set
    var ompInstall by mutableStateOf<JSONObject?>(null)
        private set
    var ompInstallBusy by mutableStateOf(false)
        private set
    var ompInstallError by mutableStateOf("")
        private set

    private fun applyOmpHealth(health: JSONObject) {
        val omp = health.optJSONObject("omp") ?: return
        if (!omp.has("available")) return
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

    fun installOmp() {
        if (ompInstallBusy) return
        ompInstallBusy = true
        ompInstallError = ""
        scope.launch {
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
            "failed" -> job.optString("error").ifBlank { tr("Installasjonen feilet.", "The installation failed.") }
            else -> tr("Installerer OMP …", "Installing OMP …")
        }
        return if (stage == "downloading" && percent >= 0) "$base $percent %" else base
    }

    fun ompInstallPercent(): Int {
        val job = ompInstall ?: return -1
        if (job.optString("state") != "running") return -1
        return if (job.has("percent") && !job.isNull("percent")) job.optInt("percent", -1) else -1
    }

    fun forget() {
        eventSource?.cancel()
        eventSource = null
        eventsToken++
        bridge.forget()
        pairing = null
        connected = false
        sessions = emptyList()
        messages = emptyList()
        activeFile = ""
        activeCwd = ""
        activeTitle = ""
        stream = StreamState()
        busy = false
        contextTokens = 0
        contextWindow = 0
        error = ""
        detected = BridgeConfig.detect()
    }

    // ---------------------------------------------------------------- data

    fun refresh() {
        if (!connected) return
        scope.launch { fetchSessions() }
    }

    private suspend fun fetchSessions() {
        runCatching {
            val data = bridge.get("/api/sessions", mapOf("archived" to "1"))
            sessions = SessionInfo.list(data.optJSONArray("sessions"))
            seenCounts = sessions.mapNotNull { session ->
                val seen = prefs.seenCount(session.file)
                if (seen >= 0) session.file to seen else null
            }.toMap()
            val nextPinned = pinned.filter { file -> sessions.any { it.file == file } }.toSet()
            if (nextPinned != pinned) {
                pinned = nextPinned
                prefs.setPinned(nextPinned)
            }
        }.onFailure { error = it.message ?: "Kunne ikke hente samtaler." }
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
                val provider = model.optString("provider")
                val id = model.optString("id")
                if (provider.isNotBlank() && id.isNotBlank()) pendingSessionModel = "$provider/$id"
            }
        }
    }

    fun loadProjects() {
        if (!connected) return
        scope.launch {
            runCatching {
                val data = bridge.get("/api/projects")
                projects = ProjectInfo.list(data.optJSONArray("projects"))
            }.onFailure { error = it.message ?: "Kunne ikke hente prosjekter." }
        }
    }

    /**
     * A chat keeps its model, but the PC holds only one at a time. This reconciles
     * the two: only when the chat's saved model differs from the running one, and
     * never while a turn is running.
     */
    private fun restoreSessionModel() {
        val wanted = pendingSessionModel
        if (wanted.isBlank() || busy) return
        val provider = wanted.substringBefore("/")
        val id = wanted.substringAfter("/", wanted)
        if (provider.isBlank() || id.isBlank()) return
        if (provider == activeProvider && id == activeModelId) { pendingSessionModel = ""; return }
        val known = models.firstOrNull { it.id == id && it.provider == provider }
        pendingSessionModel = ""
        if (known == null) {
            noticeText = tr(
                "Samtalen brukte $id, men den finnes ikke lenger på PC-en.",
                "This chat used $id, but that model is no longer on the PC.",
            )
            return
        }
        chooseModel(known)
    }

    fun loadModels() {
        if (!connected || activeCwd.isBlank()) return
        scope.launch {
            runCatching {
                val data = bridge.get("/api/models", mapOf("cwd" to activeCwd))
                models = ModelInfo.list(data.optJSONArray("models"))
                if (activeProvider.isNotBlank() && activeModelId.isNotBlank()) syncThinking(activeProvider, activeModelId)
                restoreSessionModel()
            }.onFailure { error = it.message ?: "Kunne ikke hente modeller." }
        }
    }

    /**
     * Settings that live on the PC: the local model-server addresses, the bridge
     * port and the model new chats start with.
     */
    var serverSettings by mutableStateOf<JSONObject?>(null)
        private set
    var serverSettingsError by mutableStateOf("")
        private set
    var serverSettingsSaved by mutableStateOf("")
        private set

    fun loadServerSettings() {
        if (!connected) return
        scope.launch {
            runCatching { bridge.get("/api/settings") }
                .onSuccess {
                    serverSettings = it.optJSONObject("values")
                    serverSettingsError = ""
                }
                .onFailure { serverSettingsError = it.message ?: "" }
        }
    }

    fun saveServerSettings(ollamaUrl: String, strataUrl: String, port: String, defaultModel: Pair<String, String>?) {
        if (!connected) return
        scope.launch {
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

    private fun autoOpenLatest() {
        if (activeFile.isNotBlank()) return
        // Never open an archived chat on a cold start; it would look like a fresh
        // conversation that the user cannot find in the list later.
        val latest = sessions.firstOrNull { !it.archived } ?: sessions.firstOrNull() ?: return
        openSession(latest)
    }

    fun openSession(info: SessionInfo) {
        activeFile = info.file
        activeCwd = info.cwd
        activeTitle = info.title
        activeModelName = info.model
        draft = prefs.draft(info.file)
        markSeen(info.file, info.messageCount)
        busy = false
        streamingId = ""
        streamingText = StringBuilder()
        streamingThinking = StringBuilder()
        messages = emptyList()
        stream = StreamState()
        error = ""
        noticeText = ""
        approval = null
        scope.launch {
            runCatching {
                val data = bridge.get("/api/session/messages", mapOf("file" to info.file))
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
                    syncThinking(model.optString("provider"), model.optString("id"))
                }
                data.optJSONObject("chatProfile")?.let { profile -> applyChatProfile(profile) }
            }.onFailure { error = it.message ?: "Kunne ikke hente samtalen." }
            runCatching {
                val snapshot = bridge.get("/api/state", mapOf("cwd" to info.cwd))
                snapshot.optJSONObject("state")?.let { state -> applyState(state) }
                snapshot.optJSONObject("chatProfile")?.let { profile -> applyChatProfile(profile) }
                applyPending(snapshot.optJSONObject("request"))
            }
        }
        loadModels()
        startEvents()
    }

    fun newSession(cwd: String) {
        if (cwd.isBlank()) return
        scope.launch {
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
                busy = false
                streamingId = ""
                streamingText = StringBuilder()
                streamingThinking = StringBuilder()
                contextTokens = 0
                contextWindow = 0
                refresh()
                loadModels()
                startEvents()
            }.onFailure { error = it.message ?: "Kunne ikke lage ny samtale." }
        }
    }

    // ---------------------------------------------------------------- events

    private fun startEvents() {
        stopEvents()
        if (!connected || activeFile.isBlank()) return
        val file = activeFile
        val cwd = activeCwd
        val token = ++eventsToken
        eventSource = bridge.openEvents(
            cwd = cwd,
            file = file,
            onFrame = { frame -> scope.launch { applyFrame(frame) } },
            onClosed = { scope.launch { scheduleRetry(token, file) } },
        )
    }

    private fun stopEvents() {
        eventsToken++
        retryJob?.cancel()
        retryJob = null
        eventSource?.cancel()
        eventSource = null
    }

    /** The bridge restarts now and then; keep the chat live instead of freezing. */
    private fun scheduleRetry(token: Int, file: String) {
        if (token != eventsToken) return
        eventSource = null
        stream = stream.copy(active = false)
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(1_500)
            if (token != eventsToken || !connected || activeFile != file) return@launch
            startEvents()
        }
    }

    private fun applyPending(request: JSONObject?) {
        if (request == null || request.length() == 0) return
        val id = request.optString("id").ifBlank { request.optString("requestId") }
        val method = request.optString("method")
        if (id.isNotBlank() && method.isNotBlank()) approval = request
    }

    private fun applyState(state: JSONObject) {
        stream = StreamState(
            active = state.optBoolean("isStreaming"),
            phase = stream.phase,
            tokensPerSecond = state.optDouble("tokensPerSecond", 0.0),
        )
        busy = state.optBoolean("isStreaming")
        state.optString("thinkingLevel").takeIf { it.isNotBlank() }?.let { stateThinking(it) }
        state.optJSONObject("contextUsage")?.let { usage ->
            contextTokens = usage.optInt("tokens", 0)
            val window = usage.optInt("contextWindow", 0)
            if (window > 0) contextWindow = window
            maybeWarnContext()
            updateContextNotice()
        }
        state.optJSONObject("model")?.let { model ->
            val provider = model.optString("provider")
            val id = model.optString("id")
            model.optString("name").takeIf { it.isNotBlank() }?.let { activeModelName = it }
            if (provider.isNotBlank() && id.isNotBlank()) syncThinking(provider, id)
        }
    }

    private var stateThinkingLevel = ""

    private fun stateThinking(level: String) {
        stateThinkingLevel = level
        if (thinkingLevel.isBlank()) thinkingLevel = level
        if (thinkingLevels.isEmpty()) thinkingLevels = listOf(level)
    }

    private fun applyFrame(frame: JSONObject) {
        val type = frame.optString("type")
        val frameFile = frame.optString("sessionFile")
        if (type != "hello" && type != "state" && frameFile.isNotBlank() &&
            activeFile.isNotBlank() && !frameFile.equals(activeFile, ignoreCase = true)
        ) {
            return
        }
        when (type) {
            "hello", "state" -> {
                frame.optString("version").takeIf { it.isNotBlank() }?.let {
                    bridgeVersion = it
                    if (!reasoningLoaded) { reasoningLoaded = true; loadReasoning() }
                }
                frame.optJSONObject("state")?.let { applyState(it) }
                frame.optJSONObject("turn")?.let { turn ->
                    if (turn.optBoolean("active")) {
                        // Reconnected mid-turn: show the real phase, not a spinner.
                        busy = true
                        stream = stream.copy(active = true, phase = turnPhaseText(turn))
                    }
                }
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
                val settledReason = frame.optString("reason")
                val settledWhy = when (settledReason) {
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
                if (settledWhy.isNotBlank() && frame.optBoolean("ok") == false) noticeText = settledWhy
                // Every turn ends here, including stop, loop guard and hangs —
                // paths that never produce agent_end/session_settled.
                busy = false
                stream = stream.copy(active = false, phase = "")
            }
            "omp_install" -> {
                ompInstall = frame
                when (frame.optString("state")) {
                    "running" -> {
                        ompInstallBusy = true
                        ompMissing = true
                        ompInstallError = ""
                    }
                    "done" -> {
                        ompInstallBusy = false
                        ompMissing = false
                        ompInstallError = ""
                        noticeText = tr("OMP er installert og klar til bruk.", "OMP is installed and ready.")
                        val current = pairing
                        if (current != null) {
                            scope.launch {
                                runCatching { bridge.health(current.origin, current.token) }
                                    .onSuccess { applyOmpHealth(it) }
                            }
                        }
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
                val role = frame.optString("role")
                    .ifBlank { frame.optJSONObject("message")?.optString("role") ?: "" }
                if (role == "assistant") {
                    streamingId = frame.optString("messageId").ifBlank { "stream-" + System.currentTimeMillis() }
                    streamingText = StringBuilder()
                    streamingThinking = StringBuilder()
                    busy = true
                    stream = stream.copy(active = true, phase = "OMP skriver")
                    upsert(Entry(id = streamingId, role = "assistant", text = "", streaming = true, timestamp = System.currentTimeMillis()))
                }
            }
            "model_preparing" -> {
                val phase = frame.optString("phase")
                val label = frame.optString("name").ifBlank { activeModelName }
                val detail = frame.optString("detail")
                val percent = if (frame.has("percent") && !frame.isNull("percent")) frame.optInt("percent", -1) else -1
                modelSwitchPercent = percent
                val terminal = phase == "ready" || phase == "cloud" || phase == "failed"
                modelSwitchUntil = if (terminal) System.currentTimeMillis() + 2500 else Long.MAX_VALUE
                modelSwitchText = when {
                    phase == "ready" -> "Modell klar"
                    phase == "cloud" -> "Skyen er klar"
                    phase == "failed" -> "Kunne ikke klargjøre modellen"
                    detail.isNotBlank() && percent in 0..99 -> "$detail $percent %"
                    detail.isNotBlank() -> detail
                    else -> "Klargjør $label …"
                }
            }
            "loop_guard" -> {
                busy = false
                loopGuardText = frame.optString("message").ifBlank { tr("Modellen begynte å gjenta seg – svaret ble stoppet.", "The model started repeating itself – the answer was stopped.") }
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
                error = "Forrige svar stoppet – klar for nytt forsøk."
            }
            "message_delta" -> {
                val delta = frame.optString("delta")
                val kind = frame.optString("kind")
                if (streamingId.isNotBlank()) {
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
                    if (streamingId.isNotBlank()) finalizeStreaming()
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
                    streaming = type == "tool_start",
                )
                messages = if (existing >= 0) messages.toMutableList().also { it[existing] = entry } else messages + entry
                if (type != "tool_end") {
                    stream = stream.copy(active = true, phase = phaseFor(name))
                    busy = true
                }
            }
            "agent_end", "session_settled" -> {
                if (activeFile.isNotBlank()) markSeen(activeFile, messages.size)
                busy = false
                stream = stream.copy(active = false, phase = "")
                if (streamingId.isNotBlank()) finalizeStreaming()
                speakLastAnswer()
            }
            "ui_request", "extension_ui_request" -> approval = frame
            "ui_cancel" -> if (approval?.optString("id") == frame.optString("targetId")) approval = null
            "schedule_status" -> noticeText = frame.optString("status").ifBlank { frame.optString("error") }
            "notice" -> noticeText = frame.optString("message").ifBlank {
                frame.optJSONObject("notice")?.optString("message").orEmpty()
            }
            "rpc_error" -> noticeText = frame.optString("error")
        }
    }

    private fun upsert(entry: Entry) {
        val index = messages.indexOfFirst { it.role == entry.role && it.id == entry.id }
        messages = if (index >= 0) messages.toMutableList().also { it[index] = entry } else messages + entry
    }

    private fun add(entry: Entry) {
        messages = messages + entry
    }

    private fun updateStreaming() = updateStreamingEntry(streamingText.toString(), streamingThinking.toString())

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

    private fun phaseFor(tool: String): String = when (tool) {
        "bash" -> tr("Kjører Bash", "Running Bash")
        "read" -> tr("Leser filer", "Reading files")
        "edit", "write", "patch" -> tr("Endrer kode", "Editing code")
        "web_search" -> tr("Søker på nettet", "Searching the web")
        else -> tr("OMP arbeider", "OMP is working")
    }

    /**
     * What the model is actually doing, in the user's language. The bridge sends
     * a phase code plus structured progress; a slow prefill on a weak machine
     * then reads as work instead of a frozen window.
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

    // ---------------------------------------------------------------- actions

    fun send(text: String) {
        if (contextWindow > 0 && contextTokens > contextWindow) {
            error = "Konteksten er full ($contextTokens av $contextWindow tok). Start en ny samtale for å fortsette."
            return
        }
        val value = text.trim()
        if (value.isBlank() || activeFile.isBlank()) return
        val optimistic = Entry(
            id = "local-" + System.currentTimeMillis(),
            role = "user",
            text = value,
            timestamp = System.currentTimeMillis(),
        )
        messages = messages + optimistic
        busy = true
        draft = ""
        prefs.saveDraft(activeFile, "")
        if (isVoiceMode()) phase(AssistantPhase.Thinking, "Tenker …")
        // I talemodus sier hun et kort fyllord hvis svaret lar vente paa seg.
        fillerJob?.cancel()
        if (isVoiceMode()) {
            fillerJob = scope.launch {
                delay(900)
                if (!busy) return@launch
                runCatching {
                    val clip = bridge.post("/assistant/filler")
                    val audio = clip.optString("audio")
                    if (audio.isNotBlank()) AssistantAudio.play(java.util.Base64.getDecoder().decode(audio))
                }
            }
        }
        if (activeFile == freshSessionFile) {
            val computed = deriveTitle(value)
            if (computed.isNotBlank()) {
                activeTitle = computed
                scope.launch {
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
        stream = StreamState(active = true, phase = "Klargjør OMP")
        scope.launch {
            delay(45_000)
            if (busy && stream.active && streamingId.isBlank() && stream.phase == "Klargjør OMP") {
                error = "OMP svarte ikke. Prøv igjen, eller sjekk at bridgen kjører."
                busy = false
                stream = StreamState()
            }
        }
        scope.launch {
            val antallFoer = messages.size
            val fil = activeFile
            // Hvis stroemmen faller ut, henter denne svaret fra oekten i stedet.
            watchTurnInFile(fil, antallFoer)
            runCatching {
                bridge.post("/api/prompt", JSONObject().apply {
                    put("cwd", activeCwd)
                    put("file", activeFile)
                    put("text", value)
                    put("chatProfile", chatProfileJson())
                    if (thinkingLevel.isNotBlank() && activeProvider.isNotBlank() && activeModelId.isNotBlank()) {
                        put("thinking", JSONObject().apply {
                            put("provider", activeProvider)
                            put("id", activeModelId)
                            put("level", thinkingLevel)
                        })
                    }
                })
            }.onFailure {
                val failureText = it.message.orEmpty()
                if (isTurnBusyMessage(failureText)) {
                    // The previous answer is still running (often a long prefill):
                    // keep the status line and tell the user instead of failing.
                    busy = true
                    if (stream.phase.isBlank()) {
                        stream = stream.copy(active = true, phase = tr("Leser konteksten …", "Reading the context …"))
                    }
                    turnBusyNotice = failureText
                    error = ""
                    return@onFailure
                }
                error = it.message ?: "Kunne ikke sende."
                busy = false
                stream = StreamState()
            }
        }
    }

    fun stop() {
        if (activeFile.isBlank()) return
        scope.launch {
            runCatching {
                bridge.post("/api/abort", JSONObject().apply { put("cwd", activeCwd); put("file", activeFile) })
            }
            busy = false
            stream = StreamState(active = false)
        }
        scope.launch {
            // Vakt: hvis stroemmen tier (f.eks. naar OMP-runtimen restartes av
            // utlastingen), henter vi svaret fra oekten i stedet for aa bli
            // staaende i «Tenker».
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
                error = "OMP svarte ikke i tide."
                reloadMessages(file)
            }
        }
    }

    fun respondApproval(
        confirmed: Boolean? = null,
        value: String? = null,
        allowAlways: Boolean = false,
        cancelled: Boolean = false,
        answers: JSONArray? = null,
    ) {
        val pending = approval ?: return
        approval = null
        scope.launch {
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

    fun chooseModel(model: ModelInfo) {
        if (activeCwd.isBlank()) return
        scope.launch {
            modelSwitchText = "Bytter til ${model.name} …"
            runCatching {
                val switched = bridge.post("/api/model", JSONObject().apply {
                    put("cwd", activeCwd)
                    put("provider", model.provider)
                    put("modelId", model.id)
                    if (activeFile.isNotBlank()) put("file", activeFile)
                })
                // A server can run a different id than the one chosen; follow the
                // answer so the status bar and the next send agree with reality.
                val active = switched.optJSONObject("model")
                activeProvider = active?.optString("provider").orEmpty().ifBlank { model.provider }
                activeModelId = active?.optString("id").orEmpty().ifBlank { model.id }
                activeModelName = active?.optString("name").orEmpty().ifBlank { model.name }
                switched.optString("notice").takeIf { it.isNotBlank() }?.let { turnBusyNotice = it }
                val fallback = if (model.provider.lowercase() in listOf("llama.cpp", "ollama", "strata", "llamacpp")) {
            listOf("minimal", "low", "medium", "high")
        } else emptyList()
        thinkingLevels = model.efforts.ifEmpty { fallback }
                thinkingLevel = when {
                    model.efforts.isEmpty() -> ""
                    thinkingLevel in model.efforts -> thinkingLevel
                    else -> model.efforts.first()
                }
            }.onFailure { error = it.message ?: "Kunne ikke bytte modell." }
            modelSwitchText = ""
        }
    }

    fun selectThinkingLevel(level: String) {
        thinkingLevel = level
        if (activeProvider.isNotBlank() && activeModelId.isNotBlank()) prefs.put("thinking:$activeProvider/$activeModelId", level)
    }

    private fun syncThinking(provider: String, modelId: String) {
        if (provider.isBlank() || modelId.isBlank()) return
        activeProvider = provider
        activeModelId = modelId
        val model = models.firstOrNull { it.provider == provider && it.id == modelId } ?: return
        val fallback = if (model.provider.lowercase() in listOf("llama.cpp", "ollama", "strata", "llamacpp")) {
            listOf("minimal", "low", "medium", "high")
        } else emptyList()
        thinkingLevels = model.efforts.ifEmpty { fallback }
        if (thinkingLevels.isEmpty()) {
            thinkingLevel = ""
            return
        }
        val saved = prefs.string("thinking:$provider/$modelId")
        val stateLevel = stateThinkingLevel
        thinkingLevel = when {
            saved.isNotBlank() && saved in thinkingLevels -> saved
            stateLevel.isNotBlank() && stateLevel in thinkingLevels -> stateLevel
            else -> thinkingLevels.firstOrNull().orEmpty()
        }
    }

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

    // ---------------------------------------------------------------- chats

    /** Moves a chat to the PC's trash folder (the bridge keeps a copy). */
    fun deleteSession(file: String) {
        if (file.isBlank()) return
        scope.launch {
            runCatching { bridge.delete("/api/session", mapOf("file" to file)) }
                .onFailure { error = it.message ?: "Kunne ikke slette samtalen." }
            if (file == activeFile) {
                activeFile = ""
                activeTitle = ""
                messages = emptyList()
            }
            refresh()
        }
    }

    /** Renames a project in the registry; the folder on disk keeps its name. */
    fun renameProject(path: String, name: String) {
        if (path.isBlank() || name.isBlank()) return
        scope.launch {
            runCatching {
                bridge.post("/api/projects/rename", JSONObject().apply { put("path", path); put("name", name.trim()) })
                loadProjects()
            }.onFailure { error = it.message ?:"Kunne ikke endre navnet på prosjektet." }
        }
    }

    /** Removes a project from the app's list. Never touches the files on disk. */
    fun removeProject(path: String) {
        if (path.isBlank()) return
        scope.launch {
            runCatching { bridge.delete("/api/projects", mapOf("path" to path, "physical" to "0")) }
                .onFailure { error = it.message ?: "Kunne ikke fjerne prosjektet." }
            loadProjects()
        }
    }
    fun renameSession(file: String, name: String, cwd: String) {
        if (file.isBlank() || name.isBlank()) return
        scope.launch {
            runCatching {
                bridge.post("/api/sessions/name", JSONObject().apply {
                    put("file", file)
                    put("cwd", cwd)
                    put("name", name.trim())
                })
                if (file == activeFile) activeTitle = name.trim()
            }.onFailure { error = it.message ?: "Kunne ikke endre navnet." }
            refresh()
        }
    }

    fun archiveSession(file: String, archived: Boolean) {
        scope.launch {
            runCatching {
                bridge.post("/api/sessions/archive", JSONObject().apply {
                    put("file", file)
                    put("archived", archived)
                })
            }.onFailure { error = it.message ?: "Kunne ikke arkivere samtalen." }
            refresh()
        }
    }

    fun togglePin(file: String) {
        val next = pinned.toMutableSet()
        if (!next.add(file)) next.remove(file)
        pinned = next
        prefs.setPinned(next)
    }

    fun isUnread(session: SessionInfo): Boolean {
        val seen = seenCounts[session.file] ?: return false
        return session.messageCount > seen
    }

    fun markSeen(file: String, count: Int) {
        if (file.isBlank()) return
        seenCounts = seenCounts + (file to count)
        prefs.markSeen(file, count)
    }

    fun markAllRead() {
        sessions.forEach { markSeen(it.file, it.messageCount) }
    }

    // ---------------------------------------------------------------- files

    /** The folder the files screen should look at when nothing else is chosen. */
    fun toolCwd(): String = activeCwd.takeIf { it.isNotBlank() }
        ?: projects.firstOrNull()?.path.orEmpty()

    fun loadFs(path: String) {
        scope.launch {
            fsBusy = true
            fsError = ""
            fsNotice = ""
            runCatching {
                val data = bridge.get("/api/fs/list", mapOf("path" to path))
                if (data.optBoolean("roots")) {
                    fsPath = ""
                    fsRoots = FsEntry.list(data.optJSONArray("entries"))
                    val places = data.optJSONArray("places")
                    fsPlaces = if (places == null) emptyList() else (0 until places.length()).mapNotNull { index ->
                        val item = places.optJSONObject(index) ?: return@mapNotNull null
                        FsEntry(
                            name = item.optString("label"),
                            path = item.optString("path"),
                            isDir = true,
                            size = 0,
                            mtime = 0,
                        )
                    }
                    fsEntries = emptyList()
                    fsFile = null
                    editingContent = null
                } else {
                    fsPath = data.optString("path")
                    fsEntries = FsEntry.list(data.optJSONArray("entries"))
                        .sortedWith(compareByDescending<FsEntry> { it.isDir }.thenBy { it.name.lowercase() })
                    fsRoots = emptyList()
                    fsPlaces = emptyList()
                }
            }.onFailure { fsError = it.message ?: "Kunne ikke lese mappen." }
            fsBusy = false
        }
    }

    fun fsRootsListing() = loadFs("")

    fun canGoUp(): Boolean = fsPath.isNotBlank() && java.io.File(fsPath).parent != null

    fun fsUp() {
        if (fsPath.isBlank()) return
        val parent = java.io.File(fsPath).parent ?: ""
        loadFs(parent)
    }

    fun openFile(path: String) {
        scope.launch {
            fsError = ""
            runCatching {
                val data = bridge.get("/api/files/read", mapOf("path" to path))
                fsFile = FileContent(
                    path = data.optString("path"),
                    content = data.optString("content"),
                    size = data.optLong("size"),
                    mtime = data.optLong("mtime"),
                )
                editingContent = null
            }.onFailure { fsError = it.message ?: "Kunne ikke lese filen." }
        }
    }

    fun closeFile() {
        fsFile = null
        editingContent = null
    }

    fun startEditing() {
        editingContent = fsFile?.content
    }

    fun updateEditing(value: String) {
        editingContent = value
    }

    fun cancelEditing() {
        editingContent = null
    }

    fun saveFile() {
        val file = fsFile ?: return
        val content = editingContent ?: return
        scope.launch {
            fsError = ""
            runCatching {
                bridge.post("/api/files/write", JSONObject().apply {
                    put("path", file.path)
                    put("content", content)
                    if (file.mtime > 0) put("expectedMtime", file.mtime)
                })
                editingContent = null
                fsNotice = "Lagret ${file.name}"
                val data = bridge.get("/api/files/read", mapOf("path" to file.path))
                fsFile = FileContent(
                    path = data.optString("path"),
                    content = data.optString("content"),
                    size = data.optLong("size"),
                    mtime = data.optLong("mtime"),
                )
            }.onFailure { fsError = it.message ?: "Kunne ikke lagre filen." }
        }
    }

    fun makeDir(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank() || fsPath.isBlank()) return
        val target = java.io.File(fsPath, trimmed).path
        scope.launch {
            runCatching {
                bridge.post("/api/fs/mkdir", JSONObject().apply { put("path", target) })
                fsNotice = "Opprettet $trimmed"
                loadFs(fsPath)
            }.onFailure { fsError = it.message ?: "Kunne ikke opprette mappen." }
        }
    }

    fun deleteEntry(path: String) {
        scope.launch {
            runCatching {
                bridge.post("/api/fs/delete", JSONObject().apply { put("path", path) })
                if (fsFile?.path == path) closeFile()
                fsNotice = "Slettet"
                loadFs(fsPath)
            }.onFailure { fsError = it.message ?: "Kunne ikke slette." }
        }
    }

    fun renameEntry(path: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return
        val parent = java.io.File(path).parent ?: return
        val target = java.io.File(parent, trimmed).path
        scope.launch {
            runCatching {
                bridge.post("/api/fs/rename", JSONObject().apply { put("from", path); put("to", target) })
                fsNotice = "Navn endret"
                loadFs(fsPath)
            }.onFailure { fsError = it.message ?: "Kunne ikke endre navnet." }
        }
    }

    fun dismissFsError() { fsError = "" }

    fun dismissFsNotice() { fsNotice = "" }

    // ------------------------------------------------------------ filjobber

    /**
     * Copies a file or folder into [toDir] through the bridge's job API and polls
     * the job until it finishes, so the list can show bytes and percent.
     */
    fun copyEntry(from: String, toDir: String) {
        if (from.isBlank() || toDir.isBlank() || fsJobRunning) return
        fsJobRunning = true
        fsJobText = "Starter kopiering …"
        fsJobPercent = -1
        prefs.put("copyTo", toDir)
        val name = java.io.File(from).name
        if (name.isBlank()) return
        val target = toDir.trimEnd('\\', '/') + "\\" + name
        scope.launch {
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
                fsError = it.message ?: "Kunne ikke kopiere."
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
                if (stage == "error") {
                    fsError = job.optString("error").ifBlank { "Kopieringen feilet." }
                }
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
        scope.launch {
            runCatching { bridge.post("/api/fs/job", JSONObject().apply { put("id", id); put("action", "cancel") }) }
        }
    }

    fun rememberCopyTarget(path: String) = prefs.put("copyTo", path)

    fun lastCopyTarget(): String = prefs.string("copyTo", "")

    private fun fsSize(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
        bytes >= 1024L * 1024 -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
        bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f kB", bytes / 1024.0)
        else -> "$bytes B"
    }

    // ---------------------------------------------------------------- git

    fun loadGit() = loadGit(toolCwd())

    fun loadGit(path: String) {
        scope.launch {
            gitBusy = true
            gitError = ""
            if (path.isBlank()) {
                gitStatus = null
                gitLog = emptyList()
                gitError = "Ingen prosjektmappe valgt ennå – åpne en samtale først."
                gitBusy = false
                return@launch
            }
            gitPath = path
            runCatching {
                gitStatus = bridge.get("/api/git/status", mapOf("path" to path))
                val log = bridge.get("/api/git/log", mapOf("path" to path))
                val commits = log.optJSONArray("commits")
                gitLog = if (commits == null) emptyList() else (0 until commits.length()).mapNotNull { commits.optJSONObject(it) }
            }.onFailure {
                gitStatus = null
                gitLog = emptyList()
                gitError = it.message ?: "Kunne ikke lese Git-status."
            }
            gitBusy = false
        }
    }

    fun stageAll() {
        val files = gitFiles().map { it.optString("path") }.filter { it.isNotBlank() }
        if (files.isEmpty() || gitPath.isBlank()) return
        scope.launch {
            runCatching {
                bridge.post("/api/git/stage", JSONObject().apply {
                    put("cwd", gitPath)
                    put("files", JSONArray(files))
                })
            }.onFailure { gitError = it.message ?: "Kunne ikke stage filene." }
            loadGit()
        }
    }

    fun commit(message: String) {
        if (gitPath.isBlank() || message.isBlank()) return
        scope.launch {
            runCatching {
                bridge.post("/api/git/commit", JSONObject().apply {
                    put("cwd", gitPath)
                    put("message", message.trim())
                })
            }.onFailure { gitError = it.message ?: "Commit feilet." }
            loadGit()
        }
    }

    fun gitFiles(): List<JSONObject> {
        val files = gitStatus?.optJSONArray("files") ?: return emptyList()
        return (0 until files.length()).mapNotNull { files.optJSONObject(it) }
    }

    fun openDiff(file: String) {
        if (gitPath.isBlank()) return
        scope.launch {
            runCatching {
                val data = bridge.get("/api/git/diff", mapOf("path" to gitPath, "file" to file))
                gitDiffTitle = file
                val diff = data.optString("diff")
                gitDiffText = diff.ifBlank { "Ingen endringer i filen." }
            }.onFailure { gitError = it.message ?: "Kunne ikke hente diff." }
        }
    }

    fun closeDiff() {
        gitDiffText = null
        gitDiffTitle = ""
    }

    fun dismissGitError() { gitError = "" }

    // ---------------------------------------------------------------- terminal

    fun terminalStart() {
        if (terminalSocket != null) return
        scope.launch {
            terminalError = ""
            val dir = toolCwd()
            if (dir.isBlank()) {
                terminalError = "Velg en samtale eller et prosjekt først."
                return@launch
            }
            terminalCwd = dir
            runCatching {
                val data = bridge.post("/api/terminal/create", JSONObject().apply {
                    put("cwd", dir)
                    put("cols", 120)
                    put("rows", 30)
                })
                val id = data.optString("id")
                require(id.isNotBlank()) { "Fikk ingen terminal fra bridgen." }
                terminalId = id
                terminalOutput = ""
                terminalRunning = true
                terminalSocket = bridge.terminalSocket(
                    id = id,
                    onText = { text -> scope.launch { appendTerminal(text) } },
                    onOpen = {},
                    onClosed = { scope.launch { terminalRunning = false } },
                )
            }.onFailure {
                terminalRunning = false
                terminalError = it.message ?: "Kunne ikke starte terminalen."
            }
        }
    }

    private fun appendTerminal(text: String) {
        terminalOutput = (terminalOutput + stripAnsi(text)).takeLast(120_000)
    }

    private fun stripAnsi(text: String): String = text
        .replace(ANSI_CSI, "")
        .replace(ANSI_OSC, "")
        .replace("\r\n", "\n")
        .replace('\r', '\n')

    fun terminalSend(input: String) {
        val socket = terminalSocket ?: return
        socket.send(JSONObject().apply { put("type", "input"); put("data", input) }.toString())
    }

    fun terminalSendLine(line: String) {
        if (line.isBlank()) return
        val socket = terminalSocket ?: return
        socket.send(JSONObject().apply { put("type", "input"); put("data", line + "\r") }.toString())
    }

    fun terminalCtrlC() {
        val socket = terminalSocket ?: return
        socket.send(JSONObject().apply { put("type", "input"); put("data", "\u0003") }.toString())
    }

    fun terminalClear() {
        terminalOutput = ""
    }

    fun terminalStop() {
        terminalSocket?.close(1000, "bye")
        terminalSocket = null
        terminalRunning = false
        val id = terminalId
        terminalId = ""
        if (id.isNotBlank()) {
            scope.launch {
                runCatching { bridge.post("/api/terminal/kill", JSONObject().apply { put("id", id) }) }
            }
        }
    }

    fun dismissTerminalError() { terminalError = "" }

    // ---------------------------------------------------------------- adb

    fun loadAdb() {
        scope.launch {
            adbBusy = true
            adbError = ""
            runCatching {
                adbStatus = bridge.get("/api/adb/status")
            }.onFailure { adbError = it.message ?: "Kunne ikke hente ADB-status." }
            adbBusy = false
        }
    }

    fun installAdb() {
        scope.launch {
            adbBusy = true
            adbError = ""
            runCatching {
                bridge.post("/api/adb/install")
            }.onFailure { adbError = it.message ?: "Kunne ikke installere ADB." }
            adbBusy = false
            loadAdb()
        }
    }

    fun dismissAdbError() { adbError = "" }

    fun adbDevices(): List<JSONObject> {
        val devices = adbStatus?.optJSONArray("devices") ?: return emptyList()
        return (0 until devices.length()).mapNotNull { devices.optJSONObject(it) }
    }

    // ---------------------------------------------------------------- UI state

    // ------------------------------------------------------------ chat profile

    /** Applies the bridge's chatProfile (chat | plan | build). */
    private fun applyChatProfile(profile: JSONObject) {
        val mode = profile.optString("mode")
        if (mode in CHAT_MODES) chatMode = mode
        chatLight = profile.optBoolean("light", chatLight)
    }

    fun chooseChatMode(mode: String) {
        if (mode !in CHAT_MODES || mode == chatMode) return
        chatMode = mode
        prefs.put("chatMode", mode)
    }

    fun chooseReasoning(level: String) {
        if (level == reasoningLevel) return
        reasoningLevel = level
        scope.launch {
            runCatching { bridge.post("/api/reasoning", org.json.JSONObject().put("level", level)) }
        }
    }

    fun loadReasoning() {
        scope.launch {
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
        scope.launch {
            runCatching {
                bridge.post("/api/retry", org.json.JSONObject().apply {
                    put("cwd", activeCwd)
                    put("file", activeFile)
                })
            }.onFailure { error = it.message ?: "Kunne ikke prøve igjen" }
        }
    }

    fun compactContext() {
        contextNoticeLevel = ""
        contextNoticeText = ""
        scope.launch {
            runCatching { bridge.post("/api/context/compact", org.json.JSONObject().put("cwd", activeCwd)) }
                .onSuccess { noticeText = tr("Konteksten er komprimert. Neste melding starter med et sammendrag.", "Context compacted. The next message starts with a summary.") }
                .onFailure { error = it.message ?: "Kunne ikke komprimere" }
        }
    }

    fun updateContextNotice() {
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
        prefs.put("chatLight", light)
    }

    fun chatProfileJson(): JSONObject = JSONObject().apply {
        put("mode", chatMode)
        put("light", chatLight)
    }

    fun selectTheme(id: String) {
        themeId = id
        prefs.put("themeId", id)
    }

    fun selectLang(value: AppLang) {
        lang = value
        prefs.put("lang", value.name)
    }

    fun chooseSidebarLayout(layout: SidebarLayout) {
        sidebarLayout = layout
        prefs.saveSidebarLayout(layout.id)
    }

    fun updateDraft(value: String) {
        draft = value
        if (activeFile.isNotBlank()) prefs.saveDraft(activeFile, value)
    }

    fun dismissError() { error = "" }

    fun reportError(message: String) { error = message }

    fun dismissNotice() { noticeText = "" }

    fun saveWindow(width: Int, height: Int) = prefs.saveWindow(width, height)

    private fun deriveTitle(text: String): String {        var value = text.trim().lineSequence().firstOrNull().orEmpty().trim()
        val fillers = listOf(
            "hvis du kan ", "hvis du kunne ", "kan du ", "kunne du ", "kan dere ", "kunne dere ",
            "jeg vil at du ", "jeg vil ", "jeg trenger at du ", "jeg trenger ", "vennligst ",
            "vær så snill ", "er det mulig å ", "please ", "could you ", "can you ",
            "i want you to ", "i want ", "i need you to ", "i need ",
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
        value = value.trimEnd('.', '!', '?', ':', ';', ' ')
        if (value.isBlank()) value = text.trim().lineSequence().firstOrNull().orEmpty()
        if (value.length > 64) value = value.take(64).trimEnd() + " …"
        return value.replaceFirstChar { char -> if (char.isLowerCase()) char.titlecase() else char.toString() }
    }

    // ------------------------------------------------------------- assistenten

    var assistantReady by mutableStateOf(false)
        private set
    var assistantListening by mutableStateOf(false)
        private set
    var assistantLevel by mutableStateOf(0f)
        private set
    var assistantBusy by mutableStateOf(false)
        private set
    var assistantNotice by mutableStateOf("")
        private set
    var assistantPhase by mutableStateOf(AssistantPhase.Idle)
        private set
    var assistantStep by mutableStateOf("")
        private set
    /** Modellene broen lastet ut da talemodus startet - vises naar du avslutter. */
    var assistantUnloaded by mutableStateOf<List<String>>(emptyList())
        private set
    /** Stemmeprofilen Nimay bruker, f.eks. kvinne_varm. */
    var assistantVoice by mutableStateOf("")
        private set
    var assistantConfirmExit by mutableStateOf(false)
        private set

    /** Skriver et steg til konsollen, saa feil kan finnes i loggen. */
    private fun voiceTrace(step: String) {
        println("[tale] " + java.time.LocalTime.now().withNano(0) + " " + step)
    }

    private fun phase(next: AssistantPhase, step: String = "") {        assistantPhase = next
        assistantStep = step
        // Overlegget skal bare ligge over appen naar en talesamtale faktisk
        // paagaar. Det styres av assistantOverlay, ikke av fasen.
    }

    private val assistantMic = AssistantAudio.Mic()
    private var assistantLevelJob: Job? = null
    // Talemodus varer i to minutter etter siste mikrobruk - samme vindu som
    // broen holder motoren varm. Innenfor vinduet leses svar hoeyt.
    private var voiceUntil = 0L
    private var fillerJob: Job? = null
    private var bargeJob: Job? = null

    /** True naar en talesamtale faktisk er i gang (ikke bare vinduet). */
    var assistantOverlay by mutableStateOf(false)
        private set

    fun isVoiceMode(): Boolean = System.currentTimeMillis() < voiceUntil && assistantOverlay

    fun clearAssistantNotice() { assistantNotice = "" }

    /** Ett trykk: hun lytter. Ett trykk til: stopp, hoer etter og fyll utkastet. */
    private var listeningJob: Job? = null
    private var partialJob: Job? = null
    @Volatile private var partialBusy = false

    /**
     * Ett trykk: hun lytter. Du snakker, teksten vokser mens du snakker, hun
     * sender selv naar du blir stille, svarer hoeyt og lytter igjen.
     */
    fun toggleAssistantMic() {
        // En tidligere oekt kan ha etterlatt flagget paa uten at mikrofonen
        // faktisk lyttet. Da skal trykket starte paa nytt, ikke avslutte.
        val live = assistantListening && listeningJob?.isActive == true
        if (live) {
            finishUtterance(send = true)
            return
        }
        assistantListening = false
        startListening()
    }

    /**
     * Modellen som svarer i talemodus. Sky-modellen er standard fordi den alltid
     * passer i VRAM sammen med stemmen; lokale modeller kan velges, men de maa
     * da vaere smaa nok.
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

    val assistantContextPercent: Int
        get() = if (contextWindow > 0) (contextTokens * 100 / contextWindow) else 0

    /** Sier fra naar konteksten blir stor, men bare én gang per terskel. */
    private fun maybeWarnContext() {
        if (!isVoiceMode()) return
        val percent = assistantContextPercent
        val threshold = when {
            percent >= 90 -> 90
            percent >= 75 -> 75
            else -> 0
        }
        if (threshold == 0 || threshold <= lastContextWarn) return
        lastContextWarn = threshold
        assistantContextWarn = threshold
        speakAssistant(
            if (threshold >= 90) {
                "Konteksten er nesten full. Start en ny talesamtale, eller bytt til en sky-modell."
            } else {
                "Konteksten begynner å bli full. Vil du starte en ny talesamtale, eller bytte til en sky-modell?"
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
        scope.launch {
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
    private fun defaultVoiceModel(): ModelInfo? {
        val local = models.filter { isLocalProvider(it.provider) }
        return local.firstOrNull { it.id.contains("4b", true) || it.name.contains("4b", true) }
            ?: local.firstOrNull { !it.id.contains("20b", true) && !it.name.contains("20b", true) }
            ?: models.firstOrNull { !isLocalProvider(it.provider) }
    }

    /** Venter til hun er ferdig for hun bytter - broen avviser bytte midt i en runde. */
    fun switchVoiceModelSafely(preferCloud: Boolean = false) {
        scope.launch {
            if (models.isEmpty()) {
                runCatching {
                    val data = bridge.get("/api/models", mapOf("cwd" to activeCwd))
                    val array = data.optJSONArray("models") ?: JSONArray()
                    models = (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(ModelInfo::from) }
                }
            }
            if (preferCloud) {
                models.firstOrNull { !isLocalProvider(it.provider) }?.let { voiceModel = it.id }
            } else if (voiceModel.isBlank() || voiceTarget() == null) {
                defaultVoiceModel()?.let { voiceModel = it.id }
            }
            var waited = 0
            while ((busy || stream.active) && waited < 600) {
                delay(200)
                waited += 1
            }
            switchVoiceModelNow()
        }
    }

    fun setVoiceModel(model: ModelInfo) {
        voiceModel = model.id
        chooseModel(model)
    }

    /** Sjekker hvilken modell som faktisk svarer. Bytter ikke av seg selv. */
    private suspend fun checkVoiceModel() {
        if (models.isEmpty()) {
            runCatching {
                val data = bridge.get("/api/models", mapOf("cwd" to activeCwd))
                val array = data.optJSONArray("models") ?: JSONArray()
                models = (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(ModelInfo::from) }
            }.onFailure { assistantNotice = "Kunne ikke hente modellisten: ${it.message}" }
        }
        if (models.isEmpty()) return
        if (voiceModel.isBlank() || voiceTarget() == null) {
            defaultVoiceModel()?.let { voiceModel = it.id }
        }
        val target = voiceTarget()
        assistantModelReady = target != null && activeModelName == target.name
        if (target == null) {
            assistantNotice = "Talemodellen «$voiceModel» finnes ikke i OMPs liste."
        }
    }

    private fun voiceTarget(): ModelInfo? = models.firstOrNull {
        it.id.equals(voiceModel, true) || it.name.contains(voiceModel, true)
    }

    /** Gjoer talemodellen klar for OMP for vi sender noe. Uten dette ble turen staaende. */
    private suspend fun ensureVoiceModelReady() {
        if (models.isEmpty()) {
            runCatching {
                val data = bridge.get("/api/models", mapOf("cwd" to activeCwd))
                val array = data.optJSONArray("models") ?: JSONArray()
                models = (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(ModelInfo::from) }
            }
        }
        if (voiceModel.isBlank() || voiceTarget() == null) {
            defaultVoiceModel()?.let { voiceModel = it.id }
        }
        val target = voiceTarget() ?: return
        if (activeModelName == target.name) {
            assistantModelReady = true
            return
        }
        phase(AssistantPhase.Starting, "Gjør klar ${target.name} …")
        chooseModel(target)
        var waited = 0
        while (waited < 150) {
            delay(200)
            waited += 1
            if (waited % 5 == 0) refresh()
            if (activeModelName == target.name) break
        }
        assistantModelReady = activeModelName == target.name
        if (!assistantModelReady) {
            assistantNotice = "Fikk ikke gjort klar ${target.name} (står som «${activeModelName.ifBlank { "ingen" }}»)."
        }
    }

    /** Bytter samtalen til talemodellen, og sier fra hvis det ikke gikk. */
    /** Som switchVoiceModelNow, men venter til hun er ferdig og henter listen om den mangler. */
    fun switchVoiceModelSafely() {
        scope.launch {
            if (models.isEmpty()) {
                runCatching {
                    val data = bridge.get("/api/models", mapOf("cwd" to activeCwd))
                    val array = data.optJSONArray("models") ?: JSONArray()
                    models = (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(ModelInfo::from) }
                }
            }
            var waited = 0
            while ((busy || stream.active) && waited < 600) {
                delay(200)
                waited += 1
            }
            switchVoiceModelNow()
        }
    }

    fun switchVoiceModelNow() {
        val target = voiceTarget() ?: run {
            assistantNotice = "Finner ikke «$voiceModel» i modellisten."
            return
        }
        scope.launch {
            chooseModel(target)
            delay(1200)
            refresh()
            delay(400)
            assistantModelReady = activeModelName == target.name
            if (!assistantModelReady) {
                assistantNotice = "Byttet gikk ikke: står som «${activeModelName.ifBlank { "ingen" }}»."
            }
        }
    }

    /** Avslutter talemodus. Alltid med bekreftelse, fordi modellene skal tilbake i VRAM. */
    fun requestExitVoiceMode() {
        assistantConfirmExit = true
    }

    fun cancelExitVoiceMode() {
        assistantConfirmExit = false
    }

    fun confirmExitVoiceMode() {
        assistantConfirmExit = false
        stopAssistantConversation()
        scope.launch { runCatching { bridge.post("/assistant/stop") } }
    }

    fun stopAssistantConversation() {
        assistantConfirmExit = false
        assistantOverlay = false
        assistantListening = false
        listeningJob?.cancel()
        listeningJob = null
        partialJob?.cancel()
        partialJob = null
        partialBusy = false
        assistantMic.cancel()
        assistantLevel = 0f
        AssistantAudio.stopPlayback()
        phase(AssistantPhase.Idle)
    }

    private fun startListening() {
        if (assistantListening) return
        scope.launch {
            // Rydd all gammel tilstand for vi starter, saa en tidligere oekt
            // ikke kan blokkere en ny.
            listeningJob?.cancel()
            listeningJob = null
            partialJob?.cancel()
            partialJob = null
            assistantMic.cancel()
            assistantListening = false
            assistantNotice = ""
            voiceTrace("start: ryddet")
            phase(AssistantPhase.Starting, "Tømmer VRAM og starter talemotoren …")
            // Sikkerhetsnett: blir starten staaende, skal appen aldri laase seg.
            scope.launch {
                delay(180_000)
                if (assistantPhase == AssistantPhase.Starting) {
                    assistantNotice = "Tale startet ikke. Prøv igjen."
                    phase(AssistantPhase.Idle)
                }
            }
            // Tale skal virke uten at du først har åpnet en samtale.
            if (activeFile.isBlank()) {
                var cwd = activeCwd.ifBlank { sessions.firstOrNull()?.cwd.orEmpty() }
                if (cwd.isBlank()) {
                    // Ved oppstart kan samtalelisten fortsatt være tom.
                    refresh()
                    var ventet = 0
                    while (sessions.isEmpty() && ventet < 50) {
                        delay(100)
                        ventet += 1
                    }
                    cwd = activeCwd.ifBlank { sessions.firstOrNull()?.cwd.orEmpty() }
                }
                if (cwd.isBlank()) {
                    assistantNotice = "Fant ingen prosjekter å starte samtalen i."
                    phase(AssistantPhase.Idle)
                    return@launch
                }
                phase(AssistantPhase.Starting, "Lager en ny samtale …")
                newSession(cwd)
                // OMP bruker 10-15 sekunder paa en ny samtale, saa vi venter
                // lenge nok - foer ga vi opp etter fem og avbrøt hele starten.
                var waited = 0
                while (activeFile.isBlank() && error.isBlank() && waited < 600) {
                    delay(100)
                    waited += 1
                }
                voiceTrace("samtale: fil=${activeFile.isNotBlank()} etter ${waited / 10.0}s feil=${error}")
                if (activeFile.isBlank()) {
                    assistantNotice = error.ifBlank { "Fikk ikke startet en samtale." }
                    phase(AssistantPhase.Idle)
                    return@launch
                }
            }
            // Forst tommer vi kortet, saa sjekker vi modellen. Motsatt rekkefolge
            // provde aa laste talemodellen mens OMP-modellen fortsatt la i VRAM.
            val started = runCatching { bridge.post("/assistant/start") }.getOrNull()
            val reachable = started?.optJSONObject("engine")?.optBoolean("reachable") == true
            voiceTrace("assistant/start: reachable=$reachable feil=${started?.optString("error").orEmpty()}")
            assistantReady = reachable
            assistantVoice = started?.optJSONObject("engine")?.optString("voice").orEmpty()
            assistantUnloaded = runCatching {
                val list = started?.optJSONArray("released") ?: JSONArray()
                (0 until list.length()).mapNotNull { index ->
                    val item = list.optJSONObject(index) ?: return@mapNotNull null
                    val model = item.optString("model").ifBlank { item.optString("engine") }
                    model + if (item.optString("via") == "stop") " (stoppet)" else ""
                }
            }.getOrElse { emptyList() }
            checkVoiceModel()
            ensureVoiceModelReady()
            voiceTrace("modell: klar=${assistantModelReady} aktiv=${activeModelName.ifBlank { "ingen" }} valgt=$voiceModel")
            if (!reachable) {
                assistantNotice = "Assistenten svarer ikke."
                phase(AssistantPhase.Idle)
                return@launch
            }
            if (!assistantMic.start()) {
                voiceTrace("mic: startet IKKE")
                assistantNotice = "Fant ingen mikrofon."
                stopAssistantConversation()
                return@launch
            }
            voiceTrace("mic: startet ok")
            assistantOverlay = true
            assistantListening = true
            voiceUntil = System.currentTimeMillis() + 120_000
            phase(AssistantPhase.Listening, "Lytter – bare snakk")
            listeningJob = scope.launch { listenLoop() }
        }
    }

    /**
     * Starter mikrofonen paa nytt innenfor samme talesamtale, uten aa laste
     * motor og modell paa nytt. Brukes etter hvert svar.
     */
    private fun beginListening() {
        voiceTrace("lytter igjen")
        if (assistantListening) return
        if (!assistantOverlay) return
        if (!assistantMic.start()) {
            assistantNotice = "Mistet mikrofonen."
            stopAssistantConversation()
            return
        }
        assistantListening = true
        assistantLevel = 0f
        voiceUntil = System.currentTimeMillis() + 120_000
        phase(AssistantPhase.Listening, "Lytter – bare snakk")
        listeningJob = scope.launch { listenLoop() }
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
            // hver 1,2 s: vis det hun har hoert saa langt
            if (heard && ticks % 20 == 0) requestPartial()
            if (heard && silence >= PAUSE_MS) {
                finishUtterance(send = true)
                return
            }
            if (!heard && quiet >= 15_000) {
                // ingen tale paa 15 sekunder - slipp mikrofonen
                stopAssistantConversation()
                return
            }
        }
        assistantLevel = 0f
    }

    /** Delvis transkribering mens du snakker, saa teksten vokser i feltet. */
    private fun requestPartial() {
        if (partialBusy) return
        val wav = assistantMic.snapshotWav()
        if (wav.size < 12000) return
        partialBusy = true
        partialJob = scope.launch {
            runCatching {
                val heard = bridge.post("/assistant/transcribe", JSONObject().apply {
                    put("audio", java.util.Base64.getEncoder().encodeToString(wav))
                })
                val text = heard.optString("text").trim()
                if (text.isNotBlank() && assistantListening) updateDraft(text)
            }
            partialBusy = false
        }
    }

    private fun finishUtterance(send: Boolean) {
        if (!assistantListening) return
        assistantListening = false
        listeningJob?.cancel()
        listeningJob = null
        partialJob?.cancel()
        partialJob = null
        partialBusy = false
        val wav = assistantMic.stop()
        voiceTrace("lytt: ${wav.size} byte")
        assistantLevel = 0f
        if (wav.size < 4000) {
            assistantNotice = "Hørte ikke noe – prøv igjen."
            if (assistantOverlay) beginListening() else phase(AssistantPhase.Idle)
            return
        }
        scope.launch {
            phase(AssistantPhase.Transcribing, "Tolker det du sa …")
            val text = runCatching {
                val heard = bridge.post("/assistant/transcribe", JSONObject().apply {
                    put("audio", java.util.Base64.getEncoder().encodeToString(wav))
                })
                heard.optString("text").trim()
            }.getOrNull().orEmpty()
            if (text.isBlank()) {
                assistantNotice = "Hørte ikke noe – prøv igjen."
                if (assistantOverlay) beginListening() else phase(AssistantPhase.Idle)
                return@launch
            }
            voiceTrace("tekst: ${text.length} tegn")
            updateDraft(text)
            if (send) send(text) else phase(AssistantPhase.Idle)
        }
    }

    /** Leser en tekst hoyt i hennes stemme. Stopper eventuell avspilling foerst. */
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
        scope.launch {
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
                        assistantNotice = "OMP svarte ikke på denne. Prøv igjen."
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
                voiceTrace("innhentet svar fra filen (${antall} meldinger)")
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
        // Aldri les opp brukerens egen tekst - da hoeres det ut som ekko.
        val lastUser = messages.lastOrNull { it.role == "user" }?.text?.trim()
        if (lastUser != null && clean == lastUser) return
        voiceTrace("les opp: ${clean.length} tegn")
        scope.launch {
            // Stroemmende opplesing: foerste setning hoeres mens resten lages.
            phase(AssistantPhase.Thinking, "Lager lyd …")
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
                            voiceTrace("opplesing feilet: ${svar.exceptionOrNull()?.message}")
                            break
                        }
                        val spoken = svar.getOrNull() ?: break
                        val b64 = spoken.optString("audio")
                        if (b64.isBlank()) break
                        if (forste) {
                            phase(AssistantPhase.Speaking, "Leser opp – snakk hvis du vil avbryte")
                            forste = false
                        }
                        kanal.send(java.util.Base64.getDecoder().decode(b64))
                    }
                } finally {
                    kanal.close()
                }
            }
            // Halv-dupleks paa hoyttaler: se kommentar i Android-versjonen.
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

    /** Leser det siste svaret hoeyt, men bare naar talemodus er aktiv. */
    private fun speakLastAnswer() {
        if (!assistantOverlay) return
        val text = messages.lastOrNull { it.role == "assistant" }?.text?.trim().orEmpty()
        if (text.isNotBlank()) speakAssistant(text) else beginListening()
    }

    /**
     * Mens hun snakker: lytter paa mikrofonen og kutter henne naar du tar ordet.
     * Med headsett er lekkasjen maalt ca. 47 dB under talen, saa terskelen kan
     * ligge godt over stoygulvet uten aa utloese paa henne selv.
     */
    private fun watchForBargeIn() {
        if (!isVoiceMode()) return
        bargeJob?.cancel()
        bargeJob = scope.launch {
            if (!assistantMic.start()) return@launch
            var hits = 0
            try {
                while (AssistantAudio.isPlaying) {
                    delay(60)
                    if (assistantMic.level > 0.15f) {
                        hits++
                        if (hits >= 2) {
                            AssistantAudio.stopPlayback()
                            // Hun ble avbrutt: mikrofonen fortsetter, og du avslutter
                            // opptaket med samme knapp som vanlig.
                            assistantListening = true
                            voiceUntil = System.currentTimeMillis() + 120_000
                            assistantLevelJob?.cancel()
                            assistantLevelJob = scope.launch {
                                while (assistantListening) {
                                    assistantLevel = assistantMic.level
                                    delay(50)
                                }
                                assistantLevel = 0f
                            }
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

    fun stopAssistantSpeech() {
        bargeJob?.cancel()
        AssistantAudio.stopPlayback()
    }
}

// ANSI/OSC escapes from the PTY are decoration we cannot render, so they are
// stripped before the terminal output reaches the view.
private val ANSI_CSI = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
private val ANSI_OSC = Regex("\u001B\\][^\u0007]*\u0007")

/** The three work modes the bridge understands in chatProfile.mode. */
private val CHAT_MODES = setOf("chat", "plan", "build")
