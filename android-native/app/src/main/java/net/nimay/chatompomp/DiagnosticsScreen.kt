package net.nimay.chatompomp

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

/**
 * Settings → Drift on Android: the same operations as the desktop dialog —
 * status, restart, stop all, doctor checks, models in VRAM, model servers, log,
 * disk, updates and network/pairing.
 */
@Composable
fun DiagnosticsScreen(vm: AppViewModel, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var doctor by remember { mutableStateOf<JSONObject?>(null) }
    var network by remember { mutableStateOf<JSONObject?>(null) }
    var disk by remember { mutableStateOf<JSONObject?>(null) }
    var update by remember { mutableStateOf<JSONObject?>(null) }
    var servers by remember { mutableStateOf<JSONObject?>(null) }
    var logs by remember { mutableStateOf<JSONObject?>(null) }
    var logSource by remember { mutableStateOf("bridge") }
    var logLevel by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var confirmRestart by remember { mutableStateOf(false) }

    suspend fun loadLogs() {
        runCatching { vm.bridge.get("/api/logs", mapOf("lines" to "200", "level" to logLevel, "source" to logSource)) }
            .onSuccess { logs = it }
            .onFailure { logs = JSONObject().put("error", it.message ?: "kunne ikke lese loggen") }
    }
    suspend fun loadServers() {
        runCatching { vm.bridge.get("/api/local/servers") }.onSuccess { servers = it }
    }
    suspend fun loadAll() {
        runCatching { vm.bridge.get("/api/doctor") }.onSuccess { doctor = it }
        runCatching { vm.bridge.get("/api/network") }.onSuccess { network = it }
        runCatching { vm.bridge.get("/api/diagnostics/disk") }.onSuccess { disk = it }
        runCatching { vm.bridge.get("/api/update/check") }.onSuccess { update = it }
        loadServers()
        loadLogs()
    }
    LaunchedEffect(Unit) { loadAll() }
    LaunchedEffect(logSource, logLevel) { loadLogs() }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = vm.tr("Tilbake", "Back"))
            }
            Column {
                Text(vm.tr("Drift", "Operations"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    vm.tr("Status, logger, modeller og opprydding", "Status, logs, models and cleanup"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {

            // -------------------------------------------------------------- status
            Section(vm.tr("STATUS", "STATUS")) {
                Line(vm.tr("Bridge", "Bridge"), (doctor?.optString("version").orEmpty().ifBlank { "?" }) + " · " + uptimeText(doctor?.optInt("uptimeSeconds") ?: 0))
                Line(vm.tr("OMP", "OMP"), if (vm.ompMissing) vm.tr("mangler", "missing") else vm.tr("funnet", "found"))
                Line(vm.tr("Paring", "Pairing"), vm.pairing?.origin.orEmpty().ifBlank { "?" })
                val checks = doctor?.optJSONArray("checks")
                if (checks != null) {
                    var failed = 0
                    for (index in 0 until checks.length()) if (!checks.optJSONObject(index)?.optBoolean("ok")!!) failed += 1
                    Line(
                        vm.tr("Doctor", "Doctor"),
                        if (failed == 0) vm.tr("alle ${checks.length()} sjekker OK", "all ${checks.length()} checks OK")
                        else vm.tr("$failed av ${checks.length()} feiler", "$failed of ${checks.length()} fail"),
                    )
                }
            }

            // ------------------------------------------------------------- actions
            Section(vm.tr("HANDLINGER", "ACTIONS")) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { confirmRestart = true }, enabled = busy.isBlank()) {
                        Text(vm.tr("Start bridgen på nytt", "Restart bridge"), fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                busy = "stop-all"
                                runCatching { vm.bridge.post("/api/maintenance/stop-all") }
                                    .onSuccess { notice = vm.tr("Alle kjøringer er stoppet.", "All turns stopped.") }
                                    .onFailure { notice = it.message ?: "Feilet" }
                                busy = ""
                            }
                        },
                        enabled = busy.isBlank(),
                    ) { Text(vm.tr("Stopp alle", "Stop all"), fontSize = 12.sp) }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                busy = "cleanup"
                                runCatching { vm.bridge.post("/api/maintenance/cleanup") }
                                    .onSuccess { result ->
                                        val removed = result.optJSONArray("removed")?.length() ?: 0
                                        notice = vm.tr("Ryddet $removed agent(er).", "Cleaned $removed agent(s).")
                                        loadAll()
                                    }
                                    .onFailure { notice = it.message ?: "Feilet" }
                                busy = ""
                            }
                        },
                        enabled = busy.isBlank(),
                    ) { Text(vm.tr("Rydd opp", "Clean up"), fontSize = 12.sp) }
                }
                if (notice.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(notice, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            val firewallCheck = doctor?.optJSONArray("checks")?.let { array ->
                (0 until array.length()).mapNotNull { array.optJSONObject(it) }
                    .firstOrNull { it.optString("id") == "firewall" }
            }
            if (firewallCheck?.optBoolean("ok") == false) {
                OutlinedButton(
                    onClick = {
                        busy = "firewall"
                        scope.launch {
                            runCatching {
                                vm.bridge.post("/api/firewall/allow", org.json.JSONObject().put("confirm", true))
                            }.onSuccess { notice = vm.tr("Windows la til brannmurregelen.", "Windows added the firewall rule.") }
                                .onFailure { notice = it.message ?: vm.tr("Kunne ikke legge til regelen.", "Could not add the rule.") }
                            runCatching { vm.bridge.get("/api/doctor") }.onSuccess { doctor = it }
                            busy = ""
                        }
                    },
                    enabled = busy.isBlank(),
                ) { Text(vm.tr("Åpne brannmuren", "Open the firewall"), fontSize = 12.sp) }
            }

            // -------------------------------------------------------------- doctor
            Section(vm.tr("DOCTOR", "DOCTOR")) {
                val checks = doctor?.optJSONArray("checks")
                if (checks == null) {
                    Text(vm.tr("Sjekker …", "Checking …"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    for (index in 0 until checks.length()) {
                        val check = checks.optJSONObject(index) ?: continue
                        CheckRow(
                            ok = check.optBoolean("ok"),
                            label = check.optString("label"),
                            detail = check.optString("detail"),
                            hint = check.optString("hint"),
                        )
                    }
                }
            }

            // ------------------------------------------------------------- modeller
            Section(vm.tr("MODELLER OG VRAM", "MODELS AND VRAM")) {
                val list = servers?.optJSONArray("servers")
                if (list == null) {
                    Text(vm.tr("Henter …", "Loading …"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    for (index in 0 until list.length()) {
                        val server = list.optJSONObject(index) ?: continue
                        ServerBlock(vm, server, busy) { action ->
                            scope.launch {
                                busy = server.optString("id")
                                val route = when (action) {
                                    "start" -> "/api/local/servers/start"
                                    "stop" -> "/api/local/servers/stop"
                                    "restart" -> "/api/local/servers/restart"
                                    else -> "/api/local/models/unload"
                                }
                                runCatching { vm.bridge.post(route, JSONObject().put("id", server.optString("id"))) }
                                    .onSuccess {
                                        notice = when (action) {
                                            "unload" -> vm.tr("Modellen er lastet ut.", "The model is unloaded.")
                                            "restart" -> vm.tr("Serveren er startet på nytt.", "The server restarted.")
                                            "stop" -> vm.tr("Serveren er stoppet.", "The server stopped.")
                                            else -> vm.tr("Serveren er startet.", "The server started.")
                                        }
                                        busy = ""
                                        loadServers(); loadAll()
                                    }
                                    .onFailure { notice = it.message ?: "Feilet" }
                                busy = ""
                            }
                        }
                    }
                }
            }

            // ----------------------------------------------------------------- logg
            Section(vm.tr("LOGG", "LOG")) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("bridge.log", logSource == "bridge") { logSource = "bridge" }
                    Chip("stderr", logSource == "stderr") { logSource = "stderr" }
                }
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip(vm.tr("Alle", "All"), logLevel == "") { logLevel = "" }
                    Chip("INFO", logLevel == "INFO") { logLevel = "INFO" }
                    Chip("WARN", logLevel == "WARN") { logLevel = "WARN" }
                    Chip("ERROR", logLevel == "ERROR") { logLevel = "ERROR" }
                }
                Spacer(Modifier.height(6.dp))
                val error = logs?.optString("error").orEmpty()
                val lines = logs?.optJSONArray("lines")
                val text = buildString {
                    if (lines != null) for (index in 0 until lines.length()) appendLine(lines.optString(index))
                }
                if (error.isNotBlank()) {
                    Text(error, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                } else {
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 90.dp, max = 220.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                            .padding(10.dp)
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState()),
                    ) {
                        Text(
                            text.ifBlank { vm.tr("(tom)", "(empty)") },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { clipboard.setText(AnnotatedString(text)) }) {
                            Text(vm.tr("Kopier loggen", "Copy the log"), fontSize = 12.sp)
                        }
                        TextButton(
                            onClick = {
                                scope.launch {
                                    runCatching { vm.bridge.get("/api/diagnostics/bundle") }
                                        .onSuccess { bundle ->
                                            val file = File(context.filesDir, "omp-diagnostics-" + System.currentTimeMillis() + ".json")
                                            file.writeText(bundle.toString(2))
                                            notice = vm.tr("Lagret: ${file.absolutePath}", "Saved: ${file.absolutePath}")
                                        }
                                        .onFailure { notice = it.message ?: "Feilet" }
                                }
                            },
                        ) { Text(vm.tr("Lagre pakke", "Save bundle"), fontSize = 12.sp) }
                    }
                }
            }

            // ----------------------------------------------------------------- disk
            Section(vm.tr("DISK", "DISK")) {
                val items = disk?.optJSONArray("items")
                if (items != null) {
                    for (index in 0 until items.length()) {
                        val item = items.optJSONObject(index) ?: continue
                        Line(item.optString("label"), humanBytes(item.optLong("bytes")) + if (item.optBoolean("truncated")) " +" else "")
                    }
                    val free = disk?.optLong("freeBytes") ?: 0
                    if (free > 0) Line(vm.tr("Ledig", "Free"), humanBytes(free))
                }
            }

            // ----------------------------------------------------------- oppdatering
            Section(vm.tr("OPPDATERING", "UPDATES")) {
                val tag = update?.optString("tag").orEmpty()
                if (tag.isBlank()) {
                    Text(
                        if (update?.optBoolean("offline") == true) vm.tr("Fikk ikke kontakt med GitHub.", "Could not reach GitHub.")
                        else vm.tr("Sjekker …", "Checking …"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Line(vm.tr("Siste utgivelse", "Latest release"), tag)
                    Line(vm.tr("Android", "Android"), update?.optString("apk").orEmpty().ifBlank { vm.tr("ukjent", "unknown") })
                }
                TextButton(onClick = { scope.launch { runCatching { vm.bridge.get("/api/update/check") }.onSuccess { update = it } } }) {
                    Text(vm.tr("Sjekk igjen", "Check again"), fontSize = 12.sp)
                }
            }

            // ------------------------------------------------------------- nettverk
            Section(vm.tr("NETTVERK OG PARING", "NETWORK AND PAIRING")) {
                if (network == null) {
                    Text(vm.tr("Henter …", "Loading …"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Line(vm.tr("Maskin", "Machine"), network?.optString("hostname").orEmpty())
                    val hosts = network?.optJSONArray("hosts")
                    Line(
                        vm.tr("Adresser", "Addresses"),
                        if (hosts == null) "" else (0 until hosts.length()).joinToString(", ") { hosts.optString(it) },
                    )
                    Line(vm.tr("TLS", "TLS"), if (network?.optBoolean("tls") == true) vm.tr("på", "on") else vm.tr("av", "off"))
                    val payload = network?.optString("securePayload").orEmpty().ifBlank { network?.optString("payload").orEmpty() }
                    if (payload.isNotBlank()) {
                        TextButton(onClick = { clipboard.setText(AnnotatedString(payload)) }) {
                            Text(vm.tr("Kopier paringslenke", "Copy pairing link"), fontSize = 12.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmRestart) {
        AlertDialog(
            onDismissRequest = { confirmRestart = false },
            title = { Text(vm.tr("Starte bridgen på nytt?", "Restart the bridge?")) },
            text = {
                Text(
                    vm.tr(
                        "Aktive svar avbrytes, og appen mister forbindelsen i noen sekunder mens bridgen starter på nytt.",
                        "Active answers are cancelled and the app loses the connection for a few seconds while the bridge restarts.",
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestart = false
                    scope.launch {
                        busy = "restart"
                        notice = vm.tr("Starter på nytt …", "Restarting …")
                        runCatching { vm.bridge.post("/api/bridge/restart", JSONObject().put("reason", "settings")) }
                            .onSuccess { notice = vm.tr("Bridgen restarter. Kommer tilbake om noen sekunder.", "The bridge is restarting. Back in a few seconds.") }
                            .onFailure { notice = it.message ?: "Feilet" }
                        busy = ""
                    }
                }) { Text(vm.tr("Start på nytt", "Restart")) }
            },
            dismissButton = { TextButton(onClick = { confirmRestart = false }) { Text(vm.tr("Avbryt", "Cancel")) } },
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        HorizontalDivider(Modifier.padding(bottom = 8.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
        content()
    }
}

@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, maxLines = 1, modifier = Modifier.width(130.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun CheckRow(ok: Boolean, label: String, detail: String, hint: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(16.dp).clip(RoundedCornerShape(4.dp))
                .background(if (ok) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.error.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            if (ok) Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(12.dp))
            else Text("!", color = MaterialTheme.colorScheme.error, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            if (detail.isNotBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!ok && hint.isNotBlank()) {
                Text(hint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun ServerBlock(vm: AppViewModel, server: JSONObject, busy: String, onAction: (String) -> Unit) {
    val id = server.optString("id")
    val running = server.optBoolean("running")
    val loaded = server.optBoolean("loaded")
    val service = server.optBoolean("service")
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(8.dp).clip(RoundedCornerShape(4.dp))
                    .background(if (running) vm.theme.add else MaterialTheme.colorScheme.onSurfaceVariant),
            )
            Spacer(Modifier.width(8.dp))
            Text(server.optString("label").ifBlank { id }, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(8.dp))
            Text(
                server.optString("engine") + " · :" + server.optInt("port"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Text(
                when {
                    loaded -> vm.tr("i VRAM", "in VRAM")
                    running -> vm.tr("kjører", "running")
                    else -> vm.tr("stoppet", "stopped")
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (loaded) vm.theme.brand else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val disabled = busy.isNotBlank()
            if (loaded) OutlinedButton(onClick = { onAction("unload") }, enabled = !disabled) { Text(vm.tr("Last ut", "Unload"), fontSize = 11.sp) }
            if (!service) {
                OutlinedButton(onClick = { onAction(if (running) "stop" else "start") }, enabled = !disabled) {
                    Text(if (running) vm.tr("Stopp", "Stop") else vm.tr("Start", "Start"), fontSize = 11.sp)
                }
                OutlinedButton(onClick = { onAction("restart") }, enabled = !disabled) { Text(vm.tr("Start på nytt", "Restart"), fontSize = 11.sp) }
            }
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(999.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun uptimeText(seconds: Int): String {
    if (seconds <= 0) return "nå nettopp"
    val minutes = seconds / 60
    val hours = minutes / 60
    return when {
        seconds < 60 -> "$seconds s"
        minutes < 60 -> "$minutes min"
        else -> "$hours t ${minutes % 60} min"
    }
}

private fun humanBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> String.format("%.1f GB", bytes / 1073741824.0)
    bytes >= 1024 * 1024 -> String.format("%.0f MB", bytes / 1048576.0)
    bytes >= 1024 -> String.format("%.0f kB", bytes / 1024.0)
    else -> "$bytes B"
}
