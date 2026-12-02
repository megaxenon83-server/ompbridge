package net.nimay.chatompomp.desktop

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The three alternative sidebar layouts (Settings → Layout).
 *
 * They follow the mockups in design/ pixel for pixel: a calm list with a project
 * filter, a project-first tree, and a workbench with pinned project tiles. All of
 * them reuse the same session row, section label and footer bar, so unread marks,
 * hover and navigation behave identically — only the structure changes.
 */

internal val SidebarWidthDp = 300.dp

/** Stable accent per project, so a project keeps its colour in every layout. */
internal fun projectAccent(name: String): Color {
    val palette = listOf(
        Color(0xFF4D8DFF), // blue
        Color(0xFF9B7BFF), // violet
        Color(0xFFE0A458), // amber
        Color(0xFF49B98C), // green
        Color(0xFFDB7A8F), // rose
        Color(0xFF5BB8D4), // cyan
    )
    if (name.isEmpty()) return palette[0]
    var hash = 0
    for (ch in name) hash = (hash * 31 + ch.code) and 0x7FFFFFFF
    return palette[hash % palette.size]
}

// ---------------------------------------------------------------- shared bits

@Composable
private fun HeadIcon(icon: ImageVector, label: String, theme: ThemeSpec, onClick: () -> Unit) {
    val source = rowHover()
    val hovered by source.collectIsHoveredAsState()
    Box(
        Modifier.size(28.dp).clip(RoundedCornerShape(7.dp))
            .background(if (hovered) theme.raised else Color.Transparent)
            .hoverable(source).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = if (hovered) theme.ink else theme.muted, modifier = Modifier.size(15.dp))
    }
}

/** "OMP" wordmark plus the actions the mockups show in the corner. */
@Composable
private fun SidebarHead(
    vm: ChatViewModel,
    onNew: () -> Unit,
    onPalette: () -> Unit,
    withSearch: Boolean = true,
) {
    val theme = vm.theme
    Row(
        Modifier.fillMaxWidth().height(46.dp).padding(start = 16.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("OMP", color = theme.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp)
        Spacer(Modifier.weight(1f))
        if (withSearch) HeadIcon(Icons.Filled.Search, t("Søk", "Search"), theme) { onPalette() }
        HeadIcon(Icons.Filled.Add, t("Ny samtale", "New chat"), theme) { onNew() }
    }
}

/** Filled search field: "Søk i samtaler" with the Ctrl+K hint on the right. */
@Composable
private fun SearchField(theme: ThemeSpec, hint: String, onClick: () -> Unit) {
    val source = rowHover()
    val hovered by source.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(34.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (hovered) theme.raised else theme.raised.copy(alpha = 0.75f))
            .hoverable(source).clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, contentDescription = null, tint = theme.muted.copy(alpha = 0.85f), modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(8.dp))
        Text(hint, color = theme.muted, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text("Ctrl+K", color = theme.muted.copy(alpha = 0.5f), fontSize = 10.sp)
    }
}

/** Outlined pill: "[folder] Alle prosjekter · 55 ⌄". */
@Composable
private fun FilterPill(theme: ThemeSpec, text: String, count: Int, onClick: () -> Unit) {
    val source = rowHover()
    val hovered by source.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(34.dp)
            .clip(RoundedCornerShape(9.dp))
            .border(1.dp, if (hovered) theme.border.copy(alpha = 1f) else theme.border.copy(alpha = 0.75f), RoundedCornerShape(9.dp))
            .background(if (hovered) theme.raised.copy(alpha = 0.5f) else Color.Transparent)
            .hoverable(source).clickable(onClick = onClick)
            .padding(start = 10.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(13.dp).clip(RoundedCornerShape(3.5.dp)).background(theme.muted.copy(alpha = 0.35f)))
        Spacer(Modifier.width(8.dp))
        Text(text, color = theme.ink.copy(alpha = 0.85f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (count > 0) {
            Text("  ·  $count", color = theme.muted.copy(alpha = 0.8f), fontSize = 12.sp)
        }
        Spacer(Modifier.weight(1f))
        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = theme.muted.copy(alpha = 0.7f), modifier = Modifier.size(15.dp))
    }
}

/** "Søk eller hopp til …" command field from the workbench mockup. */
@Composable
private fun CommandField(theme: ThemeSpec, onClick: () -> Unit) {
    val source = rowHover()
    val hovered by source.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(36.dp)
            .clip(RoundedCornerShape(9.dp))
            .border(1.dp, if (hovered) theme.border else theme.border.copy(alpha = 0.8f), RoundedCornerShape(9.dp))
            .background(if (hovered) theme.raised.copy(alpha = 0.6f) else Color.Transparent)
            .hoverable(source).clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, contentDescription = null, tint = theme.muted.copy(alpha = 0.85f), modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(8.dp))
        Text(t("Søk eller hopp til …", "Search or jump to …"), color = theme.muted, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text("Ctrl+K", color = theme.muted.copy(alpha = 0.5f), fontSize = 10.sp)
    }
}

/** Pinned project tile: colour badge, name, and "N samtaler · aktiv nå". */
@Composable
private fun ProjectTile(
    vm: ChatViewModel,
    name: String,
    count: Int,
    unread: Int,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val theme = vm.theme
    val source = rowHover()
    val hovered by source.collectIsHoveredAsState()
    val accent = projectAccent(name)
    Column(
        modifier.height(62.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    active -> accent.copy(alpha = 0.12f)
                    hovered -> theme.raised.copy(alpha = 0.85f)
                    else -> theme.raised.copy(alpha = 0.5f)
                },
            )
            .border(1.dp, if (active) accent.copy(alpha = 0.55f) else Color.Transparent, RoundedCornerShape(10.dp))
            .hoverable(source).clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(13.dp).clip(RoundedCornerShape(4.dp)).background(accent))
            Spacer(Modifier.width(7.dp))
            Text(
                name,
                color = theme.ink.copy(alpha = if (active) 1f else 0.88f),
                fontSize = 12.sp,
                fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (unread > 0) {
                Spacer(Modifier.width(5.dp))
                Box(Modifier.size(15.dp).clip(CircleShape).background(theme.brand), contentAlignment = Alignment.Center) {
                    Text(unread.toString(), color = theme.onBrand, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Text(
            when {
                active -> t("$count samtaler · aktiv nå", "$count chats · active now")
                count == 0 -> t("Ingen samtaler", "No chats")
                count == 1 -> t("1 samtale", "1 chat")
                else -> t("$count samtaler", "$count chats")
            },
            color = theme.muted.copy(alpha = 0.8f),
            fontSize = 10.5.sp,
            maxLines = 1,
        )
    }
}

/** "● Bridge 2.19.5 · 27778" with the settings gear, as in the workbench mockup. */
@Composable
private fun StatusLine(vm: ChatViewModel, onSettings: () -> Unit) {
    val theme = vm.theme
    val port = remember(vm.pairing) { vm.pairing?.origin?.substringAfterLast(":", "").orEmpty() }
    Row(
        Modifier.fillMaxWidth().height(38.dp).padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(if (vm.connected) theme.add else theme.danger))
        Spacer(Modifier.width(7.dp))
        Text(
            buildString {
                append(if (vm.bridgeVersion.isNotBlank()) "Bridge ${vm.bridgeVersion}" else t("Bridge", "Bridge"))
                if (port.isNotBlank()) append(" · ").append(port)
            },
            color = theme.muted.copy(alpha = 0.85f), fontSize = 11.sp, maxLines = 1,
        )
        Spacer(Modifier.weight(1f))
        HeadIcon(Icons.Filled.Settings, t("Innstillinger", "Settings"), theme) { onSettings() }
    }
}

// ------------------------------------------------------------------- variants

/** 1. One calm list; the project is a filter on top. */
@Composable
internal fun SidebarList(
    vm: ChatViewModel,
    screen: String,
    onGo: (String) -> Unit,
    onNew: () -> Unit,
    onSettings: () -> Unit,
    onPalette: () -> Unit,
    onNewProject: () -> Unit,
) {
    val theme = vm.theme
    var filter by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    val sessions = remember(vm.sessions, filter) {
        vm.sessions.filter { filter == null || it.projectName == filter }
    }
    val groups = remember(sessions) { groupSessions(sessions) }

    Column(Modifier.width(SidebarWidthDp).fillMaxHeight()) {
        Spacer(Modifier.height(38.dp))
        SidebarHead(vm, onNew, onPalette)
        Spacer(Modifier.height(2.dp))
        Box {
            FilterPill(
                theme = theme,
                text = filter ?: t("Alle prosjekter", "All projects"),
                count = sessions.size,
            ) { menu = true }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(t("Alle prosjekter", "All projects"), fontSize = 12.5.sp) },
                    onClick = { filter = null; menu = false },
                )
                vm.projects.forEach { project ->
                    DropdownMenuItem(
                        text = { Text(project.name, fontSize = 12.5.sp) },
                        onClick = { filter = project.name; menu = false },
                    )
                }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(top = 4.dp)) {
            groups.forEach { (label, list) ->
                item { SectionLabel(if (label == "ELDRE") "$label ${vm.sessions.size}" else label, theme) }
                items(list) { session ->
                    SessionRow(vm, session, active = session.file == vm.activeFile, showProject = true, onOpen = { onGo("chat") })
                }
            }
            if (sessions.isEmpty()) {
                item {
                    Text(
                        t("Ingen samtaler her ennå", "No chats here yet"),
                        color = theme.muted, fontSize = 12.5.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
        }
        SidebarFooter(theme, screen, onGo, onSettings, onPalette)
    }
}

/** 2. The project is the entry point and unfolds with its chats. */
@Composable
internal fun SidebarProjectFirst(
    vm: ChatViewModel,
    screen: String,
    onGo: (String) -> Unit,
    onNew: () -> Unit,
    onSettings: () -> Unit,
    onPalette: () -> Unit,
    onNewProject: () -> Unit,
) {
    val theme = vm.theme
    val activeProjectName = remember(vm.activeFile, vm.sessions) {
        vm.sessions.firstOrNull { it.file == vm.activeFile }?.projectName.orEmpty()
    }
    var expanded by remember(activeProjectName) { mutableStateOf(activeProjectName) }
    val byProject = remember(vm.sessions) { vm.sessions.groupBy { it.projectName } }
    val recent = remember(vm.sessions) { vm.sessions.filter { it.title.isNotBlank() }.sortedByDescending { it.updatedAt }.take(2) }
    val projects = remember(vm.projects, byProject) {
        val known = vm.projects.map { it.name }
        vm.projects.map { it.name } + byProject.keys.filter { it !in known }.sorted()
    }

    Column(Modifier.width(SidebarWidthDp).fillMaxHeight()) {
        Spacer(Modifier.height(38.dp))
        SidebarHead(vm, onNew, onPalette)
        Spacer(Modifier.height(2.dp))
        SearchField(theme, t("Søk i samtaler", "Search chats")) { onPalette() }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(top = 2.dp)) {
            if (recent.isNotEmpty()) {
                item { SectionLabel(t("NYLIG", "RECENT"), theme) }
                items(recent) { session ->
                    SessionRow(
                        vm, session,
                        active = session.file == vm.activeFile,
                        showProject = false,
                        showDot = true,
                        onOpen = { onGo("chat") },
                    )
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 18.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        t("PROSJEKTER", "PROJECTS"),
                        color = theme.muted.copy(alpha = 0.8f), fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.9.sp, modifier = Modifier.weight(1f),
                    )
                    Text("${projects.size}", color = theme.muted.copy(alpha = 0.7f), fontSize = 10.5.sp)
                }
            }
            items(projects) { name ->
                val list = byProject[name].orEmpty().sortedByDescending { it.updatedAt }
                val unread = list.count { vm.isUnread(it) }
                val isOpen = expanded == name
                val accent = projectAccent(name)
                Column(Modifier.fillMaxWidth()) {
                    ProjectLine(
                        vm = vm,
                        theme = theme,
                        path = vm.projects.firstOrNull { it.name == name }?.path ?: name,
                        name = name,
                        accent = accent,
                        unread = unread,
                        count = list.size,
                        open = isOpen,
                        onToggle = { expanded = if (isOpen) "" else name },
                    )
                    if (isOpen) {
                        Row(Modifier.fillMaxWidth().padding(start = 30.dp, end = 8.dp)) {
                            // A hairline guides the eye from the project down its chats.
                            Box(Modifier.width(1.dp).fillMaxHeight().background(theme.border.copy(alpha = 0.5f))) {}
                            Column(Modifier.weight(1f).padding(start = 6.dp)) {
                            if (list.isEmpty()) {
                                Text(
                                    t("Ingen samtaler i dette prosjektet", "No chats in this project"),
                                    color = theme.muted.copy(alpha = 0.8f), fontSize = 11.5.sp,
                                    modifier = Modifier.padding(start = 8.dp, top = 2.dp, bottom = 6.dp),
                                )
                            }
                            list.take(10).forEach { session ->
                                SessionRow(
                                    vm, session,
                                    active = session.file == vm.activeFile,
                                    showProject = false,
                                    onOpen = { onGo("chat") },
                                )
                            }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
        SidebarFooter(theme, screen, onGo, onSettings, onPalette)
    }
}

@Composable
private fun ProjectLine(
    vm: ChatViewModel,
    theme: ThemeSpec,
    path: String,
    name: String,
    accent: Color,
    unread: Int,
    count: Int,
    open: Boolean,
    onToggle: () -> Unit,
) {
    val source = rowHover()
    val hovered by source.collectIsHoveredAsState()
    var renaming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    if (renaming) RenameProjectDialog(vm = vm, path = path, current = name) { renaming = false }
    if (removing) RemoveProjectDialog(vm = vm, path = path, name = name) { removing = false }
    val renameLabel = t("Endre navn", "Rename")
    val removeLabel = t("Fjern fra listen", "Remove from list")
    ContextMenuArea(items = {
        listOf(
            ContextMenuItem(renameLabel) { renaming = true },
            ContextMenuItem(removeLabel) { removing = true },
        )
    }) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    open -> theme.raised.copy(alpha = 0.55f)
                    hovered -> theme.raised.copy(alpha = 0.35f)
                    else -> Color.Transparent
                },
            )
            .hoverable(source).clickable(onClick = onToggle)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(accent))
        Spacer(Modifier.width(9.dp))
        Text(
            name,
            color = theme.ink.copy(alpha = 0.92f),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (unread > 0) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(theme.brand))
            Spacer(Modifier.width(6.dp))
        }
        Text("$count", color = theme.muted.copy(alpha = 0.75f), fontSize = 11.5.sp)
        Spacer(Modifier.width(8.dp))
        Icon(
            if (open) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = theme.muted.copy(alpha = 0.6f),
            modifier = Modifier.size(14.dp),
        )
    }
    }
}

/** 3. Command field, pinned project tiles, active chats, bridge status. */
@Composable
internal fun SidebarWorkbench(
    vm: ChatViewModel,
    screen: String,
    onGo: (String) -> Unit,
    onNew: () -> Unit,
    onSettings: () -> Unit,
    onPalette: () -> Unit,
    onNewProject: () -> Unit,
) {
    val theme = vm.theme
    val byProject = remember(vm.sessions) { vm.sessions.groupBy { it.projectName } }
    val activeProject = remember(vm.activeFile, vm.sessions) {
        vm.sessions.firstOrNull { it.file == vm.activeFile }?.projectName.orEmpty()
    }
    val tiles = remember(vm.projects, byProject, activeProject) {
        val named = vm.projects.map { it.name } + byProject.keys.filter { name -> name !in vm.projects.map { it.name } }
        (listOfNotNull(activeProject.takeIf { it.isNotBlank() }) + named)
            .distinct()
            .sortedByDescending { byProject[it].orEmpty().maxOfOrNull { session -> session.updatedAt } ?: 0L }
            .take(4)
    }
    val recent = remember(vm.sessions) { vm.sessions.sortedByDescending { it.updatedAt }.take(5) }

    Column(Modifier.width(SidebarWidthDp).fillMaxHeight()) {
        Spacer(Modifier.height(38.dp))
        SidebarHead(vm, onNew, onPalette, withSearch = false)
        Spacer(Modifier.height(2.dp))
        CommandField(theme, onPalette)
        Spacer(Modifier.height(6.dp))
        SectionLabel(t("FESTEDE PROSJEKTER", "PINNED PROJECTS"), theme)
        tiles.chunked(2).forEach { row ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { name ->
                    ProjectTile(
                        vm = vm,
                        name = name,
                        count = byProject[name].orEmpty().size,
                        unread = byProject[name].orEmpty().count { vm.isUnread(it) },
                        active = name == activeProject,
                        modifier = Modifier.weight(1f),
                    ) {
                        val project = vm.projects.firstOrNull { it.name == name }
                        if (project != null) vm.newSession(project.path) else onPalette()
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(top = 2.dp)) {
            item { SectionLabel(t("AKTIVE SAMTALER", "ACTIVE CHATS"), theme) }
            items(recent) { session ->
                SessionRow(vm, session, active = session.file == vm.activeFile, showProject = true, onOpen = { onGo("chat") })
            }
            if (recent.isEmpty()) {
                item {
                    Text(
                        t("Ingen samtaler ennå", "No chats yet"),
                        color = theme.muted, fontSize = 12.5.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clickable { onPalette() },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t("Se alle ${vm.sessions.size}", "See all ${vm.sessions.size}"), color = theme.brand, fontSize = 12.sp)
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = theme.brand, modifier = Modifier.size(14.dp))
                }
            }
        }
        StatusLine(vm, onSettings)
        SidebarFooter(theme, screen, onGo, onSettings, onPalette)
    }
}
