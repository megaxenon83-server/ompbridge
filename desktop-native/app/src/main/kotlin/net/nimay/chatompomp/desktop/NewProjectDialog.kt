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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.Icon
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

/**
 * Creating a project is one dialog: pick a recent folder, browse the PC, or type a
 * new folder name. The chosen directory becomes the working folder of a new chat.
 */
@Composable
fun NewProjectDialog(vm: ChatViewModel, onDismiss: () -> Unit) {
    val theme = vm.theme
    val scope = rememberCoroutineScope()
    var path by remember { mutableStateOf(vm.prefs.string("lastProjectParent", "")) }
    var entries by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var places by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var newName by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    fun open(dir: String) {
        if (dir.isBlank()) return
        vm.prefs.put("lastProjectParent", dir)
        vm.newSession(dir)
        onDismiss()
    }

    suspend fun load(target: String) {
        loading = true
        runCatching {
            val data = if (target.isBlank()) {
                vm.bridge.get("/api/fs/list")
            } else {
                vm.bridge.get("/api/fs/list", mapOf("path" to target))
            }
            val list = mutableListOf<Pair<String, String>>()
            val array = data.optJSONArray("entries")
            if (array != null) {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    if (item.optString("type") != "dir") continue
                    list += item.optString("name") to item.optString("path")
                }
            }
            entries = list
            val placeList = mutableListOf<Pair<String, String>>()
            val placesArray = data.optJSONArray("places")
            if (placesArray != null) {
                for (i in 0 until placesArray.length()) {
                    val item = placesArray.optJSONObject(i) ?: continue
                    placeList += item.optString("label") to item.optString("path")
                }
            }
            places = placeList
            val resolved = data.optString("path")
            if (resolved.isNotBlank() && resolved != target) path = resolved
        }.onFailure { error = it.message ?: "Kunne ikke lese mappen." }
        loading = false
    }

    LaunchedEffect(path) { load(path) }

    fun createFolder() {
        val name = newName.trim()
        if (name.isBlank()) { error = "Skriv et mappenavn."; return }
        scope.launch {
            runCatching {
                val parent = path.ifBlank { vm.prefs.string("lastProjectParent", "") }
                val full = if (parent.endsWith("\\") || parent.endsWith("/")) parent + name else parent + "\\" + name
                vm.bridge.post("/api/fs/mkdir", JSONObject().put("path", full))
                open(full)
            }.onFailure { error = it.message ?: "Kunne ikke opprette mappen." }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = theme.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, theme.border),
                modifier = Modifier.width(600.dp),
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text(t("Nytt prosjekt", "New project"), color = theme.ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        t("Velg en mappe på PC-en, eller lag en ny.", "Pick a folder on the PC, or create one."),
                        color = theme.muted, fontSize = 12.5.sp,
                    )
                    Spacer(Modifier.height(12.dp))

                    if (places.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            places.take(5).forEach { (label, target) ->
                                Surface(
                                    onClick = { path = target },
                                    shape = RoundedCornerShape(999.dp),
                                    color = theme.raised,
                                ) {
                                    Text(label, color = theme.muted, fontSize = 11.5.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Folder, contentDescription = null, tint = theme.muted, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            path.ifBlank { t("Denne PC-en", "This PC") },
                            color = theme.ink, fontSize = 12.5.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        if (path.isNotBlank()) {
                            Text(
                                t("Opp", "Up"), color = theme.brand, fontSize = 12.sp,
                                modifier = Modifier.clickable {
                                    val trimmed = path.trimEnd('\\', '/')
                                    val cut = trimmed.lastIndexOfAny(charArrayOf('\\', '/'))
                                    path = if (cut <= 2) "" else trimmed.substring(0, cut)
                                }.padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))

                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 240.dp)
                            .clip(RoundedCornerShape(10.dp)).background(theme.background),
                    ) {
                        LazyColumn(Modifier.fillMaxWidth().padding(4.dp)) {
                            items(entries) { (name, full) ->
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(7.dp))
                                        .clickable { path = full }
                                        .padding(horizontal = 8.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Outlined.Folder, contentDescription = null, tint = theme.muted, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(name, color = theme.ink, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (entries.isEmpty() && !loading) {
                                item {
                                    Text(
                                        t("Ingen undermapper", "No subfolders"),
                                        color = theme.muted, fontSize = 12.sp,
                                        modifier = Modifier.padding(10.dp),
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(8.dp))
                                .background(theme.raised).padding(horizontal = 10.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (newName.isBlank()) {
                                Text(t("Navn på ny mappe …", "New folder name …"), color = theme.muted, fontSize = 12.5.sp)
                            }
                            BasicTextField(
                                value = newName,
                                onValueChange = { newName = it },
                                singleLine = true,
                                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.5.sp, color = theme.ink),
                                cursorBrush = SolidColor(theme.brand),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Surface(onClick = { createFolder() }, shape = RoundedCornerShape(8.dp), color = theme.raised) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Add, contentDescription = null, tint = theme.ink, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(t("Opprett", "Create"), color = theme.ink, fontSize = 12.5.sp)
                            }
                        }
                    }

                    if (error.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(error, color = Color(0xFFE5534B), fontSize = 12.sp)
                    }

                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            t("Avbryt", "Cancel"), color = theme.muted, fontSize = 12.5.sp,
                            modifier = Modifier.clickable { onDismiss() }.padding(8.dp),
                        )
                        Spacer(Modifier.weight(1f))
                        Surface(
                            onClick = { open(path) },
                            shape = RoundedCornerShape(10.dp),
                            color = theme.brand,
                        ) {
                            Text(
                                t("Bruk denne mappen", "Use this folder"),
                                color = theme.background, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
