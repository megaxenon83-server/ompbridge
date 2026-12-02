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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import org.json.JSONObject

/** A pill-shaped choice, exactly like the one in android-native. */
@Composable
fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            label,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/**
 * OMP asks for permission through the bridge (confirm / select / input /
 * questions). Same four shapes the Android app handles.
 */
@Composable
fun ApprovalDialog(vm: ChatViewModel, request: JSONObject) {
    val method = request.optString("method")
    val title = request.optString("title").ifBlank { t("OMP trenger godkjenning", "OMP needs approval") }
    val message = request.optString("message")
    val allowAlways = request.optBoolean("allowAlways")
    val options = request.optJSONArray("options")
    val questions = request.optJSONArray("questions")
    var input by remember(request) { mutableStateOf(request.optString("prefill")) }
    val answers = remember(request) { mutableStateMapOf<Int, String>() }

    AlertDialog(
        onDismissRequest = { vm.respondApproval(cancelled = true) },
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(title, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodyMedium)
                if (questions != null) {
                    for (index in 0 until questions.length()) {
                        val question = questions.optJSONObject(index)
                        val label = question?.optString("question").orEmpty()
                            .ifBlank { question?.optString("title").orEmpty() }
                            .ifBlank { questions.optString(index) }
                        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 10.dp))
                        OutlinedTextField(
                            value = answers[index].orEmpty(),
                            onValueChange = { answers[index] = it },
                            label = { Text(t("Svar", "Answer")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else if (method == "select" && options != null) {
                    for (index in 0 until options.length()) {
                        val option = options.optJSONObject(index)
                        val value = option?.optString("value") ?: options.optString(index)
                        val label = option?.optString("label").orEmpty().ifBlank { value }
                        TextButton(onClick = { vm.respondApproval(value = value) }) { Text(label) }
                    }
                } else if (method == "input") {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        label = { Text(t("Svar", "Answer")) },
                        singleLine = true,
                        modifier = Modifier.padding(top = 8.dp).fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            if (questions != null) {
                TextButton(onClick = {
                    val array = org.json.JSONArray()
                    for (index in 0 until questions.length()) {
                        val question = questions.optJSONObject(index)
                        val label = question?.optString("question").orEmpty()
                            .ifBlank { question?.optString("title").orEmpty() }
                            .ifBlank { questions.optString(index) }
                        array.put(JSONObject().apply {
                            put("question", label)
                            put("answer", answers[index].orEmpty())
                        })
                    }
                    vm.respondApproval(answers = array)
                }) { Text(t("Svar", "Answer")) }
            } else if (method != "select") {
                TextButton(onClick = {
                    if (method == "input") vm.respondApproval(value = input) else vm.respondApproval(confirmed = true)
                }) { Text(t("Tillat", "Allow")) }
            }
            if (allowAlways && questions == null) {
                TextButton(onClick = { vm.respondApproval(allowAlways = true) }) { Text(t("Tillat alltid", "Always allow")) }
            }
        },
        dismissButton = { TextButton(onClick = { vm.respondApproval(cancelled = true) }) { Text(t("Avbryt", "Cancel")) } },
    )
}

/** The theme picker: 13 palettes, same swatches and names as on Android. */
@Composable
fun ThemeDialog(vm: ChatViewModel, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.width(620.dp),
        ) {
            Column(Modifier.padding(20.dp)) {
                Text(t("Tema", "Theme"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    t("Velg et tema for hele appen.", "Pick a theme for the whole app."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(12.dp))
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    for (row in themes.chunked(3)) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (spec in row) {
                                ThemeCard(spec, spec.id == vm.themeId, Modifier.weight(1f)) {
                                    vm.selectTheme(spec.id)
                                    onClose()
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeCard(spec: ThemeSpec, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(spec.background)
            .border(if (selected) 2.dp else 1.dp, if (selected) spec.brand else spec.border, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(spec.brand))
            Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(spec.raised))
            Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(spec.surface))
        }
        Spacer(Modifier.height(6.dp))
        Text(spec.name, color = spec.ink, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

/** Model picker plus the reasoning levels that model supports. */
@Composable
fun ModelDialog(vm: ChatViewModel, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.width(520.dp),
        ) {
            Column(Modifier.padding(20.dp)) {
                Text(t("Velg modell", "Choose model"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                if (vm.models.isEmpty()) {
                    Text(
                        t("Henter modeller …", "Loading models …"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    for (model in vm.models) {
                        val current = model.name == vm.activeModelName
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { vm.chooseModel(model); onClose() }
                                .padding(vertical = 10.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(model.name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "${model.provider}/${model.id}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Box(Modifier.height(20.dp).width(22.dp), contentAlignment = Alignment.Center) {
                                if (current) {
                                    Icon(
                                        Icons.Filled.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                if (vm.thinkingLevels.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text(
                        "RESONNERING",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (level in vm.thinkingLevels) {
                            ChoiceChip(vm.thinkingLabel(level), vm.thinkingLevel == level) {
                                vm.selectThinkingLevel(level)
                            }
                        }
                    }
                } else if (vm.models.isNotEmpty()) {
                    Text(
                        t("Denne modellen har ikke resonneringsnivå.", "This model has no reasoning levels."),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            }
        }
    }
}

/** New chat: pick one of the bridge's project folders, or type a path. */
@Composable
fun NewChatDialog(vm: ChatViewModel, onClose: () -> Unit) {
    var manual by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onClose) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.width(560.dp),
        ) {
            Column(Modifier.padding(20.dp)) {
                Text(t("Ny samtale", "New chat"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    t("Velg prosjektmappen samtalen skal ligge i.", "Pick the project folder for the chat."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(10.dp))
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    if (vm.projects.isEmpty()) {
                        Text(
                            t("Fant ingen prosjekter i bridgen.", "The bridge listed no projects."),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    for (project in vm.projects) {
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { vm.newSession(project.path); onClose() }
                                .padding(vertical = 10.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(project.name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    project.path,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            Text(
                                "${project.sessionCount}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                OutlinedTextField(
                    value = manual,
                    onValueChange = { manual = it },
                    label = { Text(t("Mappe-sti", "Folder path")) },
                    placeholder = { Text("C:\\Prosjekter\\…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClose) { Text(t("Avbryt", "Cancel")) }
                    TextButton(
                        onClick = { vm.newSession(manual.trim()); onClose() },
                        enabled = manual.isNotBlank(),
                    ) { Text(t("Opprett", "Create")) }
                }
            }
        }
    }
}

/** Chat settings: language, theme, model and the bridge we are connected to. */
@Composable
fun SettingsDialog(vm: ChatViewModel, onClose: () -> Unit, onOpenTheme: () -> Unit, onOpenProviders: () -> Unit, onOpenModels: () -> Unit, onOpenQr: () -> Unit, onOpenLayout: () -> Unit, onOpenDiagnostics: () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.width(460.dp),
        ) {
            Column(Modifier.padding(20.dp)) {
                Text(t("Samtaleinnstillinger", "Chat settings"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(14.dp))
                Text(
                    "SPRÅK / LANGUAGE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceChip("Norsk", vm.lang == AppLang.NB) { vm.selectLang(AppLang.NB) }
                    ChoiceChip("English", vm.lang == AppLang.EN) { vm.selectLang(AppLang.EN) }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("RESONNERING / REASONING", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceChip(t("Lav", "Low"), vm.reasoningLevel == "low") { vm.chooseReasoning("low") }
                    ChoiceChip(t("Normal", "Normal"), vm.reasoningLevel == "normal") { vm.chooseReasoning("normal") }
                    ChoiceChip(t("Høy", "High"), vm.reasoningLevel == "high") { vm.chooseReasoning("high") }
                }
                Text(
                    t("Standard for Inkling 2 er Normal (1024 tokens).", "Default for Inkling 2 is Normal (1024 tokens)."),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onOpenTheme() }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t("Tema", "Theme"), modifier = Modifier.weight(1f))
                    Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(vm.theme.brand))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        vm.theme.name,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onOpenLayout() }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t("Layout", "Layout"), modifier = Modifier.weight(1f))
                    Text(
                        vm.sidebarLayout.title(vm.lang),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 4.dp))
                }
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onOpenDiagnostics() }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t("Drift og feilsøking", "Operations and diagnostics"), modifier = Modifier.weight(1f))
                    Text(
                        t("Logg, modeller, omstart", "Logs, models, restart"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 4.dp))
                }
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onOpenModels() }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t("Modellassistent (DeepSeek-agent)", "Model assistant (DeepSeek agent)"), modifier = Modifier.weight(1f))
                    Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onOpenQr() }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t("Koble til Android (QR)", "Connect Android (QR)"), modifier = Modifier.weight(1f))
                    Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onOpenModels() }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t("Modeller og nedlasting", "Models and downloads"), modifier = Modifier.weight(1f))
                    Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onOpenProviders() }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t("Leverandører og API-nøkler", "Providers and API keys"), modifier = Modifier.weight(1f))
                    Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { vm.loadModels() }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t("Modell", "Model"), modifier = Modifier.weight(1f))
                    Text(
                        vm.activeModelName.ifBlank { t("Ikke valgt", "Not set") },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                    )
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text(
                    t("PC-EN", "THE PC"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LaunchedEffect(Unit) { vm.loadServerSettings() }
                val settings = vm.serverSettings
                var ollama by remember(settings) { mutableStateOf(settings?.optString("ollamaUrl") ?: "") }
                var strata by remember(settings) { mutableStateOf(settings?.optString("strataUrl") ?: "") }
                var bridgePort by remember(settings) {
                    mutableStateOf(settings?.optInt("port", 0)?.takeIf { it > 0 }?.toString() ?: "")
                }
                var defaultProvider by remember(settings) {
                    mutableStateOf(settings?.optJSONObject("defaultModel")?.optString("provider") ?: "")
                }
                var defaultModelId by remember(settings) {
                    mutableStateOf(settings?.optJSONObject("defaultModel")?.optString("modelId") ?: "")
                }
                var modelMenu by remember { mutableStateOf(false) }
                Column(Modifier.heightIn(max = 210.dp).verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        value = ollama,
                        onValueChange = { ollama = it },
                        label = { Text(t("Ollama-adresse", "Ollama address")) },
                        placeholder = { Text("http://127.0.0.1:11434") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    )
                    OutlinedTextField(
                        value = strata,
                        onValueChange = { strata = it },
                        label = { Text(t("Strata-adresse", "Strata address")) },
                        placeholder = { Text("http://127.0.0.1:8080") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = bridgePort,
                            onValueChange = { bridgePort = it.filter { ch -> ch.isDigit() }.take(5) },
                            label = { Text(t("Bridge-port", "Bridge port")) },
                            singleLine = true,
                            modifier = Modifier.width(140.dp).padding(vertical = 3.dp),
                        )
                        Column(Modifier.weight(1f).padding(top = 3.dp)) {
                            Text(t("Standardmodell", "Default model"), style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Box {
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                        .clickable { if (vm.models.isEmpty()) vm.loadModels(); modelMenu = true }
                                        .padding(vertical = 8.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        defaultModelId.ifBlank { t("Ingen", "None") },
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text("▾", style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                DropdownMenu(expanded = modelMenu, onDismissRequest = { modelMenu = false }) {
                                    DropdownMenuItem(
                                        text = { Text(t("Ingen", "None")) },
                                        onClick = { defaultProvider = ""; defaultModelId = ""; modelMenu = false },
                                    )
                                    for (model in vm.models) {
                                        DropdownMenuItem(
                                            text = { Text(model.name.ifBlank { model.id }) },
                                            onClick = {
                                                defaultProvider = model.provider
                                                defaultModelId = model.id
                                                modelMenu = false
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Text(
                    t("Porten gjelder etter at OMP Bridge er startet på nytt på PC-en.",
                        "The port applies after OMP Bridge is restarted on the PC."),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (vm.serverSettingsError.isNotBlank() || vm.serverSettingsSaved.isNotBlank()) {
                    Text(
                        vm.serverSettingsError.ifBlank { vm.serverSettingsSaved },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (vm.serverSettingsError.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = {
                        vm.clearServerSettingsMessage()
                        vm.saveServerSettings(
                            ollamaUrl = ollama,
                            strataUrl = strata,
                            port = bridgePort,
                            defaultModel = if (defaultProvider.isNotBlank() && defaultModelId.isNotBlank())
                                defaultProvider to defaultModelId else null,
                        )
                    }) { Text(t("Lagre", "Save")) }
                    TextButton(onClick = { vm.loadServerSettings() }) { Text(t("Hent på nytt", "Reload")) }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text(
                    t("BRIDGE", "BRIDGE"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    vm.pairing?.origin.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    "v${vm.bridgeVersion.ifBlank { "?" }}" + " · " + t("token skjult", "token hidden"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { vm.forget(); onClose() }) { Text(t("Koble fra", "Disconnect")) }
                    TextButton(onClick = onClose) { Text(t("Lukk", "Close")) }
                }
            }
        }
    }
}

@Composable
fun RenameDialog(vm: ChatViewModel, session: SessionInfo, onClose: () -> Unit) {
    var name by remember(session.file) { mutableStateOf(session.title) }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(t("Endre navn", "Rename")) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(t("Navn", "Name")) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { vm.renameSession(session.file, name, session.cwd); onClose() }, enabled = name.isNotBlank()) {
                Text(t("Lagre", "Save"))
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(t("Avbryt", "Cancel")) } },
    )
}

@Composable
fun ArchiveDialog(vm: ChatViewModel, session: SessionInfo, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(t("Arkivere samtalen?", "Archive this chat?")) },
        text = {
            Text(
                t(
                    "«${session.title}» skjules fra listen, men blir liggende på PC-en.",
                    "\"${session.title}\" is hidden from the list but stays on the PC.",
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = { vm.archiveSession(session.file, true); onClose() }) { Text(t("Arkiver", "Archive")) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(t("Avbryt", "Cancel")) } },
    )
}


/**
 * Settings → Layout. Each option shows a miniature of the sidebar it produces,
 * the name and one sentence about when it is the better choice.
 */
@Composable
fun LayoutDialog(vm: ChatViewModel, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.width(520.dp),
        ) {
            Column(Modifier.padding(20.dp)) {
                Text(t("Layout", "Layout"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    t(
                        "Velg hvordan venstremenyen skal se ut. Valget lagres og gjelder fra neste gang appen åpnes.",
                        "Choose how the sidebar looks. The choice is saved and applies from the next launch.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SidebarLayout.entries.forEach { layout ->
                        LayoutOptionRow(
                            layout = layout,
                            selected = vm.sidebarLayout == layout,
                            theme = vm.theme,
                            lang = vm.lang,
                        ) { vm.chooseSidebarLayout(layout) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClose) { Text(t("Lukk", "Close")) }
                }
            }
        }
    }
}

@Composable
private fun LayoutOptionRow(layout: SidebarLayout, selected: Boolean, theme: ThemeSpec, lang: AppLang, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) theme.brand.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .border(
                width = 1.dp,
                color = if (selected) theme.brand.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LayoutMiniature(layout, theme)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(layout.title(lang), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(
                layout.hint(lang),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (selected) {
            Icon(Icons.Filled.Check, contentDescription = null, tint = theme.brand, modifier = Modifier.size(18.dp))
        }
    }
}

/** A 72×52 sketch of the layout: bars are rows, squares are project tiles. */
@Composable
private fun LayoutMiniature(layout: SidebarLayout, theme: ThemeSpec) {
    val line = theme.muted.copy(alpha = 0.45f)
    val strong = theme.muted.copy(alpha = 0.8f)
    @Composable fun bar(width: Float, color: androidx.compose.ui.graphics.Color = line, height: Int = 4) = Box(
        Modifier.fillMaxWidth(width).height(height.dp).clip(RoundedCornerShape(2.dp)).background(color),
    )
    Box(
        Modifier.width(72.dp).height(52.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(theme.sidebar)
            .border(1.dp, theme.border.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
            .padding(6.dp),
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            when (layout) {
                SidebarLayout.KLASSISK -> {
                    bar(1f, strong, 5)
                    bar(0.85f)
                    bar(0.7f)
                    bar(0.9f)
                    bar(0.6f)
                    bar(0.75f)
                }
                SidebarLayout.LISTE -> {
                    bar(1f, strong, 5)
                    bar(0.75f)
                    Spacer(Modifier.height(2.dp))
                    bar(0.95f)
                    bar(0.8f)
                    bar(0.9f)
                }
                SidebarLayout.PROSJEKT -> {
                    bar(1f, strong, 5)
                    bar(0.9f)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Box(Modifier.width(6.dp).height(4.dp).clip(RoundedCornerShape(1.dp)).background(line))
                        bar(0.7f)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Box(Modifier.width(6.dp).height(4.dp).clip(RoundedCornerShape(1.dp)).background(line))
                        bar(0.6f)
                    }
                    bar(0.85f)
                }
                SidebarLayout.ARBEIDSBENK -> {
                    bar(1f, strong, 5)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Box(Modifier.weight(1f).height(12.dp).clip(RoundedCornerShape(3.dp)).background(line))
                        Box(Modifier.weight(1f).height(12.dp).clip(RoundedCornerShape(3.dp)).background(line))
                    }
                    bar(0.95f)
                    bar(0.8f)
                }
            }
        }
    }
}

/** Deleting a chat moves it to the PC's trash folder; say so before doing it. */
@Composable
fun DeleteChatDialog(vm: ChatViewModel, session: SessionInfo, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(t("Slette samtalen?", "Delete this chat?")) },
        text = {
            Text(
                t(
                    "«${session.title}» flyttes til papirkurven på PC-en.",
                    "\"${session.title}\" is moved to the PC's trash folder.",
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = { vm.deleteSession(session.file); onClose() }) { Text(t("Slett", "Delete")) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(t("Avbryt", "Cancel")) } },
    )
}

/** Renaming a project only changes the label in the app, never the folder name. */
@Composable
fun RenameProjectDialog(vm: ChatViewModel, path: String, current: String, onClose: () -> Unit) {
    var name by remember(current) { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(t("Endre navnet på prosjektet", "Rename the project")) },
        text = {
            Column {
                androidx.compose.material3.OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(t("Navn", "Name")) },
                    singleLine = true,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    t("Mappen på PC-en beholder navnet sitt.", "The folder on the PC keeps its name."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.5.sp,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { vm.renameProject(path, name.trim()); onClose() },
                enabled = name.isNotBlank(),
            ) { Text(t("Lagre", "Save")) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(t("Avbryt", "Cancel")) } },
    )
}

/** Removing a project from the app must never delete the files. */
@Composable
fun RemoveProjectDialog(vm: ChatViewModel, path: String, name: String, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(t("Fjerne prosjektet?", "Remove the project?")) },
        text = {
            Text(
                t(
                    "«$name» forsvinner fra listen i appen. Mappen og filene på PC-en blir ikke rørt.",
                    "\"$name\" disappears from the app's list. The folder and files on the PC are left alone.",
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = { vm.removeProject(path); onClose() }) { Text(t("Fjern", "Remove")) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(t("Avbryt", "Cancel")) } },
    )
}
