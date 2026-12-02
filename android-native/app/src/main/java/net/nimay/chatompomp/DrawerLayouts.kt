package net.nimay.chatompomp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The three alternative drawer layouts on Android (Settings → Layout).
 *
 * They follow the mockups in design/ : a calm list, a project-first tree and a
 * workbench with pinned project tiles. The bottom bar is the four-icon navigation
 * from the mockups; every route that used to live in the old footer stays
 * reachable from it.
 */

internal fun projectAccent(name: String): Color {
    val palette = listOf(
        Color(0xFF4D8DFF),
        Color(0xFF9B7BFF),
        Color(0xFFE0A458),
        Color(0xFF49B98C),
        Color(0xFFDB7A8F),
        Color(0xFF5BB8D4),
    )
    if (name.isEmpty()) return palette[0]
    var hash = 0
    for (ch in name) hash = (hash * 31 + ch.code) and 0x7FFFFFFF
    return palette[hash % palette.size]
}

/** Mockup wording: 16:41 today, «i går», «3 d», «27. nov» older. */
@Composable
internal fun relativeShort(ts: Long): String {
    if (ts <= 0) return ""
    val now = System.currentTimeMillis()
    val diff = now - ts
    if (diff < 60_000) return "nå"
    val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date(now))
    val then = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date(ts))
    if (today == then) return java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ts))
    val yesterday = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
        .format(java.util.Date(now - 86_400_000L))
    if (then == yesterday) return t("i går", "yesterday")
    if (diff < 7 * 86_400_000L) return "${diff / 86_400_000} d"
    return java.text.SimpleDateFormat("d. MMM", java.util.Locale.getDefault()).format(java.util.Date(ts))
}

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
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 6.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("OMP", color = theme.ink, fontSize = 21.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.3.sp)
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.clip(RoundedCornerShape(999.dp))
                .background(theme.raised.copy(alpha = 0.75f))
                .clickable { cb.onPcs() }
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(if (vm.bridgeVersion.isNotBlank()) theme.add else theme.danger))
            Spacer(Modifier.width(6.dp))
            Text(
                if (vm.bridgeVersion.isNotBlank()) t("Windows-PC", "Windows PC") else t("Ikke tilkoblet", "Not connected"),
                style = MaterialTheme.typography.labelSmall,
                color = theme.muted,
            )
        }
    }
}

/** Filled search field from the mockups: magnifier, hint, no boxy outline. */
@Composable
private fun DrawerSearch(own: ThemeSpec, value: String, onValue: (String) -> Unit, hint: String) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(own.raised.copy(alpha = 0.75f))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, contentDescription = null, tint = own.muted, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(9.dp))
        Box(Modifier.weight(1f)) {
            if (value.isBlank()) {
                Text(hint, color = own.muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BasicTextField(
                value = value,
                onValueChange = onValue,
                singleLine = true,
                textStyle = TextStyle(color = scheme.onSurface, fontSize = 13.5.sp),
                cursorBrush = SolidColor(own.brand),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun DrawerStatus(vm: AppViewModel) {
    val theme = vm.theme
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(if (vm.bridgeVersion.isNotBlank()) theme.add else theme.danger))
        Spacer(Modifier.width(7.dp))
        Text(
            buildString {
                append(if (vm.bridgeVersion.isNotBlank()) "Bridge ${vm.bridgeVersion}" else t("Bridge", "Bridge"))
                val port = vm.pairing?.origin?.substringAfterLast(":", "").orEmpty()
                if (port.isNotBlank()) append(" · ").append(port)
            },
            style = MaterialTheme.typography.labelSmall, color = theme.muted,
        )
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
        fontSize = 10.5.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.9.sp,
        modifier = Modifier.padding(start = 18.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
    )
}

private data class NavItem(val screen: String, val label: String, val icon: ImageVector)

/** The four-icon bottom bar from the mockups. */
@Composable
private fun DrawerNav(vm: AppViewModel, items: List<NavItem>, current: String, cb: DrawerCallbacks) {
    val theme = vm.theme
    HorizontalDivider(color = theme.border.copy(alpha = 0.6f))
    Row(
        Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        items.forEach { item ->
            val selected = current == item.screen
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { cb.close(); cb.onOpenScreen(item.screen) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(item.icon, contentDescription = item.label, tint = if (selected) theme.brand else theme.muted, modifier = Modifier.size(19.dp))
                Spacer(Modifier.height(3.dp))
                Text(item.label, color = if (selected) theme.brand else theme.muted, fontSize = 9.5.sp, maxLines = 1)
            }
        }
    }
}

// ------------------------------------------------------------------ variants

/** 1. One calm list. */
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
    val filtered = remember(vm.sessions, query) {
        vm.sessions.filter { query.isBlank() || it.title.contains(query, true) }
    }
    val grouped = filtered.groupBy { sessionGroup(it.updatedAt) }
        .let { map -> listOf("I dag", "I går", "Siste 7 dager", "Eldre").mapNotNull { label -> map[label]?.let { label to it } } }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        DrawerHead(vm, cb)
        DrawerSearch(vm.theme, query, { query = it }, t("Søk i ${vm.sessions.size} samtaler", "Search ${vm.sessions.size} chats"))
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(top = 2.dp)) {
            grouped.forEach { (label, list) ->
                item(key = "h-$label") { SectionHeader(label.uppercase()) }
                items(list, key = { it.file }) { session ->
                    SessionRow(vm, session, showProject = true, menuFor = menuFor, onMenu = onMenu,
                        onRename = onRename, onDelete = onDelete, onCloseDrawer = cbClose)
                }
            }
            if (filtered.isEmpty()) {
                item {
                    Text(
                        t("Ingen samtaler her ennå.", "No chats here yet."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    )
                }
            }
        }
        DrawerNav(
            vm,
            listOf(
                NavItem("chat", t("Samtaler", "Chats"), Icons.Outlined.ChatBubbleOutline),
                NavItem("routines", t("Rutiner", "Routines"), Icons.Filled.PlayCircle),
                NavItem("tools", t("Verkøy", "Tools"), Icons.Filled.Build),
                NavItem("settings", t("Innst.", "Settings"), Icons.Filled.Settings),
            ),
            current = "chat",
            cb = cb,
        )
    }
}

/** 2. The project is the entry point and unfolds with its chats. */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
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
    onRenameProject: (String, String) -> Unit = { _, _ -> },
    onRemoveProject: (String, String) -> Unit = { _, _ -> },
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
    val projects = remember(byProject) {
        byProject.keys.sortedByDescending { name -> byProject[name].orEmpty().maxOfOrNull { it.updatedAt } ?: 0L }
    }
    val recent = remember(vm.sessions) { vm.sessions.filter { it.title.isNotBlank() }.sortedByDescending { it.updatedAt }.take(2) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        DrawerHead(vm, cb)
        DrawerSearch(vm.theme, query, { query = it }, t("Søk i samtaler", "Search chats"))
        if (recent.isNotEmpty() && query.isBlank()) {
            Text(
                t("NYLIG", "RECENT"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.9.sp,
                modifier = Modifier.padding(start = 18.dp, end = 16.dp, top = 14.dp, bottom = 4.dp),
            )
        }
        LazyColumn(
            state = rememberLazyListState(),
            modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 2.dp),
        ) {
            // First item must not be the recent rows themselves; as the very first
            // lazy items they were measured to zero height on the device.
            item(key = "recent-gap") { Spacer(Modifier.height(2.dp)) }
            if (recent.isNotEmpty() && query.isBlank()) {
                items(recent, key = { "r-${it.file}" }) { session ->
                    // Same wrapping as the project tree rows; a bare row inside a lazy
                    // item measured to nothing on some devices.
                    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                        SessionRow(vm, session, true, menuFor, onMenu, onRename, onDelete, cbClose)
                    }
                }
            }
            item(key = "projects-head") {
                Row(
                    Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        t("PROSJEKTER", "PROJECTS"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.9.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Text("${projects.size}", color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f), fontSize = 10.5.sp)
                }
            }
            items(projects, key = { "p-$it" }) { name ->
                val list = byProject[name].orEmpty().sortedByDescending { it.updatedAt }
                val unread = list.count { vm.isUnread(it) }
                val open = expanded == name
                val accent = projectAccent(name)
                var projectMenu by remember(name) { mutableStateOf(false) }
                val path = vm.projects.firstOrNull { it.name == name }?.path ?: name
                Column(Modifier.fillMaxWidth()) {
                    Box {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 1.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (open) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f) else Color.Transparent)
                            .combinedClickable(
                                onClick = { expanded = if (open) "" else name },
                                onLongClick = { projectMenu = true },
                            )
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(accent))
                        Spacer(Modifier.width(10.dp))
                        Text(
                            name,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (unread > 0) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(vm.theme.brand))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text("${list.size}", color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f), fontSize = 11.5.sp)
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Filled.ExpandMore, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.size(15.dp))
                    }
                    DropdownMenu(expanded = projectMenu, onDismissRequest = { projectMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(t("Endre navn", "Rename")) },
                            onClick = { projectMenu = false; onRenameProject(path, name) },
                        )
                        DropdownMenuItem(
                            text = { Text(t("Fjern fra listen", "Remove from list")) },
                            onClick = { projectMenu = false; onRemoveProject(path, name) },
                        )
                    }
                    }
                    if (open) {
                        Row(Modifier.fillMaxWidth().padding(start = 32.dp, end = 10.dp)) {
                            Box(Modifier.width(1.dp).height(1.dp).background(Color.Transparent))
                            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                if (list.isEmpty()) {
                                    Text(
                                        t("Ingen samtaler i dette prosjektet", "No chats in this project"),
                                        fontSize = 11.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(start = 8.dp, bottom = 6.dp),
                                    )
                                }
                                list.take(10).forEach { session ->
                                    SessionRow(vm, session, false, menuFor, onMenu, onRename, onDelete, cbClose)
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
        DrawerNav(
            vm,
            listOf(
                NavItem("chat", t("Samtaler", "Chats"), Icons.Outlined.ChatBubbleOutline),
                NavItem("projects", t("Prosjekter", "Projects"), Icons.Outlined.Folder),
                NavItem("tools", t("Verkøy", "Tools"), Icons.Filled.Build),
                NavItem("settings", t("Innst.", "Settings"), Icons.Filled.Settings),
            ),
            current = "projects",
            cb = cb,
        )
    }
}

/** 3. Command field, pinned project tiles, active chats, bridge status. */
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
    val byProject = remember(vm.sessions) { vm.sessions.groupBy { it.projectName } }
    val activeProject = remember(vm.activeFile, vm.sessions) {
        vm.sessions.firstOrNull { it.file == vm.activeFile }?.projectName.orEmpty()
    }
    val tiles = remember(byProject, activeProject) {
        (listOfNotNull(activeProject.takeIf { it.isNotBlank() }) + byProject.keys)
            .distinct()
            .sortedByDescending { name -> byProject[name].orEmpty().maxOfOrNull { it.updatedAt } ?: 0L }
            .take(4)
    }
    val recent = remember(vm.sessions, query) {
        vm.sessions.filter { query.isBlank() || it.title.contains(query, true) }
            .sortedByDescending { it.updatedAt }.take(5)
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        DrawerHead(vm, cb)
        DrawerSearch(vm.theme, query, { query = it }, t("Hopp til …", "Jump to …"))
        SectionHeader(t("FESTEDE", "PINNED"))
        tiles.chunked(2).forEach { row ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { name ->
                    val list = byProject[name].orEmpty()
                    val unread = list.count { vm.isUnread(it) }
                    val accent = projectAccent(name)
                    val active = name == activeProject
                    Column(
                        Modifier.weight(1f).height(60.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (active) accent.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                            .border(1.dp, if (active) accent.copy(alpha = 0.55f) else Color.Transparent, RoundedCornerShape(10.dp))
                            .clickable { cb.onOpenScreen("projects") }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(13.dp).clip(RoundedCornerShape(4.dp)).background(accent))
                            Spacer(Modifier.width(7.dp))
                            Text(
                                name,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 12.5.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (unread > 0) {
                                Spacer(Modifier.width(5.dp))
                                Box(Modifier.size(15.dp).clip(CircleShape).background(vm.theme.brand), contentAlignment = Alignment.Center) {
                                    Text(unread.toString(), color = vm.theme.onBrand, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        Text(
                            when {
                                active -> t("${list.size} samtaler · aktiv nå", "${list.size} chats · active now")
                                list.size == 1 -> t("1 samtale", "1 chat")
                                else -> t("${list.size} samtaler", "${list.size} chats")
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            fontSize = 10.5.sp,
                            maxLines = 1,
                        )
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 8.dp),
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
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    )
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp).clickable { cb.onOpenScreen("chat") },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t("Se alle ${vm.sessions.size}", "See all ${vm.sessions.size}"), color = vm.theme.brand, fontSize = 12.sp)
                }
            }
        }
        DrawerStatus(vm)
        DrawerNav(
            vm,
            listOf(
                NavItem("chat", t("Hjem", "Home"), Icons.Outlined.Home),
                NavItem("projects", t("Prosjekter", "Projects"), Icons.Outlined.Folder),
                NavItem("routines", t("Rutiner", "Routines"), Icons.Filled.PlayCircle),
                NavItem("settings", t("Innst.", "Settings"), Icons.Filled.Settings),
            ),
            current = "chat",
            cb = cb,
        )
    }
}
