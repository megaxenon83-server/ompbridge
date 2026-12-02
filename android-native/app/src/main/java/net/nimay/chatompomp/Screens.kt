package net.nimay.chatompomp

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.activity.compose.BackHandler
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ContentCopy
import kotlinx.coroutines.delay
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Button
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ pairing

@Composable
fun PairingScreen(vm: AppViewModel, onPaired: () -> Unit = {}, onBack: (() -> Unit)? = null) {
    var link by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    if (scanning) {
        QrScanner(
            onFound = { text ->
                scanning = false
                scope.launch { vm.pair(text).onSuccess { onPaired() }.onFailure { vm.reportError(it.message ?: "Paring feilet.") } }
            },
            onCancel = { scanning = false },
        )
        return
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (onBack != null) {
            Row(Modifier.fillMaxWidth().padding(12.dp)) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("Tilbake", "Back")) }
            }
        }
        Column(
            Modifier.fillMaxSize().padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primary) {
                Text("O", modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary)
            }
            Spacer(Modifier.height(18.dp))
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Åpne OMP Desktop, vis QR-koden (eller kopier paringslenken) og lim den inn her.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(20.dp))
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth().clickable { scanning = true },
            ) {
                Box(Modifier.padding(vertical = 15.dp), contentAlignment = Alignment.Center) {
                    Text("Skann QR-kode", fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.height(22.dp))
            BasicTextField(
                value = link,
                onValueChange = { link = it },
                singleLine = false,
                textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                    .padding(14.dp),
                decorationBox = { inner ->
                    if (link.isBlank()) Text("chatomp://pair/…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    inner()
                },
            )
            Spacer(Modifier.height(14.dp))
            if (vm.error.isNotBlank()) {
                Text(vm.error ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth().clickable {
                    if (link.isNotBlank() && !working) {
                        working = true
                        scope.launch {
                            vm.pair(link.trim()).onSuccess { onPaired() }
                            working = false
                        }
                    }
                },
            ) {
                Box(Modifier.padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
                    if (working) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text("Koble til", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(
                "v" + BuildConfig.VERSION_NAME,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ------------------------------------------------------------------ main app

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainApp(vm: AppViewModel) {
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showNewChat by remember { mutableStateOf(false) }
    var showPcs by remember { mutableStateOf(false) }
    var showAddPc by remember { mutableStateOf(false) }
    var screen by remember { mutableStateOf("chat") }
    LaunchedEffect(Unit) { vm.refresh() }
    LaunchedEffect(screen) { if (screen != "chat") vm.dismissError() }
    vm.approval?.let { ApprovalDialog(vm, it) }
    // Rutiner (fase 16a): overlegget ligger over alle skjermer, også verktøyene.
    vm.routineRun?.let { RoutineRunOverlay(vm, it) }
    vm.diffText?.let { text ->
        DiffScreen(vm.diffTitle, text) { vm.closeDiff() }
        return
    }


    val screenParent = when (screen) {
        "sources", "routine" -> "routines"
        "files", "git", "terminal", "devices", "wol" -> "tools"
        "diagnostics" -> "settings"
        else -> "chat"
    }
    BackHandler(
        enabled = vm.diffText != null || showNewChat || showPcs || showAddPc ||
            screen != "chat" || drawerState.isOpen,
    ) {
        when {
            vm.diffText != null -> vm.closeDiff()
            showAddPc -> showAddPc = false
            showPcs -> showPcs = false
            showNewChat -> showNewChat = false
            screen != "chat" -> screen = screenParent
            else -> scope.launch { drawerState.close() }
        }
    }
    if (showAddPc) {
        PairingScreen(vm, onPaired = { showAddPc = false }, onBack = { showAddPc = false })
        return
    }

    if (vm.turnBusyNotice.isNotBlank()) {
        // A model switch is not a running answer: say so, and do not offer Stopp
        // for something the user cannot stop from here.
        val switchingModel = vm.turnBusyNotice.contains("modellbytt", ignoreCase = true)
        AlertDialog(
            onDismissRequest = { vm.dismissTurnBusyNotice() },
            title = {
                Text(
                    if (switchingModel) t("Bytter modell", "Switching model")
                    else t("OMP jobber fortsatt", "OMP is still working"),
                )
            },
            text = { Text(vm.turnBusyNotice) },
            confirmButton = {
                if (!switchingModel) {
                    TextButton(onClick = { vm.stop(); vm.dismissTurnBusyNotice() }) { Text(t("Stopp", "Stop")) }
                }
            },
            dismissButton = {
                TextButton(onClick = { vm.dismissTurnBusyNotice() }) { Text(t("Lukk", "Close")) }
            },
        )
    }

    when (screen) {
        "routines" -> {
            RoutinesScreen(vm, onBack = { screen = "chat" }, onOpen = { id ->
                vm.openRoutine(id)
                screen = "routine"
            }, onSources = { screen = "sources" })
            return
        }
        "sources" -> {
            SourcesScreen(vm, onBack = { screen = "routines" })
            return
        }
        "routine" -> {
            RoutineDetailScreen(vm, onBack = { screen = "routines" })
            return
        }
        "plugins" -> { PluginsScreen(vm, onBack = { screen = "chat" }); return }
        "projects" -> { ProjectsScreen(vm, onBack = { screen = "chat" }); return }
        "providers" -> { ProvidersScreen(vm, onBack = { screen = "chat" }); return }
        "settings" -> { SettingsScreen(vm, onBack = { screen = "chat" }, onOpenPlugins = { screen = "plugins" }, onOpenDiagnostics = { screen = "diagnostics" }); return }
        "tools" -> { ToolsScreen(vm = vm, onBack = { screen = "chat" }, onOpen = { screen = it }); return }
        "diagnostics" -> { DiagnosticsScreen(vm, onBack = { screen = "settings" }); return }
        "files" -> { FilesScreen(vm, onBack = { screen = "tools" }); return }
        "git" -> { GitScreen(vm, onBack = { screen = "tools" }); return }
        "terminal" -> { TerminalScreen(vm, onBack = { screen = "tools" }); return }
        "devices" -> { DevicesScreen(vm, onBack = { screen = "tools" }); return }
        "wol" -> { WolScreen(vm, onBack = { screen = "tools" }); return }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        // A light scrim left the chat's + button visible beside the drawer.
        scrimColor = Color.Black.copy(alpha = 0.72f),
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.colorScheme.surface,
            ) {
                DrawerContent(vm, drawerState, scope, onOpenScreen = { screen = it }, onNewChat = { showNewChat = true }, onPcs = { showPcs = true })
            }
        },
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Filled.Menu, contentDescription = "Samtaler")
                        }
                    },
                    title = {
                        Column {
                            Text(
                                vm.activeTitle.ifBlank { stringResource(R.string.app_name) },
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val project = vm.activeCwd.trimEnd('\\', '/').split('\\', '/').lastOrNull().orEmpty()
                            if (project.isNotBlank()) Text(project, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    actions = {
                        IconButton(onClick = { vm.regenerate() }, enabled = !vm.busy && vm.messages.any { it.role == "user" }) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Regenerer")
                        }
                        // Hidden while the drawer is open: it is narrower than the screen and
                        // the + used to peek out beside it.
                        if (!drawerState.isOpen) {
                            IconButton(onClick = { vm.loadProjects(); showNewChat = true }) {
                                Icon(Icons.Filled.Add, contentDescription = "Ny samtale")
                            }
                        }
                    },
                )
            },
            bottomBar = { ComposerBar(vm, onOpenPlugins = { screen = "plugins" }) },
        ) { padding ->
            Column(Modifier.padding(padding)) {
                if (vm.pairingExpired) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
                            .clickable { showAddPc = true },
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(t("Paringen er utløpt", "Pairing expired"), style = MaterialTheme.typography.titleSmall)
                                Text(t("Skann QR-koden på nytt for å koble til PC-en.", "Scan the QR code again to reconnect."), style = MaterialTheme.typography.bodySmall)
                            }
                            Text(t("Skann QR", "Scan QR"), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                ChatList(vm, Modifier.weight(1f))
            }
        }
    }

    if (showNewChat) NewChatSheet(vm, onDismiss = { showNewChat = false })
    if (showPcs) PcDialog(vm, onDismiss = { showPcs = false }, onAdd = { showPcs = false; showAddPc = true })
}

@Composable
internal fun sessionGroup(updatedAt: Long): String {
    val now = System.currentTimeMillis()
    val day = 86_400_000L
    return when {
        updatedAt >= now - day -> "I dag"
        updatedAt >= now - 2 * day -> "I går"
        updatedAt >= now - 7 * day -> "Siste 7 dager"
        else -> "Eldre"
    }
}

@Composable
private fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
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

@Composable
private fun relativeTime(ts: Long): String {
    if (ts <= 0) return ""
    val diff = System.currentTimeMillis() - ts
    return when {
        diff < 60_000 -> "nå"
        diff < 3_600_000 -> "${diff / 60_000} min"
        diff < 86_400_000 -> "${diff / 3_600_000} t"
        diff < 7 * 86_400_000L -> "${diff / 86_400_000} d"
        else -> java.text.SimpleDateFormat("dd.MM", java.util.Locale.getDefault()).format(java.util.Date(ts))
    }
}

@Composable
private fun SidebarIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(21.dp))
        Spacer(Modifier.height(3.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 9.sp,
            maxLines = 1,
        )
    }
}

/**
  * One chat row in the mockup style: title on top, then «project · time» where
  * the project keeps the colour it has everywhere else. The actions moved from a
  * visible ⋯ button to a long press, so the row matches the design.
  */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun SessionRow(
    vm: AppViewModel,
    session: SessionInfo,
    showProject: Boolean,
    menuFor: String?,
    onMenu: (String?) -> Unit,
    onRename: (SessionInfo) -> Unit,
    onDelete: (SessionInfo) -> Unit,
    onCloseDrawer: () -> Unit,
) {
    val unread = vm.isUnread(session)
    val working = session.activity == "working"
    val active = session.file == vm.activeFile
    val accent = projectAccent(session.projectName)
    Box {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 1.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (active) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f) else Color.Transparent)
                .combinedClickable(
                    onClick = { vm.openSession(session); onCloseDrawer() },
                    onLongClick = { onMenu(session.file) },
                )
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (working || unread) {
                Box(
                    Modifier.size(7.dp).clip(CircleShape)
                        .background(if (working) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary),
                )
                Spacer(Modifier.width(9.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    session.title.ifBlank { t("Ny samtale", "New chat") },
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 14.5.sp,
                    fontWeight = if (active || unread) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (showProject) {
                        Text(
                            session.projectName,
                            color = accent,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        (if (showProject) " · " else "") + relativeShort(session.updatedAt),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                        fontSize = 11.5.sp,
                        maxLines = 1,
                    )
                }
            }
        }
        DropdownMenu(expanded = menuFor == session.file, onDismissRequest = { onMenu(null) }) {
            DropdownMenuItem(
                text = { Text(if (session.file in vm.pinned) "Løsne" else "Fest") },
                onClick = { vm.togglePin(session.file); onMenu(null) },
            )
            DropdownMenuItem(text = { Text(t("Endre navn", "Rename")) }, onClick = { onRename(session); onMenu(null) })
            DropdownMenuItem(
                text = { Text(t("Merk som lest", "Mark as read")) },
                onClick = { vm.markSeen(session.file, session.messageCount); onMenu(null) },
            )
            DropdownMenuItem(text = { Text(t("Arkiver", "Archive")) }, onClick = { vm.archiveSession(session.file, true); onMenu(null) })
            DropdownMenuItem(text = { Text(t("Slett", "Delete")) }, onClick = { onDelete(session); onMenu(null) })
        }
    }
}
@Composable
private fun DrawerContent(
    vm: AppViewModel,
    drawerState: androidx.compose.material3.DrawerState,
    scope: kotlinx.coroutines.CoroutineScope,
    onOpenScreen: (String) -> Unit,
    onNewChat: () -> Unit,
    onPcs: () -> Unit,
) {
    var menuFor by remember { mutableStateOf<String?>(null) }
    var renameTarget by remember { mutableStateOf<SessionInfo?>(null) }
    var renameProjectTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var removeProjectTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var deleteTarget by remember { mutableStateOf<SessionInfo?>(null) }
    val closeDrawer: () -> Unit = { scope.launch { drawerState.close() } }

    when (vm.drawerLayout) {
        SidebarLayout.KLASSISK -> DrawerClassic(vm, drawerState, scope, onOpenScreen, onNewChat, onPcs)
        SidebarLayout.LISTE -> DrawerList(vm, closeDrawer, onNewChat, onPcs, onOpenScreen, menuFor, { menuFor = it }, { renameTarget = it }, { deleteTarget = it })
        SidebarLayout.PROSJEKT -> DrawerProjectFirst(vm, closeDrawer, onNewChat, onPcs, onOpenScreen, menuFor, { menuFor = it }, { renameTarget = it }, { deleteTarget = it },
            onRenameProject = { path, name -> renameProjectTarget = path to name },
            onRemoveProject = { path, name -> removeProjectTarget = path to name })
        SidebarLayout.ARBEIDSBENK -> DrawerWorkbench(vm, closeDrawer, onNewChat, onPcs, onOpenScreen, menuFor, { menuFor = it }, { renameTarget = it }, { deleteTarget = it })
    }

    renameTarget?.let { target ->
        var name by remember(target.file) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(t("Endre navn", "Rename")) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(t("Navn", "Name")) }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = { vm.renameSession(target.file, name); renameTarget = null }, enabled = name.isNotBlank()) {
                    Text(t("Lagre", "Save"))
                }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text(t("Avbryt", "Cancel")) } },
        )
    }
    renameProjectTarget?.let { (path, current) ->
        var projectName by remember(path) { mutableStateOf(current) }
        AlertDialog(
            onDismissRequest = { renameProjectTarget = null },
            title = { Text(t("Endre navnet på prosjektet", "Rename the project")) },
            text = {
                Column {
                    OutlinedTextField(
                        value = projectName,
                        onValueChange = { projectName = it },
                        label = { Text(t("Navn", "Name")) },
                        singleLine = true,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(t("Mappen på PC-en beholder navnet sitt.", "The folder on the PC keeps its name."), fontSize = 11.5.sp)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { vm.renameProjectByPath(path, projectName.trim()); renameProjectTarget = null },
                    enabled = projectName.isNotBlank(),
                ) { Text(t("Lagre", "Save")) }
            },
            dismissButton = { TextButton(onClick = { renameProjectTarget = null }) { Text(t("Avbryt", "Cancel")) } },
        )
    }
    removeProjectTarget?.let { (path, name) ->
        AlertDialog(
            onDismissRequest = { removeProjectTarget = null },
            title = { Text(t("Fjerne prosjektet?", "Remove the project?")) },
            text = {
                Text(
                    t(
                        "«$name» forsvinner fra listen i appen. Mappen og filene på PC-en blir ikke rørt.",
                        "\"$name\" disappears from the list. The folder and files on the PC are left alone.",
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = { vm.removeProjectByPath(path); removeProjectTarget = null }) { Text(t("Fjern", "Remove")) }
            },
            dismissButton = { TextButton(onClick = { removeProjectTarget = null }) { Text(t("Avbryt", "Cancel")) } },
        )
    }
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(t("Slette samtalen?", "Delete this chat?")) },
            text = { Text("«" + target.title + "» flyttes til papirkurven på PC-en.") },
            confirmButton = {
                TextButton(onClick = { vm.deleteSession(target.file); deleteTarget = null }) {
                    Text(t("Slett", "Delete"))
                }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text(t("Avbryt", "Cancel")) } },
        )
    }
}

/** The drawer the app shipped with before Settings → Layout existed. */
@Composable
private fun DrawerClassic(
    vm: AppViewModel,
    drawerState: androidx.compose.material3.DrawerState,
    scope: kotlinx.coroutines.CoroutineScope,
    onOpenScreen: (String) -> Unit,
    onNewChat: () -> Unit,
    onPcs: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var projectFilter by remember { mutableStateOf<String?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var renameTarget by remember { mutableStateOf<SessionInfo?>(null) }
    var deleteTarget by remember { mutableStateOf<SessionInfo?>(null) }
    val openScreen: (String) -> Unit = { target ->
        scope.launch { drawerState.close() }
        onOpenScreen(target)
    }

    val projects = vm.sessions.map { it.projectName }.distinct().sorted()
    val filtered = vm.sessions.filter {
        (projectFilter == null || it.projectName == projectFilter) &&
            (query.isBlank() || it.title.contains(query, true))
    }
    val working = filtered.filter { it.activity == "working" }
    val unread = filtered.filter { it.activity != "working" && vm.isUnread(it) }
    val pinnedList = filtered.filter { it.activity != "working" && !vm.isUnread(it) && it.file in vm.pinned }
    val rest = filtered.filter { it.activity != "working" && !vm.isUnread(it) && it.file !in vm.pinned }
    val grouped = rest.groupBy { sessionGroup(it.updatedAt) }
    val sections = buildList<Pair<String, List<SessionInfo>>> {
        if (working.isNotEmpty()) add("AKTIVE" to working)
        if (unread.isNotEmpty()) add("ULESTE SVAR" to unread)
        if (pinnedList.isNotEmpty()) add("FESTET" to pinnedList)
        for (label in listOf("I dag", "I går", "Siste 7 dager", "Eldre")) {
            grouped[label]?.let { add(label.uppercase() to it) }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("OMP", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onPcs) { Text(t("PC-er", "PCs")) }
        }
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.fillMaxWidth().clickable {
                scope.launch { drawerState.close() }
                onNewChat()
            },
        ) {
            Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.Center) {
                Text(t("+  Ny samtale", "+  New chat"), color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.SemiBold)
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(t("Søk i samtaler", "Search chats")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            LazyRow(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp),
            ) {
                item { ChoiceChip(t("Alle", "All"), projectFilter == null) { projectFilter = null } }
                items(projects) { name ->
                    ChoiceChip(name, projectFilter == name) {
                        projectFilter = if (projectFilter == name) null else name
                    }
                }
            }
            TextButton(onClick = { vm.loadRegistry(); onOpenScreen("projects") }) { Text(t("Prosjekter", "Projects")) }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            for ((label, list) in sections) {
                item(key = "h-$label") {
                    Text(
                        when (label) {
                            "AKTIVE" -> t("AKTIVE", "ACTIVE")
                            "ULESTE SVAR" -> t("ULESTE SVAR", "UNREAD")
                            "FESTET" -> t("FESTET", "PINNED")
                            "I DAG" -> t("I DAG", "TODAY")
                            "I GÅR" -> t("I GÅR", "YESTERDAY")
                            "SISTE 7 DAGER" -> t("SISTE 7 DAGER", "LAST 7 DAYS")
                            "ELDRE" -> t("ELDRE", "OLDER")
                            else -> label
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
                    )
                }
                items(list, key = { it.file }) { session ->
                    SessionRow(
                        vm = vm,
                        session = session,
                        showProject = projectFilter == null,
                        menuFor = menuFor,
                        onMenu = { menuFor = it },
                        onRename = { renameTarget = it },
                        onDelete = { deleteTarget = it },
                        onCloseDrawer = { scope.launch { drawerState.close() } },
                    )
                }
            }
            if (sections.isEmpty()) {
                item {
                    Text(
                        "Ingen samtaler ennå.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
            if (unread.isNotEmpty()) {
                item {
                    TextButton(onClick = { vm.markAllRead() }) { Text(t("Merk alle som lest", "Mark all as read")) }
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 6.dp, bottom = 2.dp))
        Column(Modifier.fillMaxWidth()) {
            DrawerNavRow(Icons.Filled.PlayCircle, t("Rutiner", "Routines")) { openScreen("routines") }
            DrawerNavRow(Icons.Filled.Build, t("Verktøy", "Tools")) { openScreen("tools") }
            DrawerNavRow(Icons.Filled.Settings, t("Innstillinger", "Settings")) { openScreen("settings") }
        }
    }
}

// ------------------------------------------------------------------ chat

@Composable
private fun ChatList(vm: AppViewModel, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState()
    val tail = vm.messages.lastOrNull()
    LaunchedEffect(vm.messages.size, tail?.text?.length, tail?.thinking?.length) {
        if (vm.messages.isNotEmpty()) {
            val count = listState.layoutInfo.totalItemsCount
            if (count > 0) {
                val trailing = vm.turnCards.size + vm.projectChecks.size +
                    (if (vm.noticeText.isNotBlank()) 1 else 0) + (if (vm.error.isNotBlank()) 1 else 0)
                listState.scrollToItem((count - 1 - trailing).coerceAtLeast(0))
            }
        }
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 12.dp),
    ) {
        if (vm.activeFile.isBlank()) {
            item {
                Column(Modifier.fillMaxWidth().padding(top = 60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(t("Hva bygger vi?", "What are we building?"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(t("Velg en samtale fra menyen for å begynne.", "Pick a chat from the menu to begin."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (vm.loopGuardText.isNotBlank()) {
            item {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.12f)).padding(12.dp),
                ) {
                    Text(vm.loopGuardText, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (vm.loopGuardCanRetry) TextButton(onClick = { vm.retryLast() }) { Text(t("Prøv igjen", "Retry")) }
                        TextButton(onClick = { vm.clearLoopGuard() }) { Text(t("Lukk", "Dismiss")) }
                    }
                }
            }
        }
        if (vm.contextNoticeLevel.isNotBlank()) {
            item {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(vm.contextNoticeText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.compactContext() }) { Text(t("Komprimer", "Compact")) }
                }
            }
        }
        vm.updateTag?.let { tag ->
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Ny versjon $tag tilgjengelig", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = { vm.dismissUpdate() }) { Text("Lukk") }
                    }
                }
            }
        }
        vm.todoPhases?.let { phases -> item { TodoPanel(phases) } }
        itemsIndexed(vm.messages, key = { index, entry -> entry.id + "-" + entry.role + "-" + index }) { index, entry ->
            val prev = vm.messages.subList(0, index).lastOrNull { it.timestamp > 0 }
            if (entry.timestamp > 0 && (prev == null || dayKey(prev.timestamp) != dayKey(entry.timestamp))) {
                DaySeparator(dayLabel(entry.timestamp))
            }
            EntryRow(entry)
        }
        vm.turnCards.forEach { card -> item { TurnCard(vm, card) } }
        vm.projectChecks.forEach { check -> item { ProjectCheckRow(check) } }
        if (vm.noticeText.isNotBlank()) item { NoticeRow(vm, vm.noticeText) }
        if (vm.error.isNotBlank()) {
            item {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.error.copy(alpha = 0.12f)).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(vm.error, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall)
                    if (vm.error.contains("lokal modell jobber", ignoreCase = true)) {
                        TextButton(onClick = { vm.releaseGpu() }, enabled = vm.gpuReleaseState != "busy") {
                            Text(if (vm.gpuReleaseState == "busy") "Frigjør …" else "Frigjør")
                        }
                    }
                    if (vm.busy) {
                        TextButton(onClick = { vm.stop() }) { Text("Stopp") }
                    }
                    if (vm.error.contains("Konteksten er full", ignoreCase = true)) {
                        TextButton(onClick = {
                            vm.dismissError()
                            if (vm.activeCwd.isNotBlank()) vm.newSession(vm.activeCwd)
                        }) { Text("Ny samtale") }
                    }
                    TextButton(onClick = { vm.dismissError() }) { Text("Lukk") }
                }
            }
        }
    }
}

@Composable
private fun EntryRow(entry: Entry) {
    val clipboard = LocalClipboardManager.current
    when (entry.role) {
        "user" -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Column(horizontalAlignment = Alignment.End) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(0.86f),
                ) {
                    Text(entry.text, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
                if (entry.timestamp > 0) {
                    Text(
                        timeLabel(entry.timestamp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 3.dp, end = 4.dp),
                    )
                }
            }
        }
        "tool" -> ToolRow(entry)
        else -> Column(Modifier.fillMaxWidth()) {
            if (entry.thinking.isNotBlank()) {
                var userExpanded by remember(entry.id) { mutableStateOf<Boolean?>(null) }
                val showThinking = userExpanded ?: entry.streaming
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Row(
                            Modifier.fillMaxWidth().clickable { userExpanded = !showThinking },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (entry.streaming) "Resonnerer …" else "Resonnering",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "${entry.thinking.length} tegn",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                if (showThinking) "▾" else "▸",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 6.dp),
                            )
                        }
                        if (showThinking) {
                            Box(
                                Modifier
                                    .heightIn(max = 240.dp)
                                    .verticalScroll(rememberScrollState())
                                    .padding(top = 6.dp),
                            ) {
                                Text(
                                    entry.thinking,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            MarkdownText(entry.text)
            if (entry.text.isNotBlank()) {
                var copied by remember(entry.id) { mutableStateOf(false) }
                LaunchedEffect(copied) { if (copied) { delay(1500); copied = false } }
                IconButton(
                    onClick = {
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(entry.text))
                        copied = true
                    },
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                        contentDescription = t("Kopier", "Copy"),
                        tint = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp),
                    )
                }
                if (entry.timestamp > 0) {
                    Text(
                        timeLabel(entry.timestamp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
                    )
                }
            }
            if (entry.streaming) {
                Text("▍", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ToolRow(entry: Entry) {
    var open by remember { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().clickable { open = !open },
    ) {
        Column(Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    entry.toolName.ifBlank { "Verktøy" } + (entry.command.takeIf { it.isNotBlank() }?.let { " · " + it.lineSequence().first() } ?: ""),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (entry.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                if (entry.streaming) CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
            }
            if (open && entry.text.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(entry.text.take(4000), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun chatModeLabel(mode: String): String = when (mode) {
    "chat" -> "Chat"
    "plan" -> "Plan"
    else -> "Bygg"
}

// ------------------------------------------------------------------ composer

/** Fullskjerms tale-modus: orb, live tekst, modellvelger og avslutningsdialog. */
@Composable
fun VoiceOverlay(vm: AppViewModel) {
    val level = vm.assistantLevel
    var showModels by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                .padding(horizontal = 28.dp, vertical = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    onClick = { vm.loadModels(); showModels = true },
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            vm.assistantVoice.ifBlank { "Nimay" } + " · " + vm.activeModelName.ifBlank { "—" } +
                                " · " + vm.assistantContextPercent + " %",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(Icons.Filled.ExpandMore, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { vm.requestExitVoiceMode() }) {
                    Icon(Icons.Filled.Close, contentDescription = t("Avslutt tale", "End voice"))
                }
            }
            if (vm.assistantContextWarn > 0) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        onClick = { vm.startNewVoiceChat() },
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                    ) {
                        Text(
                            t("Ny samtale", "New chat"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        onClick = { vm.switchToCloudVoiceModel() },
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Text(
                            t("Bytt til sky", "Switch to cloud"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }
            if (!vm.assistantModelReady) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    onClick = { vm.switchVoiceModelSafely() },
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                ) {
                    Text(
                        t("Bytt til ", "Switch to ") + vm.voiceModel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
            if (vm.assistantUnloaded.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    t(
                        "OMP-modellen ble lastet ut for å gi plass til stemmen. Talemodellen under tar over når du snakker.",
                        "The OMP model was unloaded to make room for the voice. The voice model below takes over when you speak.",
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                VoiceOrb(
                    level = level,
                    phase = vm.assistantPhase,
                    brand = MaterialTheme.colorScheme.primary,
                    accent = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(280.dp),
                )
            }
            Spacer(Modifier.height(24.dp))
            Text(
                vm.assistantStep.ifBlank { t("Klar", "Ready") },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            val said = vm.draft.trim()
            if (said.isNotBlank()) {
                Text(
                    said,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { vm.requestExitVoiceMode() }) {
                Text(t("Avslutt tale", "End voice"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (showModels) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { showModels = false }) {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(vertical = 8.dp)) {
                    Text(
                        t("Hva skal svare mens du snakker?", "What should answer while you speak?"),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    )
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(vm.models.size) { index ->
                            val model = vm.models[index]
                            val name = model.optString("name").ifBlank { model.optString("id") }
                            val provider = model.optString("provider")
                            val modelId = model.optString("modelId").ifBlank { name }
                            val current = model.optString("id").equals(vm.voiceModel, true) || name.contains(vm.voiceModel, true)
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        vm.setVoiceModel(model)
                                        showModels = false
                                    }
                                    .padding(horizontal = 18.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(provider, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
    if (vm.assistantConfirmExit) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { vm.cancelExitVoiceMode() }) {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(20.dp)) {
                    Text(t("Avslutte tale?", "End voice mode?"), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(10.dp))
                    val model = vm.activeModelName.ifBlank { t("OMP-modellen", "the OMP model") }
                    Text(
                        t(
                            "Talemotoren lastes ut av VRAM. $model lastes inn igjen for OMP.",
                            "The voice engine is unloaded from VRAM. $model is loaded again for OMP.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (vm.assistantUnloaded.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            t("Lastet ut da du startet: ", "Unloaded when you started: ") + vm.assistantUnloaded.joinToString(", "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { vm.cancelExitVoiceMode() }) { Text(t("Bli i tale", "Stay")) }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { vm.confirmExitVoiceMode() }) { Text(t("Avslutt", "End")) }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantWave(vm: AppViewModel) {
    val level = vm.assistantLevel
    Row(verticalAlignment = Alignment.CenterVertically) {
        val weights = floatArrayOf(0.5f, 1f, 0.7f)
        weights.forEach { weight ->
            Box(
                Modifier.width(3.dp).height((4f + level * 14f * weight).dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.primary),
            )
            Spacer(Modifier.width(3.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComposerBar(vm: AppViewModel, onOpenPlugins: () -> Unit = {}) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && vm.activeCwd.isNotBlank()) {
            val bytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "vedlegg"
            if (bytes != null) vm.uploadAttachment(name, bytes)
        }
    }
    var showSettings by remember { mutableStateOf(false) }
    var showModels by remember { mutableStateOf(false) }
    var showThemes by remember { mutableStateOf(false) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.toggleAssistantMic()
    }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current

    Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = 10.dp, vertical = 4.dp)) {
        if (vm.attachments.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                vm.attachments.take(3).forEach { path ->
                    Surface(shape = RoundedCornerShape(999.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                        Text(
                            path.substringAfterLast('/'),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            maxLines = 1,
                        )
                    }
                }
                TextButton(onClick = { vm.clearAttachments() }) { Text("Fjern") }
            }
        }
        if (vm.contextWindow > 0) {
            val fraction = (vm.contextTokens.toFloat() / vm.contextWindow).coerceIn(0f, 1f)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val meterColor = when {
                    fraction >= 0.85f -> MaterialTheme.colorScheme.error
                    fraction >= 0.60f -> LocalThemeSpec.current.warn
                    else -> MaterialTheme.colorScheme.primary
                }
                Box(
                    Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Box(
                        Modifier.fillMaxWidth(fraction).fillMaxHeight()
                            .background(meterColor),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    formatTokens(vm.contextTokens) + " / " + formatTokens(vm.contextWindow) + " tok" +
                        (if (fraction >= 0.85f) " · " + (fraction * 100).toInt() + " %" else ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (fraction >= 0.85f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val metrics = vm.metricsLabel()
        val switching = vm.modelSwitchPercent in 0..99
        val working = vm.busy || switching
        val statusText = vm.modelSwitchText.ifBlank {
            // While a turn runs, the bridge's phase is the honest status (and it
            // already carries percent/tok/s). The engine metrics are the fallback
            // for models that report no phase at all.
            if (vm.busy) vm.stream.phase.ifBlank { metrics.ifBlank { "OMP arbeider" } } else metrics
        }
        if (statusText.isNotBlank()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (working) {
                    CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(13.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (working) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                )
                if (!working && vm.stream.tokensPerSecond > 0) {
                    Spacer(Modifier.width(8.dp))
                    Text("${vm.stream.tokensPerSecond.toInt()} tok/s", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        LaunchedEffect(vm.modelSwitchText) {
            val ready = vm.modelSwitchText.startsWith("Modell klar") || vm.modelSwitchText.startsWith("Skyen er klar")
            if (ready) { delay(2500); vm.clearModelSwitchText() }
        }
        if (vm.assistantStep.isNotBlank()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(7.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    vm.assistantStep,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        if (vm.assistantNotice.isNotBlank()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    vm.assistantNotice,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { vm.clearAssistantNotice() }) { Text("Lukk") }
            }
        }
        if (vm.ompMissing || vm.ompInstallBusy || vm.ompInstallError.isNotBlank()) {
            // Guided OMP installation: the PC has no agent yet, so the app offers
            // to download and install it there instead of sending the user to a
            // terminal. Progress follows the bridge's omp_install events.
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    if (vm.ompInstallError.isNotBlank() || vm.ompInstall != null) vm.ompInstallLabel()
                    else t("OMP mangler på PC-en. Appen kan installere det for deg.",
                        "OMP is missing on the PC. The app can install it for you."),
                    color = if (vm.ompInstallError.isNotBlank()) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                val percent = vm.ompInstallPercent()
                if (vm.ompInstallBusy) {
                    Spacer(Modifier.height(6.dp))
                    if (percent >= 0) {
                        LinearProgressIndicator(
                            progress = percent / 100f,
                            modifier = Modifier.fillMaxWidth().height(4.dp),
                        )
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp))
                    }
                }
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!vm.ompInstallBusy) {
                        TextButton(onClick = { vm.installOmp() }) {
                            Text(if (vm.ompInstallError.isNotBlank()) t("Prøv igjen", "Retry") else t("Installer OMP", "Install OMP"))
                        }
                    }
                    TextButton(onClick = { vm.dismissOmpInstall() }) { Text(t("Lukk", "Dismiss")) }
                }
            }
        }
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface,
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                val modelLabel = vm.activeModelName.substringAfterLast('/').ifBlank { t("Velg modell", "Choose model") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { picker.launch("image/*") }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Filled.Add, contentDescription = "Legg ved", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.weight(1f, fill = false).clickable { vm.loadModels(); showModels = true },
                    ) {
                        Text(
                            modelLabel,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }
                BasicTextField(
                    value = vm.draft,
                    onValueChange = { vm.updateDraft(it) },
                    maxLines = 6,
                    textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                    decorationBox = { inner ->
                        if (vm.draft.isBlank()) Text(t("Skriv en oppgave …", "Write a task …"), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
                        inner()
                    },
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ModeChip("Chat", vm.chatMode == "chat") { vm.chooseChatMode("chat") }
                    Spacer(Modifier.width(4.dp))
                    ModeChip("Plan", vm.chatMode == "plan") { vm.chooseChatMode("plan") }
                    Spacer(Modifier.width(4.dp))
                    ModeChip("Bygg", vm.chatMode == "build") { vm.chooseChatMode("build") }
                    Spacer(Modifier.weight(1f))
                    if (vm.assistantListening) {
                        AssistantWave(vm)
                        Spacer(Modifier.width(8.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(
                                if (vm.assistantListening) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                else MaterialTheme.colorScheme.surfaceVariant,
                            )
                            .clickable {
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                                    PackageManager.PERMISSION_GRANTED
                                ) {
                                    vm.toggleAssistantMic()
                                } else {
                                    micPermission.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Mic,
                            contentDescription = t("Snakk", "Speak"),
                            tint = if (vm.assistantListening) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .clickable {
                                if (vm.busy) vm.stop() else {
                                    vm.send(vm.draft)
                                    keyboard?.hide()
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (vm.busy) Icons.Filled.Clear else Icons.Filled.Send,
                            contentDescription = if (vm.busy) "Stopp" else "Send",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }

    if (showSettings) {
        val sheetState = rememberModalBottomSheetState()
        ModalBottomSheet(onDismissRequest = { showSettings = false }, sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text(t("Samtaleinnstillinger", "Chat settings"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(16.dp))
                Text("SPRÅK / LANGUAGE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceChip("Norsk", vm.lang == AppLang.NB) { vm.selectLang(AppLang.NB) }
                    ChoiceChip("English", vm.lang == AppLang.EN) { vm.selectLang(AppLang.EN) }
                }
                HorizontalDivider()
                Text(t("KONTEKST", "CONTEXT"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(t("Light context", "Light context"), modifier = Modifier.weight(1f))
                    Switch(checked = vm.chatLight, onCheckedChange = { vm.chooseChatLight(it) })
                }
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            showSettings = false
                            showThemes = true
                        }
                        .padding(vertical = 12.dp),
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
                    Text(
                        "›",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
                HorizontalDivider()
                Text(t("ARBEIDSMODUS", "WORK MODE"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp))
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (option in listOf("chat" to "Chat", "plan" to "Plan", "build" to "Bygg")) {
                        val selected = vm.chatMode == option.first
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.weight(1f).clickable { vm.chooseChatMode(option.first) },
                        ) {
                            Text(option.second, modifier = Modifier.padding(vertical = 9.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                HorizontalDivider()
                Text(t("UTVIDELSER", "EXTENSIONS"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp))
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { showSettings = false; onOpenPlugins() }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t("Plugins og skills", "Plugins and skills"), modifier = Modifier.weight(1f))
                    Text("›", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider(Modifier.padding(top = 12.dp))
                Text(
                    stringResource(R.string.app_name) + " · v" + BuildConfig.VERSION_NAME,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Spacer(Modifier.height(20.dp))
            }
        }
    }
    if (showModels) ModelSheet(vm, onDismiss = { showModels = false })
    if (showThemes) ThemeSheet(vm, onDismiss = { showThemes = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelSheet(vm: AppViewModel, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState()
    var missingKey by remember { mutableStateOf<org.json.JSONObject?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp).verticalScroll(rememberScrollState())) {
            Text(t("Velg modell", "Choose model"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            if (vm.models.isEmpty()) {
                Text("Henter modeller …", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            LazyColumn(Modifier.heightIn(max = 300.dp)) {
                items(vm.models) { model ->
                    val provider = model.optString("provider")
                    val id = model.optString("id")
                    val name = model.optString("name").ifBlank { id }
                    val current = name == vm.activeModelName
                    // A cloud model without an API key fails on every send. Mark it
                    // and explain instead of letting the user pick a dead end.
                    val needsKey = model.optBoolean("requiresKey")
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            if (needsKey) missingKey = model
                            else { vm.chooseModel(provider, id, name, model.optInt("contextWindow")); onDismiss() }
                        }.padding(vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(name, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "$provider/$id" + if (needsKey) t(" · mangler API-nøkkel", " · missing API key") else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (needsKey) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (current) {
                            Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
                        if (vm.thinkingLevels.isNotEmpty()) {
                Text(
                    "RESONNERING",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 14.dp, bottom = 4.dp),
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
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
                    "Denne modellen har ikke resonneringsnivå.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    missingKey?.let { model ->
        val provider = model.optString("provider")
        val name = model.optString("name").ifBlank { model.optString("id") }
        AlertDialog(
            onDismissRequest = { missingKey = null },
            title = { Text(t("API-nøkkel mangler", "API key missing")) },
            text = {
                Text(
                    t(
                        "$name krever en API-nøkkel for $provider. Legg den inn i Innstillinger → Leverandører, og velg modellen etterpå.",
                        "$name needs an API key for $provider. Add it in Settings → Providers, then pick the model again.",
                    ),
                )
            },
            confirmButton = { TextButton(onClick = { missingKey = null }) { Text(t("OK", "OK")) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewChatSheet(vm: AppViewModel, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState()
    var fsPath by remember { mutableStateOf("") }
    var fsDirs by remember { mutableStateOf(listOf<Pair<String, String>>()) }
    var fsNewName by remember { mutableStateOf("") }
    var fsBusy by remember { mutableStateOf(false) }
    LaunchedEffect(fsPath) {
        fsBusy = true
        runCatching {
            val data = if (fsPath.isBlank()) vm.bridge.get("/api/fs/list") else vm.bridge.get("/api/fs/list", mapOf("path" to fsPath))
            val list = mutableListOf<Pair<String, String>>()
            data.optJSONArray("entries")?.let { array ->
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    if (item.optString("type") == "dir") list += item.optString("name") to item.optString("path")
                }
            }
            fsDirs = list
        }
        fsBusy = false
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(t("Ny samtale", "New chat"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text("Velg prosjektmappen samtalen skal ligge i.", color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(12.dp))
            if (vm.projects.isEmpty()) {
                Text("Ingen prosjekter funnet. Åpne en mappe i OMP Desktop først.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(vm.projects) { project ->
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.newSession(project.path); onDismiss() }.padding(vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(project.name, style = MaterialTheme.typography.bodyMedium)
                            Text(project.path, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        Text("${project.sessionCount}", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Text(
                t("Nytt prosjekt", "New project"),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 12.dp),
            )
            Text(
                fsPath.ifBlank { t("Denne PC-en", "This PC") },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.fillMaxWidth(),
            )
            LazyColumn(Modifier.heightIn(max = 150.dp)) {
                items(fsDirs) { entry ->
                    Row(
                        Modifier.fillMaxWidth().clickable { fsPath = entry.second }.padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(entry.first, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = fsNewName,
                    onValueChange = { fsNewName = it },
                    singleLine = true,
                    label = { Text(t("Navn på ny mappe", "New folder name")) },
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        val name = fsNewName.trim()
                        if (name.isNotBlank()) {
                            val parent = fsPath
                            val full = if (parent.endsWith("\\") || parent.endsWith("/")) parent + name else parent + "\\\\" + name
                            fsBusy = true
                            kotlinx.coroutines.MainScope().launch {
                                runCatching {
                                    vm.bridge.post("/api/fs/mkdir", org.json.JSONObject().put("path", full))
                                    vm.newSession(full)
                                    onDismiss()
                                }
                            }
                        }
                    },
                    enabled = !fsBusy,
                ) { Text(t("Opprett", "Create")) }
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { if (fsPath.isNotBlank()) { vm.newSession(fsPath); onDismiss() } },
                enabled = fsPath.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(t("Bruk denne mappen", "Use this folder")) }
            Spacer(Modifier.height(16.dp))
        }
    }
}

// ------------------------------------------------------------------ plugins

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PluginsScreen(vm: AppViewModel, onBack: () -> Unit) {
    LaunchedEffect(Unit) { vm.loadPlugins() }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Tilbake")
                    }
                },
                title = { Text(t("Plugins og skills", "Plugins and skills"), fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(onClick = { vm.loadPlugins() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Oppdater")
                    }
                },
            )
        },
    ) { padding ->
        val data = vm.plugins
        when {
            vm.activeCwd.isBlank() -> Box(
                Modifier.padding(padding).fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Åpne en samtale først for å se plugins og skills.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
            data == null -> Box(
                Modifier.padding(padding).fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (vm.pluginsBusy) CircularProgressIndicator()
                else Text("Ingen data.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> {
                val skills = jsonObjects(data.optJSONArray("skills"))
                val builtIn = jsonObjects(data.optJSONArray("builtIn"))
                val packages = jsonObjects(data.optJSONArray("npm")) + jsonObjects(data.optJSONArray("marketplace"))
                LazyColumn(
                    modifier = Modifier.padding(padding).fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    item { SectionHeader("SKILLS") }
                    if (skills.isEmpty()) item { Hint("OMP fant ingen skills.") }
                    items(skills) { SkillRow(vm, it) }
                    item { SectionHeader("PROSJEKTUTVIDELSER") }
                    if (builtIn.isEmpty()) item { Hint("Ingen medfølgende plugins.") }
                    items(builtIn) { PluginRow(vm, it) }
                    item { SectionHeader("INSTALLERTE PAKKER") }
                    if (packages.isEmpty()) item { Hint("Ingen eksterne pakker installert.") }
                    items(packages) { PackageRow(it) }
                }
            }
        }
    }
}

private fun jsonObjects(array: org.json.JSONArray?): List<org.json.JSONObject> {
    if (array == null) return emptyList()
    return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 6.dp),
    )
}

@Composable
private fun SkillRow(vm: AppViewModel, skill: org.json.JSONObject) {
    val name = skill.optString("name")
    val detail = skill.optString("detail")
    val enabled = skill.optBoolean("enabled")
    val scope = skill.optString("scope").ifBlank { "project" }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            if (detail.isNotBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
            }
        }
        Switch(checked = enabled, onCheckedChange = { vm.toggleSkill(name, scope, it) })
    }
}

@Composable
private fun PluginRow(vm: AppViewModel, plugin: org.json.JSONObject) {
    val id = plugin.optString("id").ifBlank { plugin.optString("name") }
    val name = plugin.optString("name").ifBlank { id }
    val description = plugin.optString("description")
    val enabled = plugin.optBoolean("enabled")
    val scope = plugin.optString("scope")
    Row(
        Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            if (description.isNotBlank()) {
                Text(
                    description,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
            }
        }
        Switch(checked = enabled, onCheckedChange = { vm.togglePlugin(id, it, scope) })
    }
}

@Composable
private fun PackageRow(pkg: org.json.JSONObject) {
    val name = pkg.optString("name").ifBlank { pkg.optString("packageName") }
    val version = pkg.optString("version")
    val status = pkg.optString("status")
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name.ifBlank { "Pakke" }, style = MaterialTheme.typography.bodyMedium)
            val sub = listOf(version, status).filter { it.isNotBlank() }.joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ------------------------------------------------------------------ projects

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectsScreen(vm: AppViewModel, onBack: () -> Unit) {
    LaunchedEffect(Unit) {
        if (vm.folderPath.isBlank()) vm.loadFolders(vm.activeCwd.ifBlank { "C:\\" })
        vm.loadRegistry()
    }
    var renameTarget by remember { mutableStateOf<FsEntry?>(null) }
    var deleteProjectTarget by remember { mutableStateOf<ProjectInfo?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var showMkdir by remember { mutableStateOf(false) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                navigationIcon = {
                    IconButton(onClick = {
                        val trimmed = vm.folderPath.trimEnd('\\', '/')
                        val parent = trimmed.substringBeforeLast('\\', "").substringBeforeLast('/', "")
                        if (parent.isNotBlank() && parent != trimmed) vm.loadFolders(parent) else onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Tilbake")
                    }
                },
                title = { Text("Prosjekter", fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(onClick = { showMkdir = true }) {
                        Icon(Icons.Filled.Add, contentDescription = "Ny mappe")
                    }
                    IconButton(onClick = { vm.loadFolders(vm.folderPath); vm.loadRegistry() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Oppdater")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item {
                Text("REGISTRERTE PROSJEKTER", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
            }
            if (vm.registry.isEmpty()) {
                item { Text("Ingen registrerte prosjekter.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            items(vm.registry) { project ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(project.name, style = MaterialTheme.typography.bodyMedium)
                        Text(project.path, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    TextButton(onClick = { vm.setProjectHidden(project.id, !project.hidden) }) {
                        Text(if (project.hidden) "Vis" else "Skjul")
                    }
                    IconButton(onClick = { deleteProjectTarget = project }) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "Slett prosjekt",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            item {
                Text("MAPPE", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
            }
            item {
                Text(vm.folderPath, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            item {
                TextButton(onClick = { vm.registerProject(vm.folderPath) }) {
                    Text("Registrer denne mappen som prosjekt")
                }
            }
            if (vm.folders.isEmpty()) {
                item { Text("Ingen undermapper.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            items(vm.folders) { folder ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "📁 " + folder.name,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f).clickable { vm.loadFolders(folder.path) },
                    )
                    TextButton(onClick = { vm.registerProject(folder.path) }) { Text("Bruk") }
                    IconButton(onClick = { menuFor = folder.path }) {
                        Text("⋯", style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    DropdownMenu(expanded = menuFor == folder.path, onDismissRequest = { menuFor = null }) {
                        DropdownMenuItem(text = { Text(t("Endre navn", "Rename")) }, onClick = { renameTarget = folder; menuFor = null })
                        DropdownMenuItem(text = { Text(t("Slett", "Delete")) }, onClick = { vm.deleteFolder(folder.path); menuFor = null })
                    }
                }
            }
        }
    }
    if (showMkdir) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showMkdir = false },
            title = { Text("Ny mappe") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(t("Navn", "Name")) }, singleLine = true) },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (name.isNotBlank()) {
                            vm.makeFolder(vm.folderPath.trimEnd('\\', '/') + "\\" + name.trim())
                            showMkdir = false
                        }
                    },
                    enabled = name.isNotBlank(),
                ) { Text("Opprett") }
            },
            dismissButton = { TextButton(onClick = { showMkdir = false }) { Text(t("Avbryt", "Cancel")) } },
        )
    }
    renameTarget?.let { folder ->
        var name by remember(folder.path) { mutableStateOf(folder.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(t("Endre navn", "Rename")) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(t("Navn", "Name")) }, singleLine = true) },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.renameFolder(folder.path, vm.folderPath.trimEnd('\\', '/') + "\\" + name.trim())
                        renameTarget = null
                    },
                    enabled = name.isNotBlank(),
                ) { Text(t("Lagre", "Save")) }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text(t("Avbryt", "Cancel")) } },
        )
    }
    deleteProjectTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteProjectTarget = null },
            title = { Text("Slette prosjektet?") },
            text = {
                Text(
                    "«${target.name}» fjernes fra listen, og mappen ${target.path} slettes fra PC-en. Dette kan ikke angres."
                )
            },
            confirmButton = {
                TextButton(onClick = { vm.deleteProject(target.id); deleteProjectTarget = null }) { Text(t("Slett", "Delete")) }
            },
            dismissButton = { TextButton(onClick = { deleteProjectTarget = null }) { Text(t("Avbryt", "Cancel")) } },
        )
    }
}

@Composable
private fun ProjectRow(vm: AppViewModel, project: ProjectInfo, onRename: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(project.name.ifBlank { project.path }, style = MaterialTheme.typography.bodyMedium)
            Text(
                project.path + (if (project.hidden) " · skjult" else ""),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        TextButton(onClick = onRename) { Text(t("Endre navn", "Rename")) }
    }
}

@Composable
private fun CreateProjectDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nytt prosjekt") },
        text = {
            Column {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(t("Navn", "Name")) }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Opprettes under Documents/OMP/Prosjekter.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { if (name.isNotBlank()) onCreate(name) }, enabled = name.isNotBlank()) { Text("Opprett") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Avbryt", "Cancel")) } },
    )
}

@Composable
private fun RenameProjectDialog(project: ProjectInfo, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var name by remember { mutableStateOf(project.name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Endre navn", "Rename")) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(t("Navn", "Name")) }, singleLine = true) },
        confirmButton = {
            TextButton(onClick = { if (name.isNotBlank()) onRename(name) }, enabled = name.isNotBlank()) { Text(t("Lagre", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Avbryt", "Cancel")) } },
    )
}

// ------------------------------------------------------------------ approval

@Composable
private fun ApprovalDialog(vm: AppViewModel, request: org.json.JSONObject) {
    val method = request.optString("method")
    val title = request.optString("title").ifBlank { "OMP trenger godkjenning" }
    val message = request.optString("message")
    val allowAlways = request.optBoolean("allowAlways")
    val options = request.optJSONArray("options")
    val questions = request.optJSONArray("questions")
    var input by remember { mutableStateOf(request.optString("prefill")) }
    val answers = remember { mutableStateMapOf<Int, String>() }

    AlertDialog(
        onDismissRequest = { vm.respondApproval(cancelled = true) },
        title = { Text(title) },
        text = {
            Column {
                if (message.isNotBlank()) Text(message)
                if (questions != null) {
                    for (index in 0 until questions.length()) {
                        val question = questions.optJSONObject(index)
                        val label = question?.optString("question").orEmpty()
                            .ifBlank { question?.optString("title").orEmpty() }
                            .ifBlank { questions.optString(index) }
                        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                        OutlinedTextField(
                            value = answers[index].orEmpty(),
                            onValueChange = { answers[index] = it },
                            label = { Text(t("Svar", "Answer")) },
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
                        modifier = Modifier.padding(top = 8.dp),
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
                        array.put(org.json.JSONObject().apply {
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
// ------------------------------------------------------------------ work summary

@Composable
private fun TodoPanel(phases: org.json.JSONArray) {
    val tasks = (0 until phases.length()).flatMap { index ->
        val list = phases.optJSONObject(index)?.optJSONArray("tasks") ?: return@flatMap emptyList()
        (0 until list.length()).mapNotNull { list.optJSONObject(it) }
    }
    if (tasks.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    val doneStatuses = setOf("done", "done*", "cancelled")
    val done = tasks.count { it.optString("status") in doneStatuses }
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Oppgaver", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(
                    "$done av ${tasks.size} ferdig",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (expanded) {
                for (task in tasks) {
                    val finished = task.optString("status") in doneStatuses
                    Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (finished) "✓" else "○",
                            color = if (finished) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            task.optString("title").ifBlank { task.optString("name") },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TurnCard(vm: AppViewModel, card: org.json.JSONObject) {
    val files = card.optJSONArray("files") ?: return
    if (files.length() == 0) return
    var totalAdded = 0
    var totalRemoved = 0
    for (index in 0 until files.length()) {
        val file = files.optJSONObject(index) ?: continue
        totalAdded += file.optInt("added", 0)
        totalRemoved += file.optInt("removed", 0)
    }
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (files.length() == 1) "1 fil endret" else "${files.length()} filer endret",
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                if (totalAdded > 0 || totalRemoved > 0) {
                    Text("+$totalAdded", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.width(6.dp))
                    Text("−$totalRemoved", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                }
            }
            for (index in 0 until files.length()) {
                val file = files.optJSONObject(index) ?: continue
                val added = file.optInt("added", 0)
                val removed = file.optInt("removed", 0)
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            val path = file.optString("path").ifBlank { file.optString("file") }
                            vm.openDiff(path, file.optString("diff"))
                        }
                        .padding(vertical = 6.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            file.optString("path").ifBlank { file.optString("file") },
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                        if (added > 0 || removed > 0) {
                            Row {
                                Text("+$added", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                                Spacer(Modifier.width(6.dp))
                                Text("−$removed", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
@Composable
private fun ProjectCheckRow(check: org.json.JSONObject) {
    val ok = check.optInt("exitCode", 0) == 0
    val duration = check.optLong("duration", 0)
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (ok) "✓" else "✗", color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(8.dp))
            Text(if (ok) "Test OK" else "Test feilet", style = MaterialTheme.typography.bodySmall)
            if (duration > 0) {
                Text(" · ${duration} ms", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun NoticeRow(vm: AppViewModel, text: String) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.dismissNotice() }) { Text("Lukk") }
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


@Composable
private fun DiffScreen(title: String, text: String, onClose: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Lukk")
                }
                Text(
                    title,
                    maxLines = 1,
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onClose) { Text("Lukk") }
            }
            HorizontalDivider()
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp)) {
                items(text.lines()) { line ->
                    val isAdd = line.startsWith("+") && !line.startsWith("+++")
                    val isDel = line.startsWith("-") && !line.startsWith("---")
                    val foreground = when {
                        isAdd -> LocalThemeSpec.current.add
                        isDel -> LocalThemeSpec.current.del
                        line.startsWith("@@") -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    val background = when {
                        isAdd -> LocalThemeSpec.current.add.copy(alpha = 0.14f)
                        isDel -> LocalThemeSpec.current.del.copy(alpha = 0.14f)
                        else -> Color.Transparent
                    }
                    Text(
                        line.ifBlank { " " },
                        color = foreground,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth().background(background).padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThemeSheet(vm: AppViewModel, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp).verticalScroll(rememberScrollState())) {
            Text(t("Tema", "Theme"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Velg et tema for hele appen.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(12.dp))
            for (row in themes.chunked(2)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (spec in row) {
                        ThemeCard(spec, spec.id == vm.themeId, Modifier.weight(1f)) {
                            vm.selectTheme(spec.id)
                            onDismiss()
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

private fun formatTokens(value: Int): String = when {
    value >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", value / 1_000_000.0)
    value >= 1_000 -> String.format(java.util.Locale.US, "%.0fK", value / 1_000.0)
    else -> value.toString()
}

@Composable
fun PcDialog(vm: AppViewModel, onDismiss: () -> Unit, onAdd: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("PC-er", "PCs")) },
        text = {
            Column {
                if (vm.pcs.isEmpty()) {
                    Text(t("Ingen PC-er er paret ennå.", "No PCs paired yet."), style = MaterialTheme.typography.bodySmall)
                }
                for (pc in vm.pcs) {
                    val active = pc.origin == vm.pairing?.origin
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { vm.switchPc(pc.origin); onDismiss() }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(pc.origin.replace("http://", "").replace("https://", ""), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                            if (active) Text(t("Aktiv", "Active"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        if (active) Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        IconButton(onClick = { vm.removePc(pc.origin) }) {
                            Icon(Icons.Filled.Delete, contentDescription = t("Fjern", "Remove"))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onAdd) { Text(t("Legg til PC", "Add PC")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t("Lukk", "Close")) }
        },
    )
}

@Composable
fun SettingsScreen(vm: AppViewModel, onBack: () -> Unit, onOpenPlugins: () -> Unit, onOpenDiagnostics: () -> Unit) {
    var showThemes by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("Tilbake", "Back"))
            }
            Text(
                t("Innstillinger", "Settings"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Label(t("SPRÅK / LANGUAGE", "LANGUAGE"))
            Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip("Norsk", vm.lang == AppLang.NB) { vm.selectLang(AppLang.NB) }
                ChoiceChip("English", vm.lang == AppLang.EN) { vm.selectLang(AppLang.EN) }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Label(t("UTSEENDE", "APPEARANCE"))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .clickable { showThemes = true }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(t("Tema", "Theme"), modifier = Modifier.weight(1f))
                Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(vm.theme.brand))
                Spacer(Modifier.width(6.dp))
                Text(vm.theme.name, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Text("›", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .clickable { onOpenDiagnostics() }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(t("Drift og feilsøking", "Operations and diagnostics"), modifier = Modifier.weight(1f))
                Text(
                    t("Logg, modeller, omstart", "Logs, models, restart"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("›", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Label(t("LAYOUT", "LAYOUT"))
            SidebarLayout.entries.forEach { layout ->
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { vm.chooseDrawerLayout(layout) }
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            vm.tr(layout.title(false), layout.title(true)),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (vm.drawerLayout == layout) FontWeight.SemiBold else FontWeight.Normal,
                        )
                        Text(
                            vm.tr(layout.hint(false), layout.hint(true)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (vm.drawerLayout == layout) {
                        Icon(Icons.Filled.Check, contentDescription = null, tint = vm.theme.brand, modifier = Modifier.size(18.dp))
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Label(t("KONTEKST", "CONTEXT"))
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(t("Light context", "Light context"), modifier = Modifier.weight(1f))
                Switch(checked = vm.chatLight, onCheckedChange = { vm.chooseChatLight(it) })
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Label(t("ARBEIDSMODUS", "WORK MODE"))
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (option in listOf("chat" to "Chat", "plan" to "Plan", "build" to "Bygg")) {
                    ChoiceChip(option.second, vm.chatMode == option.first) { vm.chooseChatMode(option.first) }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Label(t("RESONNERING", "REASONING"))
            Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            Label(t("PC-EN", "THE PC"))
            LaunchedEffect(Unit) { vm.loadServerSettings() }
            val settings = vm.serverSettings
            var ollama by remember(settings) { mutableStateOf(settings?.optString("ollamaUrl") ?: "") }
            var strata by remember(settings) { mutableStateOf(settings?.optString("strataUrl") ?: "") }
            var port by remember(settings) { mutableStateOf(settings?.optInt("port", 0)?.takeIf { it > 0 }?.toString() ?: "") }
            var defaultProvider by remember(settings) {
                mutableStateOf(settings?.optJSONObject("defaultModel")?.optString("provider") ?: "")
            }
            var defaultModelId by remember(settings) {
                mutableStateOf(settings?.optJSONObject("defaultModel")?.optString("modelId") ?: "")
            }
            var showModelPicker by remember { mutableStateOf(false) }
            OutlinedTextField(
                value = ollama,
                onValueChange = { ollama = it },
                label = { Text(t("Ollama-adresse", "Ollama address")) },
                placeholder = { Text("http://127.0.0.1:11434") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            )
            OutlinedTextField(
                value = strata,
                onValueChange = { strata = it },
                label = { Text(t("Strata-adresse", "Strata address")) },
                placeholder = { Text("http://127.0.0.1:8080") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            )
            OutlinedTextField(
                value = port,
                onValueChange = { port = it.filter { ch -> ch.isDigit() }.take(5) },
                label = { Text(t("Bridge-port", "Bridge port")) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            )
            Text(
                t("Porten gjelder etter at OMP Bridge er startet på nytt på PC-en.",
                    "The port applies after OMP Bridge is restarted on the PC."),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .clickable {
                        if (vm.models.isEmpty()) vm.loadModels()
                        showModelPicker = true
                    }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(t("Standardmodell for nye samtaler", "Default model for new chats"), modifier = Modifier.weight(1f))
                Text(
                    defaultModelId.ifBlank { t("Ingen", "None") },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                )
                Text("›", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
                DropdownMenu(expanded = showModelPicker, onDismissRequest = { showModelPicker = false }) {
                    DropdownMenuItem(text = { Text(t("Ingen", "None")) }, onClick = {
                        defaultProvider = ""
                        defaultModelId = ""
                        showModelPicker = false
                    })
                    for (model in vm.models) {
                        val provider = model.optString("provider")
                        val id = model.optString("id")
                        DropdownMenuItem(
                            text = { Text(model.optString("name").ifBlank { id }) },
                            onClick = {
                                defaultProvider = provider
                                defaultModelId = id
                                showModelPicker = false
                            },
                        )
                    }
                }
            }
            if (vm.serverSettingsError.isNotBlank() || vm.serverSettingsSaved.isNotBlank()) {
                Text(
                    vm.serverSettingsError.ifBlank { vm.serverSettingsSaved },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (vm.serverSettingsError.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
            Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    vm.clearServerSettingsMessage()
                    vm.saveServerSettings(
                        ollamaUrl = ollama,
                        strataUrl = strata,
                        port = port,
                        defaultModel = if (defaultProvider.isNotBlank() && defaultModelId.isNotBlank())
                            defaultProvider to defaultModelId else null,
                    )
                }) { Text(t("Lagre", "Save")) }
                TextButton(onClick = { vm.loadServerSettings() }) { Text(t("Hent på nytt", "Reload")) }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Label(t("UTVIDELSER", "EXTENSIONS"))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpenPlugins() }.padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(t("Plugins og skills", "Plugins and skills"), modifier = Modifier.weight(1f))
                Text("›", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.app_name) + " · v" + BuildConfig.VERSION_NAME,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
    if (showThemes) ThemeSheet(vm, onDismiss = { showThemes = false })
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun DrawerNavRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Spacer(Modifier.weight(1f))
        Text("›", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            label,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
        )
    }
}

private fun dayKey(ts: Long): String {
    val c = java.util.Calendar.getInstance()
    c.timeInMillis = if (ts > 0) ts else System.currentTimeMillis()
    return "%04d-%02d-%02d".format(c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH))
}

private fun dayLabel(ts: Long): String {
    val now = java.util.Calendar.getInstance()
    val then = java.util.Calendar.getInstance().apply { timeInMillis = ts }
    val sameYear = now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR)
    val dayDiff = now.get(java.util.Calendar.DAY_OF_YEAR) - then.get(java.util.Calendar.DAY_OF_YEAR)
    return when {
        sameYear && dayDiff == 0 -> "I dag"
        sameYear && dayDiff == 1 -> "I går"
        sameYear -> java.text.SimpleDateFormat("d. MMMM", java.util.Locale.getDefault()).format(java.util.Date(ts))
        else -> java.text.SimpleDateFormat("d. MMMM yyyy", java.util.Locale.getDefault()).format(java.util.Date(ts))
    }
}

private fun timeLabel(ts: Long): String =
    if (ts <= 0) "" else java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ts))

@Composable
private fun DaySeparator(label: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
