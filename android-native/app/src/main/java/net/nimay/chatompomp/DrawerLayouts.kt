package net.nimay.chatompomp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The three alternative drawer layouts on Android (Settings → Layout). They
 * reuse SessionRow (with its rename/delete menu) and DrawerNavRow, so the only
 * thing that differs from the classic drawer is order and density.
 */

private data class DrawerCallbacks(
    val close: () -> Unit,
    val onNewChat: () -> Unit,
    val onPcs: () -> Unit,
    val onOpenScreen: (String) -> Unit,
)

@Composable
private fun DrawerHead(vm: AppViewModel, cb: DrawerCallbacks) {
    val theme = vm.theme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("OMP", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.clip(RoundedCornerShape(999.dp)).background(theme.raised).clickable { cb.onPcs() }
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(if (vm.bridgeVersion.isNotBlank()) theme.add else theme.danger))
            Spacer(Modifier.width(6.dp))
            Text(t("PC-er", "PCs"), style = MaterialTheme.typography.labelMedium, color = theme.muted)
        }
    }
}

@Composable
private fun DrawerNewChat(vm: AppViewModel, cb: DrawerCallbacks) {
    val theme = vm.theme
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(theme.brand)
            .clickable { cb.close(); cb.onNewChat() },
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Add, contentDescription = null, tint = theme.onBrand, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(t("Ny samtale", "New chat"), color = theme.onBrand, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun DrawerSearch(query: String, onQuery: (String) -> Unit, hint: String) {
    OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        placeholder = { Text(hint, style = MaterialTheme.typography.bodySmall) },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodySmall,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
    )
}

@Composable
private fun DrawerFooter(vm: AppViewModel, cb: DrawerCallbacks) {
    HorizontalDivider(Modifier.padding(top = 4.dp, bottom = 2.dp))
    DrawerNavRow(Icons.Filled.PlayCircle, t("Rutiner", "Routines")) { cb.close(); cb.onOpenScreen("routines") }
    DrawerNavRow(Icons.Filled.Build, t("Verktøy", "Tools")) { cb.close(); cb.onOpenScreen("tools") }
    DrawerNavRow(Icons.Filled.Settings, t("Innstillinger", "Settings")) { cb.close(); cb.onOpenScreen("settings") }
}

@Composable
private fun DrawerStatus(vm: AppViewModel) {
    val theme = vm.theme
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(if (vm.bridgeVersion.isNotBlank()) theme.add else theme.danger))
        Spacer(Modifier.width(7.dp))
        Text(
            if (vm.bridgeVersion.isNotBlank()) "Bridge ${vm.bridgeVersion}" else t("Bridge", "Bridge"),
            style = MaterialTheme.typography.labelSmall, color = theme.muted,
        )
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp),
    )
}

// ------------------------------------------------------------------ variants

/** One calm list; the project is a filter on top. */
@Composable
internal fun DrawerList(
    vm: AppViewModel,
    cbClose: () -> Unit,
    onNewChat: () -> Unit,
    onPcs: () -> Unit,
    onOpenScreen: (String) -> Unit,
    menuFor: String?,
    onMenu: (String?) -> Unit,
    onRename: (SessionInfo) -> Unit,
    onDelete: (SessionInfo) -> Unit,
) {
    val cb = DrawerCallbacks(cbClose, onNewChat, onPcs, onOpenScreen)
    var query by remember { mutableStateOf("") }
    var project by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    val projects = remember(vm.sessions) { vm.sessions.map { it.projectName }.distinct().sorted() }
    val filtered = remember(vm.sessions, query, project) {
        vm.sessions.filter {
            (project == null || it.projectName == project) && (query.isBlank() || it.title.contains(query, true))
        }
    }
    // sessionGroup is a composable (it localises its labels), so this cannot live
    // inside remember.
    val grouped = filtered.groupBy { sessionGroup(it.updatedAt) }
        .let { map -> listOf("I dag", "I går", "Siste 7 dager", "Eldre").mapNotNull { label -> map[label]?.let { label to it } } }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        DrawerHead(vm, cb)
        DrawerSearch(query, { query = it }, t("Søk i samtaler", "Search chats"))
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        .clickable { menu = true }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        project ?: t("Alle prosjekter", "All projects"),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.Filled.ExpandMore, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(t("Alle prosjekter", "All projects")) },
                        onClick = { project = null; menu = false },
                    )
                    projects.forEach { name ->
                        DropdownMenuItem(text = { Text(name) }, onClick = { project = name; menu = false })
                    }
                }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(top = 4.dp)) {
            grouped.forEach { (label, list) ->
                item(key = "h-$label") { SectionHeader(label.uppercase()) }
                items(list, key = { it.file }) { session ->
                    SessionRow(
                        vm = vm,
                        session = session,
                        showProject = true,
                        menuFor = menuFor,
                        onMenu = onMenu,
                        onRename = onRename,
                        onDelete = onDelete,
                        onCloseDrawer = cbClose,
                    )
                }
            }
            if (filtered.isEmpty()) {
                item {
                    Text(
                        t("Ingen samtaler her ennå.", "No chats here yet."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
        }
        DrawerFooter(vm, cb)
    }
}

/** The project is the entry point and unfolds with its chats. */
@Composable
internal fun DrawerProjectFirst(
    vm: AppViewModel,
    cbClose: () -> Unit,
    onNewChat: () -> Unit,
    onPcs: () -> Unit,
    onOpenScreen: (String) -> Unit,
    menuFor: String?,
    onMenu: (String?) -> Unit,
    onRename: (SessionInfo) -> Unit,
    onDelete: (SessionInfo) -> Unit,
) {
    val cb = DrawerCallbacks(cbClose, onNewChat, onPcs, onOpenScreen)
    var query by remember { mutableStateOf("") }
    val activeProject = remember(vm.activeFile, vm.sessions) {
        vm.sessions.firstOrNull { it.file == vm.activeFile }?.projectName.orEmpty()
    }
    var expanded by remember(activeProject) { mutableStateOf(activeProject) }
    val byProject = remember(vm.sessions, query) {
        vm.sessions.filter { query.isBlank() || it.title.contains(query, true) }.groupBy { it.projectName }
    }
    val projects = remember(vm.sessions, byProject) {
        val known = vm.sessions.map { it.projectName }
        (byProject.keys.sorted() + known).distinct()
            .sortedByDescending { byProject[it].orEmpty().maxOfOrNull { s -> s.updatedAt } ?: 0L }
    }
    val recent = remember(vm.sessions) { vm.sessions.sortedByDescending { it.updatedAt }.take(2) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        DrawerHead(vm, cb)
        DrawerSearch(query, { query = it }, t("Søk i samtaler", "Search chats"))
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (recent.isNotEmpty() && query.isBlank()) {
                item { SectionHeader(t("NYLIG", "RECENT")) }
                items(recent, key = { "r-${it.file}" }) { session ->
                    SessionRow(vm, session, false, menuFor, onMenu, onRename, onDelete, cbClose)
                }
            }
            item { SectionHeader(t("PROSJEKTER", "PROJECTS")) }
            items(projects, key = { "p-$it" }) { name ->
                val list = byProject[name].orEmpty().sortedByDescending { it.updatedAt }
                val unread = list.count { vm.isUnread(it) }
                val open = expanded == name
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { expanded = if (open) "" else name }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(
                            name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (open) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (unread > 0) {
                            Box(Modifier.size(18.dp).clip(CircleShape).background(vm.theme.brand), contentAlignment = Alignment.Center) {
                                Text(unread.toString(), color = vm.theme.onBrand, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            }
                        } else if (!open && list.isNotEmpty()) {
                            Text(list.size.toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Filled.ExpandMore, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                    if (open) {
                        if (list.isEmpty()) {
                            Text(
                                t("Ingen samtaler i dette prosjektet", "No chats in this project"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 40.dp, bottom = 8.dp),
                            )
                        }
                        list.take(10).forEach { session ->
                            SessionRow(vm, session, false, menuFor, onMenu, onRename, onDelete, cbClose)
                        }
                    }
                }
            }
        }
        DrawerFooter(vm, cb)
    }
}

/** Command field, pinned projects as tiles, active chats, PC status. */
@Composable
internal fun DrawerWorkbench(
    vm: AppViewModel,
    cbClose: () -> Unit,
    onNewChat: () -> Unit,
    onPcs: () -> Unit,
    onOpenScreen: (String) -> Unit,
    menuFor: String?,
    onMenu: (String?) -> Unit,
    onRename: (SessionInfo) -> Unit,
    onDelete: (SessionInfo) -> Unit,
) {
    val cb = DrawerCallbacks(cbClose, onNewChat, onPcs, onOpenScreen)
    var query by remember { mutableStateOf("") }
    var project by remember { mutableStateOf<String?>(null) }
    val byProject = remember(vm.sessions) { vm.sessions.groupBy { it.projectName } }
    val tiles = remember(byProject) {
        byProject.keys.sortedByDescending { name -> byProject[name].orEmpty().maxOfOrNull { it.updatedAt } ?: 0L }.take(4)
    }
    val recent = remember(vm.sessions, query, project) {
        vm.sessions.filter {
            (project == null || it.projectName == project) && (query.isBlank() || it.title.contains(query, true))
        }.sortedByDescending { it.updatedAt }.take(5)
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        DrawerHead(vm, cb)
        DrawerSearch(query, { query = it }, t("Søk eller hopp til …", "Search or jump to …"))
        SectionHeader(t("FESTEDE", "PINNED"))
        tiles.chunked(2).forEach { row ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { name ->
                    val list = byProject[name].orEmpty()
                    val unread = list.count { vm.isUnread(it) }
                    Column(
                        Modifier.weight(1f).height(58.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f))
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                            .clickable { project = if (project == name) null else name }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(vm.theme.brand))
                            Spacer(Modifier.width(7.dp))
                            Text(
                                name,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (unread > 0) {
                                Box(Modifier.size(5.dp).clip(CircleShape).background(vm.theme.brand))
                            }
                        }
                        Text(
                            if (list.size == 1) t("1 samtale", "1 chat") else t("${list.size} samtaler", "${list.size} chats"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 10.dp),
        ) {
            item { SectionHeader(t("AKTIVE SAMTALER", "ACTIVE CHATS")) }
            items(recent, key = { "w-${it.file}" }) { session ->
                SessionRow(vm, session, true, menuFor, onMenu, onRename, onDelete, cbClose)
            }
            if (recent.isEmpty()) {
                item {
                    Text(
                        t("Ingen samtaler ennå.", "No chats yet."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
        }
        DrawerStatus(vm)
        DrawerFooter(vm, cb)
    }
}

