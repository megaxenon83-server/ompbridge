package net.nimay.chatompomp.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File

/**
 * Settings → Drift. Everything needed to see what the bridge is doing and to get
 * out of a bad state without a terminal: restart the bridge, stop all work,
 * inspect VRAM and model servers, read the log, run the doctor checks, save a
 * diagnostics bundle, check for updates and see the network/pairing details.
 */
@Composable
fun DiagnosticsDialog(vm: ChatViewModel, onClose: () -> Unit) {
    val theme = vm.theme
    val lang = vm.lang
    // t() is @Composable; coroutines and button callbacks need a plain helper.
    fun tr(nb: String, en: String): String = if (lang == AppLang.EN) en else nb
    val scope = rememberCoroutineScope()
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

    fun copy(text: String, label: String) {
        runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
            .onSuccess { notice = tr("Kopiert til utklippstavlen: $label", "Copied to clipboard: $label") }
            .onFailure { notice = it.message ?: "Kunne ikke kopiere" }
    }

    Dialog(onDismissRequest = onClose) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.width(640.dp),
        ) {
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Drift", "Operations"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            tr("Status, logger, modeller og opprydding – uten terminal.",
                                "Status, logs, models and cleanup — without a terminal."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Box(
                        Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).clickable { onClose() },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, contentDescription = tr("Lukk", "Close"), tint = theme.muted, modifier = Modifier.size(16.dp)) }
                }
                Spacer(Modifier.height(12.dp))

                Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
                    // ---------------------------------------------------------- status
                    DiagSection(tr("STATUS", "STATUS"), theme) {
                        val checks = doctor?.optJSONArray("checks")
                        val bridge = vm.bridgeVersion.ifBlank { "?" }
                        DiagLine(tr("Bridge", "Bridge"), "$bridge · ${uptimeText(doctor?.optInt("uptimeSeconds") ?: 0)}", theme)
                        DiagLine(tr("Porter", "Ports"), vm.prefs.string("origin").ifBlank { "?" }, theme)
                        DiagLine(tr("OMP", "OMP"), if (vm.ompMissing) tr("mangler", "missing") else tr("funnet", "found"), theme)
                        if (checks != null) {
                            var failed = 0
                            for (index in 0 until checks.length()) {
                                val check = checks.optJSONObject(index) ?: continue
                                if (!check.optBoolean("ok")) failed += 1
                            }
                            DiagLine(tr("Doctor", "Doctor"),
                                if (failed == 0) tr("alle ${checks.length()} sjekker OK", "all ${checks.length()} checks OK")
                                else tr("$failed av ${checks.length()} feiler", "$failed of ${checks.length()} fail"), theme)
                        }
                    }

                    // --------------------------------------------------------- actions
                    DiagSection(tr("HANDLINGER", "ACTIONS"), theme) {
                        val firewallOk = doctor?.optJSONArray("checks")?.let { array ->
                            (0 until array.length()).mapNotNull { array.optJSONObject(it) }
                                .firstOrNull { it.optString("id") == "firewall" }
                        }?.optBoolean("ok") ?: true
                        if (!firewallOk) {
                            OutlinedButton(
                                onClick = {
                                    busy = "firewall"
                                    scope.launch {
                                        runCatching { vm.bridge.post("/api/firewall/allow", JSONObject().put("confirm", true)) }
                                            .onSuccess { notice = tr("Windows la til brannmurregelen.", "Windows added the firewall rule.") }
                                            .onFailure { notice = it.message ?: tr("Kunne ikke legge til regelen.", "Could not add the rule.") }
                                        runCatching { vm.bridge.get("/api/doctor") }.onSuccess { doctor = it }
                                        busy = ""
                                    }
                                },
                                enabled = busy.isBlank(),
                            ) { Text(tr("Åpne brannmuren", "Open the firewall"), fontSize = 12.5.sp) }
                            Spacer(Modifier.height(6.dp))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { confirmRestart = true }, enabled = busy.isBlank()) {
                                Text(tr("Start bridgen på nytt", "Restart bridge"), fontSize = 12.5.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        busy = "stop-all"
                                        runCatching { vm.bridge.post("/api/maintenance/stop-all") }
                                            .onSuccess { notice = tr("Alle kjøringer er stoppet.", "All turns stopped.") }
                                            .onFailure { notice = it.message ?: "Feilet" }
                                        busy = ""
                                    }
                                },
                                enabled = busy.isBlank(),
                            ) { Text(tr("Stopp alle kjøringer", "Stop all turns"), fontSize = 12.5.sp) }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        busy = "cleanup"
                                        runCatching { vm.bridge.post("/api/maintenance/cleanup") }
                                            .onSuccess { result ->
                                                val removed = result.optJSONArray("removed")?.length() ?: 0
                                                notice = tr("Ryddet $removed foreldreløse agent(er).", "Cleaned $removed orphan agent(s).")
                                                loadAll()
                                            }
                                            .onFailure { notice = it.message ?: "Feilet" }
                                        busy = ""
                                    }
                                },
                                enabled = busy.isBlank(),
                            ) { Text(tr("Rydd opp", "Clean up"), fontSize = 12.5.sp) }
                        }
                        if (notice.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(notice, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    // ----------------------------------------------------------- doctor
                    DiagSection(tr("DOCTOR", "DOCTOR"), theme) {
                        val checks = doctor?.optJSONArray("checks")
                        if (checks == null) {
                            Text(tr("Sjekker …", "Checking …"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            for (index in 0 until checks.length()) {
                                val check = checks.optJSONObject(index) ?: continue
                                DiagCheckRow(
                                    ok = check.optBoolean("ok"),
                                    label = check.optString("label"),
                                    detail = check.optString("detail"),
                                    hint = check.optString("hint"),
                                    theme = theme,
                                )
                            }
                        }
                    }

                    // ---------------------------------------------------------- servers
                    DiagSection(tr("MODELLER OG VRAM", "MODELS AND VRAM"), theme) {
                        val list = servers?.optJSONArray("servers")
                        if (list == null) {
                            Text(tr("Henter …", "Loading …"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            for (index in 0 until list.length()) {
                                val server = list.optJSONObject(index) ?: continue
                                ServerRow(vm, server, theme, busy) { action ->
                                    scope.launch {
                                        busy = server.optString("id")
                                        val body = JSONObject().put("id", server.optString("id"))
                                        val route = when (action) {
                                            "start" -> "/api/local/servers/start"
                                            "stop" -> "/api/local/servers/stop"
                                            "restart" -> "/api/local/servers/restart"
                                            else -> "/api/local/models/unload"
                                        }
                                        runCatching { vm.bridge.post(route, body) }
                                            .onSuccess {
                                                notice = when (action) {
                                                    "unload" -> tr("Modellen er lastet ut.", "The model is unloaded.")
                                                    "restart" -> tr("Serveren er startet på nytt.", "The server restarted.")
                                                    "stop" -> tr("Serveren er stoppet.", "The server stopped.")
                                                    else -> tr("Serveren er startet.", "The server started.")
                                                }
                                                busy = ""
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

                    // ------------------------------------------------------------- logg
                    DiagSection(tr("LOGG", "LOG"), theme) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            listOf("bridge" to "bridge.log", "stderr" to "stderr").forEach { (id, label) ->
                                DiagChip(label, logSource == id, theme) { logSource = id }
                            }
                            Spacer(Modifier.width(8.dp))
                            listOf("" to tr("Alle", "All"), "INFO" to "INFO", "WARN" to "WARN", "ERROR" to "ERROR").forEach { (id, label) ->
                                DiagChip(label, logLevel == id, theme) { logLevel = id }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        val lines = logs?.optJSONArray("lines")
                        val error = logs?.optString("error").orEmpty()
                        if (error.isNotBlank()) {
                            Text(error, style = MaterialTheme.typography.labelSmall, color = theme.danger)
                        } else {
                            val text = buildString {
                                if (lines != null) for (index in 0 until lines.length()) appendLine(lines.optString(index))
                            }
                            Box(
                                Modifier.fillMaxWidth().heightIn(min = 80.dp, max = 200.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(theme.sidebar)
                                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                                    .padding(10.dp)
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                Text(
                                    text.ifBlank { tr("(tom)", "(empty)") },
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    lineHeight = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { copy(text, "logg") }) { Text(tr("Kopier loggen", "Copy the log"), fontSize = 12.sp) }
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            busy = "bundle"
                                            runCatching { vm.bridge.get("/api/diagnostics/bundle") }
                                                .onSuccess { bundle ->
                                                    val dir = File(System.getenv("USERPROFILE") ?: ".", "Downloads").apply { mkdirs() }
                                                    val file = File(dir, "omp-diagnostics-" + System.currentTimeMillis() + ".json")
                                                    file.writeText(bundle.toString(2), Charsets.UTF_8)
                                                    notice = tr("Diagnostikk-pakke lagret: ${file.absolutePath}", "Diagnostics bundle saved: ${file.absolutePath}")
                                                }
                                                .onFailure { notice = it.message ?: "Feilet" }
                                            busy = ""
                                        }
                                    },
                                    enabled = busy.isBlank(),
                                ) { Text(tr("Lagre diagnostikk-pakke", "Save diagnostics bundle"), fontSize = 12.sp) }
                            }
                        }
                    }

                    // ------------------------------------------------------------- disk
                    DiagSection(tr("DISK", "DISK"), theme) {
                        val items = disk?.optJSONArray("items")
                        if (items != null) {
                            for (index in 0 until items.length()) {
                                val item = items.optJSONObject(index) ?: continue
                                val bytes = item.optLong("bytes")
                                val suffix = if (item.optBoolean("truncated")) " +" else ""
                                DiagLine(item.optString("label"), humanBytes(bytes) + suffix, theme)
                            }
                            val free = disk?.optLong("freeBytes") ?: 0
                            if (free > 0) DiagLine(tr("Ledig", "Free"), humanBytes(free), theme)
                        }
                    }

                    // ------------------------------------------------------- oppdatering
                    DiagSection(tr("OPPDATERING", "UPDATES"), theme) {
                        val tag = update?.optString("tag").orEmpty()
                        if (tag.isBlank()) {
                            Text(
                                if (update?.optBoolean("offline") == true) tr("Fikk ikke kontakt med GitHub.", "Could not reach GitHub.")
                                else tr("Sjekker …", "Checking …"),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            DiagLine(tr("Siste utgivelse", "Latest release"), tag, theme)
                            DiagLine(tr("Du kjører", "You run"), "2.19.0", theme)
                            DiagLine(tr("Android", "Android"), update?.optString("apk").orEmpty().ifBlank { tr("ukjent", "unknown") }, theme)
                        }
                        Spacer(Modifier.height(4.dp))
                        TextButton(onClick = { scope.launch { runCatching { vm.bridge.get("/api/update/check") }.onSuccess { update = it } } }) {
                            Text(tr("Sjekk igjen", "Check again"), fontSize = 12.sp)
                        }
                    }

                    // --------------------------------------------------------- nettverk
                    DiagSection(tr("NETTVERK OG PARING", "NETWORK AND PAIRING"), theme) {
                        if (network == null) {
                            Text(tr("Henter …", "Loading …"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            DiagLine(tr("Maskin", "Machine"), network?.optString("hostname").orEmpty(), theme)
                            DiagLine(tr("Adresser", "Addresses"),
                                (0 until (network?.optJSONArray("hosts")?.length() ?: 0)).joinToString(", ") {
                                    network?.optJSONArray("hosts")?.optString(it).orEmpty()
                                }, theme)
                            DiagLine(tr("TLS", "TLS"), if (network?.optBoolean("tls") == true) tr("på", "on") else tr("av", "off"), theme)
                            val payload = network?.optString("securePayload").orEmpty().ifBlank { network?.optString("payload").orEmpty() }
                            if (payload.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { copy(payload, tr("paringslenke", "pairing link")) }) {
                                        Text(tr("Kopier paringslenke", "Copy pairing link"), fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClose) { Text(tr("Lukk", "Close")) }
                }
            }
        }
    }

    if (confirmRestart) {
        Dialog(onDismissRequest = { confirmRestart = false }) {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
                Column(Modifier.padding(20.dp).width(360.dp)) {
                    Text(tr("Starte bridgen på nytt?", "Restart the bridge?"), fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        tr("Aktive svar avbrytes, og appene mister forbindelsen i noen sekunder mens bridgen starter på nytt.",
                            "Active answers are cancelled and the apps lose the connection for a few seconds while the bridge restarts."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { confirmRestart = false }) { Text(tr("Avbryt", "Cancel")) }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = {
                            confirmRestart = false
                            scope.launch {
                                busy = "restart"
                                notice = tr("Starter på nytt …", "Restarting …")
                                runCatching { vm.bridge.post("/api/bridge/restart", JSONObject().put("reason", "settings")) }
                                    .onSuccess { notice = tr("Bridgen restarter. Kommer tilbake om noen sekunder.", "The bridge is restarting. Back in a few seconds.") }
                                    .onFailure { notice = it.message ?: "Feilet" }
                                busy = ""
                            }
                        }) { Text(tr("Start på nytt", "Restart")) }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagSection(title: String, theme: ThemeSpec, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.labelSmall,
            color = theme.muted,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        HorizontalDivider(Modifier.padding(bottom = 8.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
        content()
    }
}

@Composable
private fun DiagLine(label: String, value: String, theme: ThemeSpec) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, maxLines = 1, modifier = Modifier.width(140.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DiagCheckRow(ok: Boolean, label: String, detail: String, hint: String, theme: ThemeSpec) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(16.dp).clip(RoundedCornerShape(4.dp))
                .background(if (ok) theme.add.copy(alpha = 0.18f) else theme.danger.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            if (ok) Icon(Icons.Filled.Check, contentDescription = null, tint = theme.add, modifier = Modifier.size(12.dp))
            else Text("!", color = theme.danger, fontSize = 10.sp, fontWeight = FontWeight.Bold)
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
                Text(hint, style = MaterialTheme.typography.labelSmall, color = theme.danger.copy(alpha = 0.9f))
            }
        }
    }
}

@Composable
private fun ServerRow(vm: ChatViewModel, server: JSONObject, theme: ThemeSpec, busy: String, onAction: (String) -> Unit) {
    val id = server.optString("id")
    val running = server.optBoolean("running")
    val loaded = server.optBoolean("loaded")
    val service = server.optBoolean("service")
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(8.dp).clip(RoundedCornerShape(4.dp))
                    .background(if (running) theme.add else theme.muted.copy(alpha = 0.5f)),
            )
            Spacer(Modifier.width(8.dp))
            Text(server.optString("label").ifBlank { id }, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(8.dp))
            Text(
                server.optString("engine") + " · " + server.optString("modelId") + " · :" + server.optInt("port"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Text(
                when {
                    loaded -> t("lastet i VRAM", "loaded in VRAM")
                    running -> t("kjører", "running")
                    else -> t("stoppet", "stopped")
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (loaded) theme.brand else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val disabled = busy == id || busy.isNotBlank()
            if (loaded) {
                OutlinedButton(onClick = { onAction("unload") }, enabled = !disabled) { Text(t("Last ut", "Unload"), fontSize = 11.5.sp) }
            }
            if (!service) {
                OutlinedButton(onClick = { onAction(if (running) "stop" else "start") }, enabled = !disabled) {
                    Text(if (running) t("Stopp", "Stop") else t("Start", "Start"), fontSize = 11.5.sp)
                }
                OutlinedButton(onClick = { onAction("restart") }, enabled = !disabled) { Text(t("Start på nytt", "Restart"), fontSize = 11.5.sp) }
            }
        }
    }
}

@Composable
private fun DiagChip(label: String, selected: Boolean, theme: ThemeSpec, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(999.dp))
            .background(if (selected) theme.brand else MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) theme.onBrand else MaterialTheme.colorScheme.onSurface,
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
