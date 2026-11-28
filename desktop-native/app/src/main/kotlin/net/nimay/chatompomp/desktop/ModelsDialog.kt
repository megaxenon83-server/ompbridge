package net.nimay.chatompomp.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

private data class LocalModel(val name: String, val engine: String, val size: Long)

/** Settings → Modeller: what is installed locally, download and delete. */
@Composable
fun ModelsDialog(vm: ChatViewModel, onClose: () -> Unit) {
    val theme = vm.theme
    val scope = rememberCoroutineScope()
    var models by remember { mutableStateOf<List<LocalModel>>(emptyList()) }
    var pullName by remember { mutableStateOf("") }
    var jobText by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Pair<String, Boolean>>>(emptyList()) }
    var adviceQuery by remember { mutableStateOf("") }
    var adviceReply by remember { mutableStateOf("") }
    var adviceItems by remember { mutableStateOf<List<Pair<String, Boolean>>>(emptyList()) }
    var chatLog by remember { mutableStateOf<List<Pair<Boolean, String>>>(emptyList()) }
    var chatInput by remember { mutableStateOf("") }
    var chatBusy by remember { mutableStateOf(false) }
    fun searchModels() {
        if (query.isBlank()) return
        scope.launch {
            runCatching {
                val data = vm.bridge.get("/api/models/search", mapOf("q" to query))
                val array = data.optJSONArray("results")
                val list = mutableListOf<Pair<String, Boolean>>()
                if (array != null) for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    list += item.optString("name") to item.optBoolean("installable")
                }
                results = list
                jobText = "${list.size} treff"
            }.onFailure { jobText = it.message ?: "Søket feilet" }
        }
    }
    var pullPercent by remember { mutableStateOf(-1) }
    var busy by remember { mutableStateOf(false) }

    fun refresh() {
        scope.launch {
            runCatching {
                val data = vm.bridge.get("/api/models/installed")
                val array = data.optJSONArray("models") ?: return@runCatching
                val list = mutableListOf<LocalModel>()
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    list += LocalModel(
                        name = item.optString("name"),
                        engine = item.optString("engine"),
                        size = item.optLong("size"),
                    )
                }
                models = list.sortedBy { it.name }
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    fun pull() {
        val name = pullName.trim()
        if (name.isBlank()) { jobText = "Skriv et modellnavn."; return }
        busy = true
        pullPercent = 0
        jobText = "Starter nedlasting av $name …"
        scope.launch {
            runCatching {
                val start = vm.bridge.post("/api/models/pull", JSONObject().put("name", name))
                val id = start.optString("id")
                while (true) {
                    delay(1200)
                    val state = vm.bridge.get("/api/models/job", mapOf("id" to id)).optJSONObject("job") ?: break
                    pullPercent = state.optInt("percent", -1)
                    jobText = when (state.optString("state")) {
                        "done" -> "Ferdig: $name"
                        "failed" -> state.optString("error").ifBlank { "Nedlasting feilet" }
                        else -> "Laster ned $name … $pullPercent %"
                    }
                    if (state.optString("state") != "running") break
                }
                refresh()
            }.onFailure { jobText = it.message ?: "Nedlasting feilet" }
            busy = false
        }
    }

    fun delete(model: LocalModel) {
        scope.launch {
            runCatching {
                val data = vm.bridge.post("/api/models/delete", JSONObject().put("name", model.name))
                jobText = if (data.optBoolean("ok")) "Slettet ${model.name}" else data.optString("error")
                delay(400)
                refresh()
            }.onFailure { jobText = it.message ?: "Kunne ikke slette." }
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = theme.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, theme.border),
                modifier = Modifier.width(640.dp),
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text(t("Modeller", "Models"), color = theme.ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        t("Installerte modeller på denne PC-en. Bridge eier serverne.",
                            "Models installed on this PC. The bridge owns the servers."),
                        color = theme.muted, fontSize = 12.5.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                        items(models, key = { it.name }) { model ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(model.name, color = theme.ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        model.engine + if (model.size > 0) " · " + String.format("%.1f GB", model.size / 1073741824.0) else "",
                                        color = theme.muted, fontSize = 11.sp,
                                    )
                                }
                                Surface(onClick = { delete(model) }, shape = RoundedCornerShape(8.dp), color = theme.raised) {
                                    Text(
                                        t("Slett", "Delete"), color = theme.ink, fontSize = 11.5.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                        if (models.isEmpty()) {
                            item {
                                Text(t("Ingen lokale modeller funnet.", "No local models found."), color = theme.muted, fontSize = 12.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(8.dp))
                                .background(theme.background).padding(horizontal = 10.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (query.isBlank()) {
                                Text(t("Søk etter modell (Ollama/Hugging Face)", "Search models (Ollama/Hugging Face)"), color = theme.muted, fontSize = 12.sp)
                            }
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, color = theme.ink),
                                cursorBrush = SolidColor(theme.brand),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Surface(onClick = { searchModels() }, shape = RoundedCornerShape(8.dp), color = theme.raised) {
                            Text(t("Søk", "Search"), color = theme.ink, fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp))
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(8.dp))
                                .background(theme.background).padding(horizontal = 10.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (adviceQuery.isBlank()) {
                                Text(t("Spør rådgiveren: «noe godt på koding»", "Ask the advisor: \"good at coding\""), color = theme.muted, fontSize = 12.sp)
                            }
                            BasicTextField(
                                value = adviceQuery,
                                onValueChange = { adviceQuery = it },
                                singleLine = true,
                                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, color = theme.ink),
                                cursorBrush = SolidColor(theme.brand),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Surface(onClick = {
                            if (adviceQuery.isNotBlank()) {
                                scope.launch {
                                    runCatching {
                                        val data = vm.bridge.post("/api/assistant", JSONObject().put("query", adviceQuery))
                                        adviceReply = data.optString("reply")
                                        val array = data.optJSONArray("suggestions")
                                        val list = mutableListOf<Pair<String, Boolean>>()
                                        if (array != null) for (i in 0 until array.length()) {
                                            val item = array.optJSONObject(i) ?: continue
                                            list += item.optString("name") to item.optBoolean("installable")
                                        }
                                        adviceItems = list
                                    }.onFailure { adviceReply = it.message ?: "Rådgiveren feilet." }
                                }
                            }
                        }, shape = RoundedCornerShape(8.dp), color = theme.brand) {
                            Text(t("Spør", "Ask"), color = theme.background, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp))
                        }
                    }
                    if (chatLog.isNotEmpty()) {
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 160.dp)) {
                            items(chatLog) { (fromUser, line) ->
                                Text(
                                    (if (fromUser) "Du: " else "Rådgiver: ") + line,
                                    color = if (fromUser) theme.muted else theme.ink,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(vertical = 3.dp),
                                )
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(8.dp))
                                .background(theme.background).padding(horizontal = 10.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (chatInput.isBlank()) Text(t("Spør om modeller …", "Ask about models …"), color = theme.muted, fontSize = 12.sp)
                            BasicTextField(
                                value = chatInput,
                                onValueChange = { chatInput = it },
                                singleLine = true,
                                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, color = theme.ink),
                                cursorBrush = SolidColor(theme.brand),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Surface(onClick = {
                            val text = chatInput.trim()
                            if (text.isNotBlank() && !chatBusy) {
                                chatLog = chatLog + (true to text)
                                chatInput = ""
                                chatBusy = true
                                scope.launch {
                                    runCatching {
                                        val arr = org.json.JSONArray()
                                        for ((fromUser, line) in chatLog) {
                                            arr.put(JSONObject().apply {
                                                put("role", if (fromUser) "user" else "assistant")
                                                put("content", line)
                                            })
                                        }
                                        val data = vm.bridge.post("/api/assistant/chat", JSONObject().put("messages", arr))
                                        chatLog = chatLog + (false to data.optString("reply"))
                                    }.onFailure { chatLog = chatLog + (false to (it.message ?: "Feil")) }
                                    chatBusy = false
                                }
                            }
                        }, shape = RoundedCornerShape(8.dp), color = theme.brand) {
                            Text(t("Send", "Send"), color = theme.background, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp))
                        }
                    }
                    if (adviceReply.isNotBlank()) {
                        Text(adviceReply, color = theme.muted, fontSize = 12.sp)
                    }
                    if (adviceItems.isNotEmpty()) {
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 140.dp)) {
                            items(adviceItems) { (name, installable) ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(name, color = theme.ink, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
                                    Surface(onClick = {
                                        pullName = name
                                        if (installable) pull() else {
                                            jobText = "Starter serveroppsett …"
                                            scope.launch {
                                                runCatching {
                                                    val r = vm.bridge.post("/api/models/gguf/install", JSONObject().put("repo", name))
                                                    jobText = if (r.optBoolean("ok")) "Serveroppsett startet" else r.optString("error")
                                                }.onFailure { jobText = it.message ?: "Feil" }
                                            }
                                        }
                                    }, shape = RoundedCornerShape(7.dp), color = theme.raised) {
                                        Text(if (installable) t("Last ned", "Download") else t("Server", "Server"),
                                            color = theme.muted, fontSize = 11.sp,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp))
                                    }
                                }
                            }
                        }
                    }
                    Text(
                        t("Mangler llama.cpp? Installer den her", "Missing llama.cpp? Install it here"),
                        color = theme.brand,
                        fontSize = 12.sp,
                        modifier = Modifier.clickable {
                            jobText = "Laster ned llama.cpp …"
                            scope.launch {
                                runCatching {
                                    val r = vm.bridge.post("/api/llama/install", JSONObject())
                                    val id = r.optString("id")
                                    while (true) {
                                        kotlinx.coroutines.delay(2000)
                                        val st = vm.bridge.get("/api/models/job", mapOf("id" to id)).optJSONObject("job") ?: break
                                        jobText = when (st.optString("state")) {
                                            "done" -> "llama.cpp installert: " + st.optString("path")
                                            "failed" -> st.optString("error").ifBlank { "Installasjon feilet" }
                                            else -> "Laster ned llama.cpp … " + st.optInt("percent") + " %"
                                        }
                                        if (st.optString("state") != "running") break
                                    }
                                }.onFailure { jobText = it.message ?: "Installasjon feilet" }
                            }
                        }.padding(vertical = 4.dp),
                    )
                    if (results.isNotEmpty()) {
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 180.dp)) {
                            items(results) { (name, installable) ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(name, color = theme.ink, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
                                    Surface(
                                        onClick = {
                                            if (installable) {
                                                pullName = name
                                                pull()
                                            } else {
                                                jobText = "Starter serveroppsett …"
                                                scope.launch {
                                                    runCatching {
                                                        val r = vm.bridge.post("/api/models/gguf/install", JSONObject().put("repo", name))
                                                        if (!r.optBoolean("ok")) { jobText = r.optString("error"); return@runCatching }
                                                        val id = r.optString("id")
                                                        while (true) {
                                                            kotlinx.coroutines.delay(1500)
                                                            val st = vm.bridge.get("/api/models/job", mapOf("id" to id)).optJSONObject("job") ?: break
                                                            jobText = when (st.optString("state")) {
                                                                "done" -> "Server klar: " + st.optString("name")
                                                                "failed" -> st.optString("error").ifBlank { "Serveroppsett feilet" }
                                                                else -> "Laster ned GGUF … " + st.optInt("percent") + " %"
                                                            }
                                                            if (st.optString("state") != "running") break
                                                        }
                                                        refresh()
                                                    }.onFailure { jobText = it.message ?: "Serveroppsett feilet" }
                                                }
                                            }
                                        },
                                        shape = RoundedCornerShape(7.dp), color = theme.raised,
                                    ) {
                                        Text(if (installable) t("Last ned", "Download") else t("Server", "Server"),
                                            color = theme.muted, fontSize = 11.sp,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp))
                                    }
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(8.dp))
                                .background(theme.background).padding(horizontal = 10.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (pullName.isBlank()) {
                                Text(t("Ollama-modell, f.eks. qwen2.5-coder", "Ollama model, e.g. qwen2.5-coder"), color = theme.muted, fontSize = 12.sp)
                            }
                            BasicTextField(
                                value = pullName,
                                onValueChange = { pullName = it },
                                singleLine = true,
                                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, color = theme.ink),
                                cursorBrush = SolidColor(theme.brand),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Surface(onClick = { if (!busy) pull() }, shape = RoundedCornerShape(8.dp), color = theme.brand) {
                            Text(
                                t("Last ned", "Download"), color = theme.background, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            )
                        }
                    }
                    if (pullPercent in 0..100) {
                        Spacer(Modifier.height(8.dp))
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = pullPercent / 100f,
                            modifier = Modifier.fillMaxWidth().height(2.dp),
                            color = theme.brand,
                            trackColor = theme.raised,
                        )
                    }
                    if (jobText.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(jobText, color = theme.muted, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(14.dp))
                    Row {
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
