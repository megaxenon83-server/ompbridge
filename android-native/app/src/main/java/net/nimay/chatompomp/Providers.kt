package net.nimay.chatompomp

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/**
 * Leverandører og modeller på Android — samme flyt som Desktop:
 * velg leverandør, lim inn nøkkelen, hent modellene, velg modell.
 * Modellene som ligger på PC-en kan lastes ned og slettes herfra.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProvidersScreen(vm: AppViewModel, onBack: () -> Unit) {
    LaunchedEffect(Unit) {
        vm.loadProviderCatalog()
        vm.loadInstalledModels()
    }
    var editing by remember { mutableStateOf("") }
    var keyText by remember { mutableStateOf("") }
    var baseText by remember { mutableStateOf("") }
    var modelText by remember { mutableStateOf("") }
    var showPull by remember { mutableStateOf(false) }
    var deleteModel by remember { mutableStateOf<String?>(null) }
    var chat by remember { mutableStateOf(listOf<Pair<Boolean, String>>()) }
    var chatInput by remember { mutableStateOf("") }
    var chatBusy by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf(listOf<Pair<String, Boolean>>()) }
    var searchBusy by remember { mutableStateOf(false) }
    var searchStatus by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { ToolBar(t("Modeller og nøkler", "Models and keys"), onBack) },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
        ) {
            item {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        .padding(12.dp),
                ) {
                    Text(
                        t("MODELLASSISTENT", "MODEL ASSISTANT"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    for ((fromUser, line) in chat.takeLast(6)) {
                        Text(
                            (if (fromUser) "Du: " else "Assistent: ") + line,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (fromUser) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = chatInput,
                            onValueChange = { chatInput = it },
                            singleLine = true,
                            placeholder = { Text(t("Spør om modeller …", "Ask about models …")) },
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(
                            enabled = !chatBusy && chatInput.isNotBlank(),
                            onClick = {
                                val text = chatInput.trim()
                                chatInput = ""
                                chat = chat + (true to text)
                                chatBusy = true
                                scope.launch {
                                    runCatching {
                                        val arr = org.json.JSONArray()
                                        for ((fromUser, line) in chat) {
                                            arr.put(org.json.JSONObject().apply {
                                                put("role", if (fromUser) "user" else "assistant")
                                                put("content", line)
                                            })
                                        }
                                        val data = vm.bridge.post("/api/assistant/chat", org.json.JSONObject().put("messages", arr))
                                        chat = chat + (false to data.optString("reply"))
                                    }.onFailure { chat = chat + (false to (it.message ?: "Feil")) }
                                    chatBusy = false
                                }
                            },
                        ) { Text(t("Send", "Send")) }
                    }
                }
            }
            item {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        .padding(12.dp),
                ) {
                    Text(
                        t("SØK ETTER MODELL", "SEARCH MODELS"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            placeholder = { Text(t("f.eks. qwen coder", "e.g. qwen coder")) },
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(
                            enabled = !searchBusy && searchQuery.isNotBlank(),
                            onClick = {
                                searchBusy = true
                                searchStatus = "Søker …"
                                scope.launch {
                                    runCatching {
                                        val data = vm.bridge.get("/api/models/search", mapOf("q" to searchQuery))
                                        val array = data.optJSONArray("results")
                                        val list = mutableListOf<Pair<String, Boolean>>()
                                        if (array != null) for (i in 0 until minOf(5, array.length())) {
                                            val item = array.optJSONObject(i) ?: continue
                                            list += item.optString("name") to item.optBoolean("installable")
                                        }
                                        searchResults = list
                                        searchStatus = if (list.isEmpty()) "Ingen treff" else "${list.size} treff"
                                    }.onFailure {
                                        searchResults = emptyList()
                                        searchStatus = it.message ?: "Søket feilet"
                                    }
                                    searchBusy = false
                                }
                            },
                        ) { Text(t("Søk", "Search")) }
                    }
                    if (searchStatus.isNotBlank()) {
                        Text(searchStatus, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    for ((name, installable) in searchResults) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)) {
                            Text(
                                name,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                            )
                            Text(
                                if (installable) t("Last ned", "Download") else t("Server", "Server"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable {
                                    if (installable) vm.pullModel(name)
                                }.padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
            item { SectionLabel(t("LEVERANDØRER", "PROVIDERS")) }
            if (vm.providerCatalog.isEmpty()) {
                item { Muted(t("Henter leverandører …", "Loading providers …")) }
            }
            items(vm.providerCatalog, key = { "provider:" + it.optString("id") }) { provider ->
                val id = provider.optString("id")
                val open = editing == id
                val configured = provider.optBoolean("configured")
                val keyless = provider.optBoolean("keyless")
                Column(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (open) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            else Color.Transparent,
                        )
                        .clickable {
                            if (open) {
                                editing = ""
                                vm.clearProviderModels()
                            } else {
                                editing = id
                                keyText = ""
                                baseText = provider.optString("baseUrl")
                                modelText = provider.optString("model")
                                vm.clearProviderModels()
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            provider.optString("name").ifBlank { id },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            when {
                                keyless -> t("lokal", "local")
                                configured -> t("konfigurert", "configured")
                                else -> t("ikke konfigurert", "not configured")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (configured || keyless) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.weight(1f))
                        if (provider.optString("model").isNotBlank()) {
                            Text(
                                provider.optString("model"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                    if (open) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = keyText,
                            onValueChange = { keyText = it },
                            label = { Text(t("API-nøkkel", "API key")) },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = baseText,
                            onValueChange = { baseText = it },
                            label = { Text(t("Base-URL", "Base URL")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        )
                        OutlinedTextField(
                            value = modelText,
                            onValueChange = { modelText = it },
                            label = { Text(t("Modell", "Model")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { vm.saveProvider(id, keyText, baseText, modelText) }) {
                                Text(t("Lagre", "Save"))
                            }
                            TextButton(onClick = { vm.fetchProviderModels(id) }) {
                                Text(t("Hent modeller", "Fetch models"))
                            }
                            if (vm.providerBusy) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                            }
                        }
                        if (vm.providerStatus.isNotBlank()) {
                            Muted(vm.providerStatus)
                        }
                        if (vm.providerModels.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(vm.providerModels) { model ->
                                    TextButton(
                                        onClick = {
                                            modelText = model
                                            vm.saveProvider(id, keyText, baseText, model)
                                        },
                                    ) {
                                        Text(
                                            model,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (model == modelText) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item { HorizontalDivider(Modifier.padding(vertical = 12.dp)) }
            item { SectionLabel(t("MODELLER PÅ DENNE PC-EN", "MODELS ON THIS PC")) }
            if (vm.installedModels.isEmpty()) {
                item { Muted(t("Ingen lokale modeller funnet.", "No local models found.")) }
            }
            items(vm.installedModels, key = { "model:" + it.optString("name") }) { model ->
                val name = model.optString("name")
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(name, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            listOf(model.optString("engine"), humanBytes(model.optLong("size")))
                                .filter { it.isNotBlank() && it != "0 B" }
                                .joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { deleteModel = name }) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = t("Slett", "Delete"),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            item {
                TextButton(onClick = { showPull = true }) {
                    Text(t("+ Last ned modell", "+ Download model"))
                }
            }
            if (vm.modelPullBusy || vm.modelPullText.isNotBlank()) {
                item {
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (vm.modelPullBusy) {
                                CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(
                                vm.modelPullText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (vm.modelPullPercent in 0..100) {
                            Box(
                                Modifier.fillMaxWidth().padding(top = 6.dp).height(3.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            ) {
                                Box(
                                    Modifier.fillMaxWidth(vm.modelPullPercent / 100f).height(3.dp)
                                        .background(MaterialTheme.colorScheme.primary),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPull) {
        var name by remember { mutableStateOf(vm.lastPullModel()) }
        AlertDialog(
            onDismissRequest = { showPull = false },
            title = { Text(t("Last ned modell", "Download model")) },
            text = {
                Column {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(t("Modellnavn", "Model name")) },
                        placeholder = { Text("qwen2.5:7b") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Muted(t("Lastes ned på PC-en via Ollama.", "Downloaded on the PC through Ollama."))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.pullModel(name)
                        showPull = false
                    },
                    enabled = name.isNotBlank(),
                ) { Text(t("Last ned", "Download")) }
            },
            dismissButton = {
                TextButton(onClick = { showPull = false }) { Text(t("Avbryt", "Cancel")) }
            },
        )
    }

    deleteModel?.let { name ->
        AlertDialog(
            onDismissRequest = { deleteModel = null },
            title = { Text(t("Slette modellen?", "Delete the model?")) },
            text = { Text(name) },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteInstalledModel(name)
                    deleteModel = null
                }) { Text(t("Slett", "Delete"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteModel = null }) { Text(t("Avbryt", "Cancel")) }
            },
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(bottom = 6.dp, top = 2.dp),
    )
}

@Composable
private fun Muted(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

private fun humanBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> String.format(java.util.Locale.US, "%.0f MB", bytes / (1024.0 * 1024))
    bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f kB", bytes / 1024.0)
    else -> "$bytes B"
}
