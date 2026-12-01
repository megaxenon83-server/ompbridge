package net.nimay.chatompomp.desktop

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.outlined.Folder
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
 * The three alternative sidebar layouts (Settings → Layout). They reuse the
 * header/footer, the session and project rows and the palette from the classic
 * sidebar, so opening chats, unread markers, hover and keyboard shortcuts behave
 * identically — only order and density change.
 */

// ---------------------------------------------------------------- shared bits

@Composable
private fun HeadIcon(icon: ImageVector, label: String, theme: ThemeSpec, onClick: () -> Unit) {
    val source = rowHover()
    val hovered by source.collectIsHoveredAsState()
    Box(
        Modifier.size(30.dp).clip(RoundedCornerShape(8.dp))
            .background(if (hovered) theme.raised else Color.Transparent)
            .hoverable(source).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = if (hovered) theme.ink else theme.muted, modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun SidebarHead(vm: ChatViewModel, onNew: () -> Unit, onPalette: () -> Unit) {
    val theme = vm.theme
    Row(
        Modifier.fillMaxWidth().height(44.dp).padding(start = 16.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("OMP", color = theme.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
        Spacer(Modifier.weight(1f))
        HeadIcon(Icons.Filled.Search, t("Søk", "Search"), theme) { onPalette() }
        HeadIcon(Icons.Filled.Add, t("Ny samtale", "New chat"), theme) { onNew() }
    }
}

@Composable
private fun FilterRow(text: String, trailing: String, theme: ThemeSpec, onClick: () -> Unit) {
    val source = rowHover()
    val hovered by source.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(theme.raised.copy(alpha = if (hovered) 1f else 0.6f))
            .hoverable(source).clickable(onClick = onClick)
            .padding(start = 10.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Folder, contentDescription = null, tint = theme.muted, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = theme.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (trailing.isNotBlank()) {
            Spacer(Modifier.width(6.dp))
            Text("· $trailing", color = theme.muted.copy(alpha = 0.65f), fontSize = 11.sp)
        }
        Spacer(Modifier.weight(1f))
        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = theme.muted.copy(alpha = 0.6f), modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun CommandField(theme: ThemeSpec, onClick: () -> Unit) {
    val source = rowHover()
    val hovered by source.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(38.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(theme.raised.copy(alpha = if (hovered) 1f else 0.65f))
            .hoverable(source).clickable(onClick = onClick)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, contentDescription = null, tint = theme.muted, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(8.dp))
        Text(t("Søk eller hopp til …", "Search or jump to …"), color = theme.muted, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.weight(1f))
        Text("Ctrl+K", color = theme.muted.copy(alpha = 0.5f), fontSize = 10.sp)
    }
}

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
    Column(
        modifier.height(58.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    active -> theme.brand.copy(alpha = 0.14f)
                    hovered -> theme.raised
                    else -> theme.raised.copy(alpha = 0.5f)
                },
            )
            .hoverable(source).clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(theme.brand.copy(alpha = 0.85f)))
            Spacer(Modifier.width(7.dp))
            Text(
                name,
                color = if (active) theme.ink else theme.muted,
                fontSize = 11.sp,
                fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (unread > 0) {
                Spacer(Modifier.width(5.dp))
                Box(Modifier.size(5.dp).clip(CircleShape).background(theme.brand))
            }
        }
        Text(
            when (count) {
                0 -> t("Tom", "Empty")
                1 -> t("1 samtale", "1 chat")
                else -> t("$count samtaler", "$count chats")
            },
            color = theme.muted.copy(alpha = 0.7f),
            fontSize = 10.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun StatusLine(vm: ChatViewModel) {
    val theme = vm.theme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(if (vm.connected) theme.add else theme.danger))
        Spacer(Modifier.width(7.dp))
        Text(
            if (vm.bridgeVersion.isNotBlank()) "Bridge ${vm.bridgeVersion}" else t("Bridge", "Bridge"),
            color = theme.muted.copy(alpha = 0.75f), fontSize = 10.5.sp, maxLines = 1,
        )
    }
}

// ------------------------------------------------------------------- variants

/** One calm list; the project is a filter on top. */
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

    Column(Modifier.width(Ui.SidebarWidth).fillMaxHeight()) {
        Spacer(Modifier.height(44.dp))
        SidebarHead(vm, onNew, onPalette)
        Spacer(Modifier.height(2.dp))
        Box {
            FilterRow(
                text = filter ?: t("Alle prosjekter", "All projects"),
                trailing = "",
                theme = theme,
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
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(top = 2.dp)) {
            groups.forEach { (label, list) ->
                item { SectionLabel(label, theme) }
                items(list) { session ->
                    SessionRow(vm, session, active = session.file == vm.activeFile, onOpen = { onGo("chat") })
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

/** The project is the entry point and unfolds with its chats. */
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
    val recent = remember(vm.sessions) { vm.sessions.sortedByDescending { it.updatedAt }.take(2) }
    val projects = remember(vm.projects, byProject) {
        val known = vm.projects.map { it.name }
        vm.projects.map { it.name } + byProject.keys.filter { it !in known }.sorted()
    }

    Column(Modifier.width(Ui.SidebarWidth).fillMaxHeight()) {
        Spacer(Modifier.height(44.dp))
        SidebarHead(vm, onNew, onPalette)
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(top = 2.dp)) {
            if (recent.isNotEmpty()) {
                item { SectionLabel(t("NYLIG", "RECENT"), theme) }
                items(recent) { session ->
                    SessionRow(vm, session, active = session.file == vm.activeFile, onOpen = { onGo("chat") })
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        t("PROSJEKTER", "PROJECTS"),
                        color = theme.muted, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.8.sp, modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).clickable { onNewProject() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = t("Nytt prosjekt", "New project"), tint = theme.muted, modifier = Modifier.size(14.dp))
                    }
                }
            }
            items(projects) { name ->
                val sessions = byProject[name].orEmpty().sortedByDescending { it.updatedAt }
                val unread = sessions.count { vm.isUnread(it) }
                val isOpen = expanded == name
                val source = rowHover()
                val hovered by source.collectIsHoveredAsState()
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 1.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(
                                when {
                                    isOpen -> theme.raised.copy(alpha = 0.75f)
                                    hovered -> theme.raised.copy(alpha = 0.5f)
                                    else -> Color.Transparent
                                },
                            )
                            .hoverable(source)
                            .clickable { expanded = if (isOpen) "" else name }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.Folder, contentDescription = null, tint = theme.muted, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            name,
                            color = if (isOpen) theme.ink else theme.muted,
                            fontSize = 12.5.sp,
                            fontWeight = if (isOpen) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (unread > 0) {
                            Box(Modifier.size(16.dp).clip(CircleShape).background(theme.brand), contentAlignment = Alignment.Center) {
                                Text(unread.toString(), color = theme.onBrand, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                            }
                        } else if (!isOpen && sessions.isNotEmpty()) {
                            Text(sessions.size.toString(), color = theme.muted.copy(alpha = 0.7f), fontSize = 11.sp)
                        }
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            if (isOpen) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = theme.muted.copy(alpha = 0.6f),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    if (isOpen) {
                        Column(Modifier.padding(start = 26.dp, end = 8.dp, bottom = 4.dp)) {
                            if (sessions.isEmpty()) {
                                Text(
                                    t("Ingen samtaler i dette prosjektet", "No chats in this project"),
                                    color = theme.muted.copy(alpha = 0.8f), fontSize = 11.5.sp,
                                    modifier = Modifier.padding(start = 10.dp, top = 4.dp, bottom = 6.dp),
                                )
                            }
                            sessions.take(8).forEach { session ->
                                SessionRow(vm, session, active = session.file == vm.activeFile, onOpen = { onGo("chat") })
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

/** Command field, pinned project tiles, active chats, bridge status. */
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
    val tiles = remember(vm.projects, byProject) {
        val known = vm.projects.map { it.name }
        (vm.projects.map { it.name } + byProject.keys.filter { it !in known }.sorted())
            .sortedByDescending { name -> byProject[name].orEmpty().maxOfOrNull { it.updatedAt } ?: 0L }
            .take(4)
    }
    val recent = remember(vm.sessions) { vm.sessions.sortedByDescending { it.updatedAt }.take(5) }

    Column(Modifier.width(Ui.SidebarWidth).fillMaxHeight()) {
        Spacer(Modifier.height(44.dp))
        Row(Modifier.fillMaxWidth().height(40.dp).padding(start = 16.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("OMP", color = theme.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
            Spacer(Modifier.weight(1f))
            HeadIcon(Icons.Filled.Add, t("Ny samtale", "New chat"), theme) { onNew() }
        }
        Spacer(Modifier.height(4.dp))
        CommandField(theme, onPalette)
        Spacer(Modifier.height(4.dp))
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
                        active = false,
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
                SessionRow(vm, session, active = session.file == vm.activeFile, onOpen = { onGo("chat") })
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
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clickable { onPalette() },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t("Se alle ${vm.sessions.size}", "See all ${vm.sessions.size}"), color = theme.brand, fontSize = 12.sp)
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = theme.brand, modifier = Modifier.size(14.dp))
                }
            }
        }
        StatusLine(vm)
        SidebarFooter(theme, screen, onGo, onSettings, onPalette)
    }
}
