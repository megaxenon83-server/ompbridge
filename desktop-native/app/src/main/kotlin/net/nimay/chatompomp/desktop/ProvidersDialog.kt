package net.nimay.chatompomp.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import org.json.JSONObject

private data class ProviderRow(
    val id: String,
    val name: String,
    val baseUrl: String,
    val model: String,
    val configured: Boolean,
    val keyless: Boolean,
    val sample: List<String>,
)

/**
 * The built-in provider catalog: pick a provider, paste a key, fetch its models.
 * Keys live in the bridge config only; this screen never shows them again.
 */
@Composable
fun ProvidersDialog(vm: ChatViewModel, onClose: () -> Unit) {
    val theme = vm.theme
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<ProviderRow>>(emptyList()) }
    var editing by remember { mutableStateOf("") }
    var keyText by remember { mutableStateOf("") }
    var baseText by remember { mutableStateOf("") }
    var modelText by remember { mutableStateOf("") }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun load() {
        scope.launch {
            runCatching {
                val data = vm.bridge.get("/api/providers")
                val array = data.optJSONArray("providers") ?: return@runCatching
                val list = mutableListOf<ProviderRow>()
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val sample = mutableListOf<String>()
                    item.optJSONArray("models")?.let { modelsArray ->
                        for (j in 0 until modelsArray.length()) sample += modelsArray.optString(j)
                    }
                    list += ProviderRow(
                        id = item.optString("id"),
                        name = item.optString("name"),
                        baseUrl = item.optString("baseUrl"),
                        model = item.optString("model"),
                        configured = item.optBoolean("configured"),
                        keyless = item.optBoolean("keyless"),
                        sample = sample,
                    )
                }
                rows = list
            }.onFailure { status = it.message ?: "Kunne ikke hente leverandører." }
        }
    }

    LaunchedEffect(Unit) { load() }

    fun save(provider: ProviderRow, key: String, base: String, model: String) {
        busy = true
        scope.launch {
            runCatching {
                vm.bridge.post("/api/providers/save", JSONObject().apply {
                    put("id", provider.id)
                    put("apiKey", key)
                    put("baseUrl", base)
                    put("model", model)
                })
                status = "Lagret"
                load()
            }.onFailure { status = it.message ?: "Kunne ikke lagre." }
            busy = false
        }
    }

    fun fetchModels(provider: ProviderRow) {
        busy = true
        status = "Henter modeller …"
        scope.launch {
            runCatching {
                val data = vm.bridge.post("/api/providers/models", JSONObject().put("id", provider.id))
                val array = data.optJSONArray("models")
                val list = mutableListOf<String>()
                if (array != null) for (i in 0 until array.length()) list += array.optString(i)
                models = list
                status = if (data.optBoolean("ok")) {
                    "${list.size} modeller funnet"
                } else {
                    data.optString("error").ifBlank { "Fant ingen modeller" }
                }
            }.onFailure { status = it.message ?: "Feil" }
            busy = false
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = theme.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, theme.border),
                modifier = Modifier.width(620.dp),
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text(t("Leverandører", "Providers"), color = theme.ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        t("Velg en leverandør og lim inn API-nøkkelen. Modellene hentes automatisk.",
                            "Pick a provider and paste the API key. Models are fetched for you."),
                        color = theme.muted, fontSize = 12.5.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                        items(rows, key = { it.id }) { provider ->
                            val open = editing == provider.id
                            Column(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                    .background(if (open) theme.raised else Color.Transparent)
                                    .clickable {
                                        editing = if (open) "" else provider.id
                                        keyText = ""
                                        baseText = provider.baseUrl
                                        modelText = provider.model
                                        models = emptyList()
                                        status = ""
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(provider.name, color = theme.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Spacer(Modifier.width(8.dp))
                                    val badge = when {
                                        provider.keyless -> t("lokal", "local")
                                        provider.configured -> t("konfigurert", "configured")
                                        else -> t("ikke konfigurert", "not configured")
                                    }
                                    Text(
                                        badge, fontSize = 10.5.sp,
                                        color = if (provider.configured || provider.keyless) theme.brand else theme.muted,
                                    )
                                    Spacer(Modifier.weight(1f))
                                    if (provider.model.isNotBlank()) {
                                        Text(provider.model, color = theme.muted, fontSize = 11.sp, maxLines = 1,
                                            overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (open) {
                                    Spacer(Modifier.height(8.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Field(theme, keyText, t("API-nøkkel", "API key"), Modifier.weight(1f)) { keyText = it }
                                        Spacer(Modifier.width(8.dp))
                                        Action(theme, t("Lagre", "Save")) { save(provider, keyText, baseText, modelText) }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Field(theme, baseText, t("Base-URL", "Base URL"), Modifier.weight(1f)) { baseText = it }
                                        Spacer(Modifier.width(8.dp))
                                        Action(theme, t("Hent modeller", "Fetch models")) { fetchModels(provider) }
                                    }
                                    if (models.isNotEmpty()) {
                                        Spacer(Modifier.height(6.dp))
                                        Text(t("Modeller", "Models"), color = theme.muted, fontSize = 11.sp)
                                        LazyColumn(Modifier.heightIn(max = 140.dp)) {
                                            items(models) { model ->
                                                Row(
                                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                                                        .clickable {
                                                            modelText = model
                                                            save(provider, keyText, baseText, model)
                                                        }
                                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Text(
                                                        model,
                                                        color = if (model == provider.model) theme.brand else theme.ink,
                                                        fontSize = 12.sp,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (status.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(status, color = theme.muted, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (busy) Text(t("Jobber …", "Working …"), color = theme.muted, fontSize = 12.sp)
                        Spacer(Modifier.weight(1f))
                        Surface(onClick = onClose, shape = RoundedCornerShape(10.dp), color = theme.raised) {
                            Text(
                                t("Lukk", "Close"), color = theme.ink, fontSize = 12.5.sp,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Field(theme: ThemeSpec, value: String, placeholder: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    Box(
        modifier.height(34.dp).clip(RoundedCornerShape(8.dp))
            .background(theme.background).padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isBlank()) Text(placeholder, color = theme.muted, fontSize = 12.sp)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, color = theme.ink),
            cursorBrush = SolidColor(theme.brand),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun Action(theme: ThemeSpec, label: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(8.dp), color = theme.raised) {
        Text(
            label, color = theme.ink, fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}
