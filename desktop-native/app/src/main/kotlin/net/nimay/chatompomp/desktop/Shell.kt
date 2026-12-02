package net.nimay.chatompomp.desktop

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import java.awt.Cursor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ------------------------------------------------------------------ tokens

internal object Ui {
    val SidebarWidth = 300.dp
    val TopBarHeight = 56.dp
    val ContentMax = 760.dp

    val body = TextStyle(fontSize = 15.sp, lineHeight = 23.sp, fontFamily = AppFont)
    val small = TextStyle(fontSize = 13.sp, lineHeight = 19.sp, fontFamily = AppFont)
    val meta = TextStyle(fontSize = 11.sp, lineHeight = 15.sp, fontFamily = AppFont)
    val code = TextStyle(fontSize = 12.5.sp, fontFamily = FontFamily.Monospace)
}

/** Navigation and palette state shared with the window, so Ctrl+K works anywhere. */
class ShellState {
    var screen by mutableStateOf("chat")
    var palette by mutableStateOf(false)
    fun go(target: String) { screen = target; palette = false }
    fun openPalette() { palette = true }
    fun closePalette() { palette = false }
}

// ------------------------------------------------------------------- shell

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CodexShell(
    vm: ChatViewModel,
    state: ShellState = ShellState(),
    controls: WindowControls = WindowControls({}, {}, {}),
) {
    val theme = vm.theme
    LaunchedEffect(vm.themeId) { WindowsChrome.apply("OMP Desktop", theme) }
    val screen = state.screen
    val palette = state.palette
    var showModel by remember { mutableStateOf(false) }
    var showNew by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showTheme by remember { mutableStateOf(false) }
    var showLayout by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var showNewProject by remember { mutableStateOf(false) }
    var showProviders by remember { mutableStateOf(false) }
    var showModels by remember { mutableStateOf(false) }
    var showQr by remember { mutableStateOf(false) }

    vm.approval?.let { ApprovalDialog(vm, it) }
    if (showModel) ModelDialog(vm) { showModel = false }
    if (showNew) NewChatDialog(vm) { showNew = false }
    if (showSettings) SettingsDialog(vm, { showSettings = false }, { showSettings = false; showTheme = true }, { showSettings = false; showProviders = true }, { showSettings = false; showModels = true }, { showSettings = false; showQr = true }, { showSettings = false; showLayout = true }, { showSettings = false; showDiagnostics = true })
    if (showTheme) ThemeDialog(vm) { showTheme = false }
    if (showLayout) LayoutDialog(vm) { showLayout = false }
    if (showDiagnostics) DiagnosticsDialog(vm) { showDiagnostics = false }
    if (vm.turnBusyNotice.isNotBlank()) {
        val switchingModel = vm.turnBusyNotice.contains("modellbytt", ignoreCase = true)
        androidx.compose.material3.AlertDialog(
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
                    androidx.compose.material3.TextButton(onClick = { vm.stop(); vm.dismissTurnBusyNotice() }) {
                        Text(t("Stopp", "Stop"))
                    }
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { vm.dismissTurnBusyNotice() }) { Text(t("Lukk", "Close")) }
            },
        )
    }
    if (showNewProject) NewProjectDialog(vm) { showNewProject = false }
    if (showProviders) ProvidersDialog(vm) { showProviders = false }
    if (showModels) ModelsDialog(vm) { showModels = false }
    if (showQr) QrDialog(vm) { showQr = false }

    val sidebarTone = theme.sidebar
    Box(Modifier.fillMaxSize().background(sidebarTone)) {
        Row(Modifier.fillMaxSize()) {
            CodexSidebar(
                vm = vm,
                screen = screen,
                onGo = { state.go(it) },
                onNew = { showNew = true },
                onSettings = { showSettings = true },
                onPalette = { state.openPalette() },
                onNewProject = { showNewProject = true },
            )
            // One rounded sheet lies on the sidebar colour: no hard vertical seam.
            Box(
                Modifier.weight(1f).fillMaxHeight().padding(top = 36.dp)
                    .clip(RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp))
                    .background(theme.background),
            ) {
                Column(Modifier.fillMaxSize()) {
                    if (screen == "chat") {
                        CodexTopBar(
                            vm = vm,
                            onBack = { state.go("chat") },
                            onOpenModels = { showModel = true },
                            onSettings = { showSettings = true },
                            onPalette = { state.openPalette() },
                        )
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (screen) {
                            "files" -> FilesScreen(vm, onBack = { state.go("chat") })
                            "git" -> GitScreen(vm, onBack = { state.go("chat") })
                            "terminal" -> TerminalScreen(vm, onBack = { state.go("chat") })
                            "devices" -> DevicesScreen(vm, onBack = { state.go("chat") })
                            else -> CodexThread(vm)
                        }
                    }
                    if (screen == "chat") {
                        Column(Modifier.fillMaxWidth()) {
                            CodexComposer(vm, onOpenModels = { showModel = true })
                            CodexStatusLine(vm)
                        }
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().align(Alignment.TopCenter)) {
            ChromeBar(theme, controls)
        }
        ResizeHandles(controls)
        if (palette) {
            CommandOverlay(vm, onDismiss = { state.closePalette() }, onGo = { state.go(it) })
        }
        // Testinngang: OMP_VOICE_TEST=1 aapner tale-modus ved oppstart, slik at
        // skjermen kan verifiseres uten aa trykke. Uten variabelen gjor den intet.
        LaunchedEffect(Unit) {
            if (System.getenv("OMP_VOICE_TEST") == "1") vm.toggleAssistantMic()
        }
        if (vm.assistantOverlay) {
            VoiceOverlay(vm)
        }
    }
}

/** Fullskjerms tale-modus: orb, live tekst og modellvelger. */
@Composable
private fun VoiceOverlay(vm: ChatViewModel) {
    val theme = vm.theme
    val level = vm.assistantLevel
    var showModels by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize(), color = theme.background) {
        Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 28.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    onClick = { showModels = true },
                    shape = RoundedCornerShape(999.dp),
                    color = theme.raised,
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            vm.assistantVoice.ifBlank { "Nimay" } + " · " + vm.activeModelName.ifBlank { "—" } +
                                " · " + vm.assistantContextPercent + " %",
                            color = theme.muted, fontSize = 11.5.sp, maxLines = 1,
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Filled.ExpandMore, contentDescription = null, tint = theme.muted, modifier = Modifier.size(14.dp))
                    }
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { vm.requestExitVoiceMode() }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = t("Avslutt tale", "End voice"), tint = theme.muted, modifier = Modifier.size(16.dp))
                }
            }
            if (vm.assistantContextWarn > 0) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        onClick = { vm.startNewVoiceChat() },
                        shape = RoundedCornerShape(8.dp),
                        color = theme.brand.copy(alpha = 0.15f),
                    ) {
                        Text(
                            t("Ny samtale", "New chat"),
                            color = theme.brand, fontSize = 11.5.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        onClick = { vm.switchToCloudVoiceModel() },
                        shape = RoundedCornerShape(8.dp),
                        color = theme.raised,
                    ) {
                        Text(
                            t("Bytt til sky", "Switch to cloud"),
                            color = theme.muted, fontSize = 11.5.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
            }
            if (!vm.assistantModelReady) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    onClick = { vm.switchVoiceModelSafely() },
                    shape = RoundedCornerShape(8.dp),
                    color = theme.brand.copy(alpha = 0.15f),
                ) {
                    Text(
                        t("Bytt til ", "Switch to ") + vm.voiceModel,
                        color = theme.brand, fontSize = 11.5.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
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
                    color = theme.muted.copy(alpha = 0.8f), fontSize = 11.sp, lineHeight = 15.sp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                VoiceOrb(
                    level = level,
                    phase = vm.assistantPhase,
                    brand = theme.brand,
                    accent = theme.raised,
                    modifier = Modifier.size(300.dp),
                )
            }
            Spacer(Modifier.height(26.dp))
            Text(
                vm.assistantStep.ifBlank { t("Klar", "Ready") },
                color = theme.muted, fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            if (vm.error.isNotBlank()) {
                Text(
                    vm.error, color = Color(0xFFE5534B), fontSize = 11.5.sp,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
            }
            val said = vm.draft.trim()
            if (said.isNotBlank()) {
                Text(
                    said,
                    color = theme.ink, fontSize = 19.sp, lineHeight = 26.sp,
                    textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { vm.requestExitVoiceMode() }) {
                Text(t("Avslutt tale", "End voice"), color = theme.muted, fontSize = 12.5.sp)
            }
        }
    }
    if (showModels) {
        VoiceModelPicker(vm, onDismiss = { showModels = false })
    }
    if (vm.assistantConfirmExit) {
        VoiceExitDialog(vm)
    }
}

/** Modellvelger inne i tale-modus - her er sky-modellene like tilgjengelige. */
@Composable
private fun VoiceModelPicker(vm: ChatViewModel, onDismiss: () -> Unit) {
    val theme = vm.theme
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = RoundedCornerShape(14.dp), color = theme.surface, modifier = Modifier.width(420.dp)) {
            Column(Modifier.padding(vertical = 10.dp)) {
                Text(
                    t("Hva skal svare mens du snakker?", "What should answer while you speak?"),
                    color = theme.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(vm.models) { model ->
                        val current = model.id.equals(vm.voiceModel, true) || model.name.contains(vm.voiceModel, true)
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable {
                                    vm.setVoiceModel(model)
                                    onDismiss()
                                }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                model.name, color = if (current) theme.brand else theme.ink,
                                fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                model.provider, color = theme.muted, fontSize = 10.5.sp, maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Bekreftelse naar du avslutter: hva som skjer med VRAM og hvilken modell som kommer tilbake. */
@Composable
private fun VoiceExitDialog(vm: ChatViewModel) {
    val theme = vm.theme
    Dialog(onDismissRequest = { vm.cancelExitVoiceMode() }) {
        Surface(shape = RoundedCornerShape(14.dp), color = theme.surface) {
            Column(Modifier.width(380.dp).padding(20.dp)) {
                Text(
                    t("Avslutte tale?", "End voice mode?"),
                    color = theme.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(10.dp))
                val model = vm.activeModelName.ifBlank { t("OMP-modellen", "the OMP model") }
                Text(
                    t(
                        "Talemotoren lastes ut av VRAM. $model lastes inn igjen for OMP.",
                        "The voice engine is unloaded from VRAM. $model is loaded again for OMP.",
                    ),
                    color = theme.muted, fontSize = 12.5.sp, lineHeight = 18.sp,
                )
                if (vm.assistantUnloaded.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        t("Lastet ut da du startet: ", "Unloaded when you started: ") + vm.assistantUnloaded.joinToString(", "),
                        color = theme.muted.copy(alpha = 0.75f), fontSize = 11.sp, maxLines = 2,
                    )
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { vm.cancelExitVoiceMode() }) {
                        Text(t("Bli i tale", "Stay"), color = theme.muted, fontSize = 12.5.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                    Surface(onClick = { vm.confirmExitVoiceMode() }, shape = RoundedCornerShape(8.dp), color = theme.brand) {
                        Text(
                            t("Avslutt", "End"), color = theme.background, fontSize = 12.5.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Window actions the custom caption strip needs; provided by Main.kt. */
class WindowControls(
    val minimize: () -> Unit,
    val toggleMaximize: () -> Unit,
    val close: () -> Unit,
    val dragBy: (Int, Int) -> Unit = { _, _ -> },
    val resizeBy: (ResizeEdge, Int, Int) -> Unit = { _, _, _ -> },
)

@Composable
private fun ChromeBar(
    theme: ThemeSpec,
    controls: WindowControls,
) {
    Row(Modifier.fillMaxWidth().height(36.dp)) {
        Row(
            Modifier.weight(1f).fillMaxHeight().pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    controls.dragBy(dragAmount.x.toInt(), dragAmount.y.toInt())
                }
            },
        ) {
            Row(
                Modifier.width(Ui.SidebarWidth).fillMaxHeight().padding(start = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("OMP", color = theme.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
            }
            Spacer(Modifier.weight(1f))
        }
        WindowButton(theme, { controls.minimize() }, Icons.Filled.Remove, t("Minimer", "Minimize"))
        WindowButton(theme, { controls.toggleMaximize() }, Icons.Filled.CropSquare, t("Maksimer", "Maximize"))
        WindowButton(theme, { controls.close() }, Icons.Filled.Close, t("Lukk", "Close"), danger = true)
    }
}

@Composable
private fun WindowButton(
    theme: ThemeSpec,
    onClick: () -> Unit,
    icon: ImageVector,
    label: String,
    danger: Boolean = false,
) {
    var hover by remember { mutableStateOf(false) }
    Box(
        Modifier.width(46.dp).fillMaxHeight()
            .background(when { hover && danger -> Color(0xFFC42B1C); hover -> theme.raised; else -> Color.Transparent })
            .clickable { onClick() }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        hover = event.changes.any { it.pressed } || hover
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = theme.muted, modifier = Modifier.size(14.dp))
    }
}
/** Hover support for the sidebar rows: the same elevated tone on every row. */
@Composable
internal fun rowHover(): MutableInteractionSource {
    val source = remember { MutableInteractionSource() }
    return source
}

// ----------------------------------------------------------------- sidebar

@Composable
private fun CodexSidebar(
    vm: ChatViewModel,
    screen: String,
    onGo: (String) -> Unit,
    onNew: () -> Unit,
    onSettings: () -> Unit,
    onPalette: () -> Unit,
    onNewProject: () -> Unit,
) {
    when (vm.sidebarLayout) {
        SidebarLayout.KLASSISK -> SidebarClassic(vm, screen, onGo, onNew, onSettings, onPalette, onNewProject)
        SidebarLayout.LISTE -> SidebarList(vm, screen, onGo, onNew, onSettings, onPalette, onNewProject)
        SidebarLayout.PROSJEKT -> SidebarProjectFirst(vm, screen, onGo, onNew, onSettings, onPalette, onNewProject)
        SidebarLayout.ARBEIDSBENK -> SidebarWorkbench(vm, screen, onGo, onNew, onSettings, onPalette, onNewProject)
    }
}

/** The sidebar the app shipped with before Settings → Layout existed. */
@Composable
private fun SidebarClassic(
    vm: ChatViewModel,
    screen: String,
    onGo: (String) -> Unit,
    onNew: () -> Unit,
    onSettings: () -> Unit,
    onPalette: () -> Unit,
    onNewProject: () -> Unit,
) {
    val theme = vm.theme
    val groups = remember(vm.sessions) { groupSessions(vm.sessions) }

    Column(
        Modifier
            .width(Ui.SidebarWidth)
            .fillMaxHeight(),
    ) {
        Spacer(Modifier.height(44.dp))
        Surface(
            onClick = onNew,
            shape = RoundedCornerShape(8.dp),
            color = theme.raised,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(36.dp),
        ) {
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(12.dp))
                Icon(Icons.Filled.Add, contentDescription = null, tint = theme.ink, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(t("Ny samtale", "New chat"), color = theme.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(32.dp)
                .clip(RoundedCornerShape(8.dp)).background(theme.raised)
                .clickable { onPalette() }
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Search, contentDescription = null, tint = theme.muted, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(t("Søk eller hopp til …", "Search or jump to …"), color = theme.muted, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
            Text("Ctrl+K", color = theme.muted.copy(alpha = 0.55f), fontSize = 10.sp)
        }

        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp)) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        t("PROSJEKTER", "PROJECTS"),
                        color = theme.muted,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.8.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).clickable { onNewProject() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = t("Nytt prosjekt", "New project"), tint = theme.muted, modifier = Modifier.size(14.dp))
                    }
                }
            }
            items(vm.projects) { project -> ProjectRow(vm, project) }
            groups.forEach { (label, list) ->
                item { SectionLabel(label, theme) }
                items(list) { session -> SessionRow(vm, session, active = session.file == vm.activeFile, onOpen = { onGo("chat") }) }
            }
            if (vm.sessions.isEmpty()) {
                item {
                    Text(
                        t("Ingen samtaler ennå", "No chats yet"),
                        color = theme.muted, fontSize = 12.5.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }

        SidebarFooter(theme, screen, onGo, onSettings, onPalette)
    }
}

@Composable
internal fun SectionLabel(label: String, theme: ThemeSpec) {
    Text(
        label,
        color = theme.muted.copy(alpha = 0.8f),
        fontSize = 10.5.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.9.sp,
        modifier = Modifier.padding(start = 14.dp, end = 12.dp, top = 18.dp, bottom = 6.dp),
    )
}

@Composable
private fun ProjectRow(vm: ChatViewModel, project: ProjectInfo) {
    val theme = vm.theme
    val hoverSource = rowHover()
    val hovered by hoverSource.collectIsHoveredAsState()
    val active = project.path == vm.activeCwd
    var renaming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    if (renaming) RenameProjectDialog(vm = vm, path = project.path, current = project.name) { renaming = false }
    if (removing) RemoveProjectDialog(vm = vm, path = project.path, name = project.name) { removing = false }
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
            .clip(RoundedCornerShape(7.dp))
            .background(when { active -> theme.raised; hovered -> theme.raised.copy(alpha = 0.55f); else -> Color.Transparent }).hoverable(hoverSource)
            .clickable { vm.newSession(project.path) }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Folder, contentDescription = null, tint = theme.muted, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            project.name,
            color = if (active) theme.ink else theme.muted,
            fontSize = 12.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (project.sessionCount > 0) {
            Text(project.sessionCount.toString(), color = theme.muted, fontSize = 11.sp)
        }
    }
    }
}

/**
 * One chat row, exactly as in the mockups: title on top, then "project · time"
 * where the project name keeps the accent colour it has everywhere else.
 */
@Composable
internal fun SessionRow(
    vm: ChatViewModel,
    session: SessionInfo,
    active: Boolean,
    showProject: Boolean = true,
    showDot: Boolean = false,
    onOpen: () -> Unit = {},
) {
    val theme = vm.theme
    val hoverSource = rowHover()
    val hovered by hoverSource.collectIsHoveredAsState()
    val unread = vm.isUnread(session)
    val accent = projectAccent(session.projectName)
    var renaming by remember { mutableStateOf(false) }
    var archiving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    if (renaming) RenameDialog(vm, session) { renaming = false }
    if (archiving) ArchiveDialog(vm, session) { archiving = false }
    if (deleting) DeleteChatDialog(vm, session) { deleting = false }
    // Labels are composed here, the menu items themselves are plain callbacks.
    val pinLabel = if (session.file in vm.pinned) t("Løsne", "Unpin") else t("Fest", "Pin")
    val renameLabel = t("Endre navn", "Rename")
    val seenLabel = t("Merk som lest", "Mark as read")
    val archiveLabel = t("Arkiver", "Archive")
    val deleteLabel = t("Slett", "Delete")
    ContextMenuArea(items = {
        listOf(
            ContextMenuItem(pinLabel) { vm.togglePin(session.file) },
            ContextMenuItem(renameLabel) { renaming = true },
            ContextMenuItem(seenLabel) { vm.markSeen(session.file, session.messageCount) },
            ContextMenuItem(archiveLabel) { archiving = true },
            ContextMenuItem(deleteLabel) { deleting = true },
        )
    }) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    active -> theme.raised
                    hovered -> theme.raised.copy(alpha = 0.55f)
                    else -> Color.Transparent
                },
            )
            .hoverable(hoverSource)
            .clickable { vm.openSession(session); onOpen() }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showDot) {
            Box(Modifier.size(5.dp).clip(CircleShape).background(if (unread) theme.brand else theme.muted.copy(alpha = 0.35f)))
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                session.title,
                color = theme.ink.copy(alpha = if (active) 1f else 0.9f),
                fontSize = 13.sp,
                fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (showProject) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        session.projectName,
                        color = accent.copy(alpha = 0.95f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val when_ = relativeShort(session.updatedAt)
                    if (when_.isNotBlank()) {
                        Text(" · $when_", color = theme.muted.copy(alpha = 0.8f), fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }
        if (!showProject) {
            Spacer(Modifier.width(8.dp))
            Text(relativeShort(session.updatedAt), color = theme.muted.copy(alpha = 0.7f), fontSize = 11.sp, maxLines = 1)
        }
    }
    }
}

/**
 * The footer from the mockups: one row with Rutiner, Verkøy and Innst.
 * "Verkøy" opens a small menu with the tool screens that used to be separate
 * footer rows, so nothing became unreachable when the footer got its new shape.
 */
@Composable
internal fun SidebarFooter(
    theme: ThemeSpec,
    screen: String,
    onGo: (String) -> Unit,
    onSettings: () -> Unit,
    onPalette: () -> Unit,
) {
    var toolsMenu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().height(46.dp)
            .background(theme.sidebar)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        FooterItem(theme, t("Rutiner", "Routines"), Icons.Outlined.NotificationsNone, selected = screen == "routines") {
            onGo(if (screen == "routines") "chat" else "routines")
        }
        Box {
            FooterItem(
                theme,
                t("Verkøy", "Tools"),
                Icons.Outlined.Build,
                selected = screen in setOf("files", "git", "terminal", "devices"),
            ) { toolsMenu = true }
            DropdownMenu(expanded = toolsMenu, onDismissRequest = { toolsMenu = false }) {
                listOf(
                    Triple("files", t("Filer", "Files"), Icons.Outlined.Folder),
                    Triple("git", t("Git", "Git"), Icons.Outlined.AccountTree),
                    Triple("terminal", t("Terminal", "Terminal"), Icons.Filled.Terminal),
                    Triple("devices", t("Enheter", "Devices"), Icons.Outlined.PhoneAndroid),
                ).forEach { (id, label, icon) ->
                    DropdownMenuItem(
                        text = { Text(label, fontSize = 12.5.sp) },
                        leadingIcon = { Icon(icon, contentDescription = null, tint = theme.muted, modifier = Modifier.size(15.dp)) },
                        onClick = { toolsMenu = false; onGo(id) },
                    )
                }
            }
        }
        FooterItem(theme, t("Innst.", "Settings"), Icons.Filled.Settings, selected = false) { onSettings() }
    }
}

@Composable
private fun FooterItem(
    theme: ThemeSpec,
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val hoverSource = rowHover()
    val hovered by hoverSource.collectIsHoveredAsState()
    Row(
        Modifier.height(32.dp).clip(RoundedCornerShape(8.dp))
            .background(when { selected -> theme.raised; hovered -> theme.raised.copy(alpha = 0.55f); else -> Color.Transparent })
            .hoverable(hoverSource).clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) theme.ink else theme.muted, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = if (selected) theme.ink else theme.muted, fontSize = 11.5.sp, maxLines = 1)
    }
}


@Composable
private fun ToolRail(theme: ThemeSpec, screen: String, onGo: (String) -> Unit) {
    val items = listOf(
        Triple("files", t("Filer", "Files"), Icons.Outlined.Folder),
        Triple("git", t("Git", "Git"), Icons.Outlined.AccountTree),
        Triple("terminal", t("Terminal", "Terminal"), Icons.Filled.Terminal),
        Triple("devices", t("Enheter", "Devices"), Icons.Outlined.PhoneAndroid),
    )
    Row(
        Modifier.fillMaxWidth().height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        items.forEach { (id, label, icon) ->
            val selected = screen == id
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(7.dp))
                    .background(if (selected) theme.raised else Color.Transparent)
                    .clickable { onGo(if (selected) "chat" else id) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = label,
                    tint = if (selected) theme.ink else theme.muted,
                    modifier = Modifier.size(17.dp))
            }
        }
    }
}

// ------------------------------------------------------------------ topbar

@Composable
private fun CodexTopBar(
    vm: ChatViewModel,
    onBack: () -> Unit,
    onOpenModels: () -> Unit,
    onSettings: () -> Unit,
    onPalette: () -> Unit,
) {
    val theme = vm.theme
    val project = vm.activeCwd.trimEnd('\\', '/').split('\\', '/').lastOrNull().orEmpty()
    Row(
        Modifier.fillMaxWidth().height(Ui.TopBarHeight).background(theme.background)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                vm.activeTitle.ifBlank { t("Ny samtale", "New chat") },
                color = theme.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val subtitle = buildList {
                if (vm.activeModelName.isNotBlank()) add(vm.activeModelName)
                if (vm.messages.isNotEmpty()) add(t("${vm.messages.size} meldinger", "${vm.messages.size} messages"))
            }.joinToString(" · ")
            if (subtitle.isNotBlank()) {
                Text(subtitle, color = theme.muted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(onClick = onPalette, modifier = Modifier.size(28.dp)) {
            Icon(Icons.Filled.Search, contentDescription = t("Søk (Ctrl+K)", "Search (Ctrl+K)"),
                tint = theme.muted, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(4.dp))
        ModelChip(vm, onOpenModels)
        Spacer(Modifier.width(8.dp))
        StatusDot(theme, vm)
        Spacer(Modifier.width(8.dp))
        IconButton(onClick = onSettings, modifier = Modifier.size(28.dp)) {
            Icon(Icons.Filled.Settings, contentDescription = t("Innstillinger", "Settings"),
                tint = theme.muted, modifier = Modifier.size(17.dp))
        }
    }
}

@Composable
private fun ModelChip(vm: ChatViewModel, onOpen: () -> Unit) {
    val theme = vm.theme
    val label = vm.activeModelName.ifBlank { t("Velg modell", "Choose model") }
    val effort = vm.thinkingLabel(vm.thinkingLevel)
    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(999.dp),
        color = theme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, theme.border),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (vm.modelSwitchText.isNotBlank()) {
                CircularProgressIndicator(Modifier.size(11.dp), strokeWidth = 1.5.dp, color = theme.brand)
            } else {
                Box(Modifier.size(6.dp).clip(CircleShape).background(theme.brand))
            }
            Spacer(Modifier.width(7.dp))
            Text(label, color = theme.ink, fontSize = 12.sp, maxLines = 1)
            if (effort.isNotBlank()) {
                Text(" · $effort", color = theme.muted, fontSize = 11.5.sp, maxLines = 1)
            }
            Spacer(Modifier.width(4.dp))
            Icon(Icons.Filled.ExpandMore, contentDescription = null, tint = theme.muted, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun StatusDot(theme: ThemeSpec, vm: ChatViewModel) {
    val color = when {
        vm.busy -> theme.brand
        vm.connected -> theme.brand.copy(alpha = 0.6f)
        else -> theme.muted.copy(alpha = 0.5f)
    }
    Box(Modifier.size(7.dp).clip(CircleShape).background(color))
}

// ------------------------------------------------------------------ thread

@Composable
private fun CodexThread(vm: ChatViewModel) {
    val theme = vm.theme
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val atBottom by remember {
        derivedStateOf {
            val info = state.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount == 0 || last >= info.totalItemsCount - 1
        }
    }
    val lastTextLen = vm.messages.lastOrNull()?.text?.length ?: 0
    val lastThinkLen = vm.messages.lastOrNull()?.thinking?.length ?: 0
    LaunchedEffect(vm.messages.size, lastTextLen, lastThinkLen, vm.busy) {
        if (vm.messages.isNotEmpty() && (vm.busy || atBottom)) {
            // A large offset is clamped to the content end, so the tail of the streaming answer stays visible.
            if (vm.busy) state.scrollToItem(vm.messages.lastIndex, 1_000_000)
            else state.animateScrollToItem(vm.messages.lastIndex, 1_000_000)
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        if (vm.messages.isEmpty()) {
            EmptyThread(vm)
        } else {
            LazyColumn(
                state = state,
                modifier = Modifier.fillMaxHeight().fillMaxWidth().widthIn(max = Ui.ContentMax).padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(vertical = 18.dp),
            ) {
                itemsIndexed(vm.messages, key = { index, entry -> entry.id + "-" + index }) { index, entry ->
                    val prev = vm.messages.subList(0, index).lastOrNull { it.timestamp > 0 }
                    if (entry.timestamp > 0 && (prev == null || dayKey(prev.timestamp) != dayKey(entry.timestamp))) {
                        DaySeparator(dayLabel(entry.timestamp))
                    }
                    MessageEntry(vm, entry)
                }
            }
            if (!atBottom && !vm.busy) {
                Surface(
                    onClick = { scope.launch { state.animateScrollToItem(vm.messages.lastIndex) } },
                    shape = CircleShape,
                    color = theme.surface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, theme.border.copy(alpha = 0.6f)),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp).size(32.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.ArrowDownward, contentDescription = t("Gå til bunn", "Jump to bottom"), tint = theme.muted, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyThread(vm: ChatViewModel) {
    val theme = vm.theme
    Column(
        Modifier.fillMaxSize().padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(t("Hva bygger vi?", "What are we building?"), color = theme.ink,
            fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        val project = vm.activeCwd.trimEnd('\\', '/').split('\\', '/').lastOrNull().orEmpty()
        if (project.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = theme.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, theme.border.copy(alpha = 0.5f)),
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(project, color = theme.muted, fontSize = 12.5.sp)
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Filled.ExpandMore, contentDescription = null, tint = theme.muted, modifier = Modifier.size(13.dp))
                }
            }
        }
        Text(
            t("Velg en samtale i sidemenyen, eller skriv en oppgave nedenfor.",
                "Pick a chat in the sidebar, or describe a task below."),
            color = theme.muted, fontSize = 13.sp,
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Suggestion(vm, t("Forklar denne kodebasen", "Explain this codebase"))
            Suggestion(vm, t("Finn og fiks en bug", "Find and fix a bug"))
            Suggestion(vm, t("Skriv tester", "Write tests"))
        }
    }
}

@Composable
private fun Suggestion(vm: ChatViewModel, text: String) {
    val theme = vm.theme
    Surface(
        onClick = { vm.send(text) },
        shape = RoundedCornerShape(999.dp),
        color = theme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, theme.border),
    ) {
        Text(text, color = theme.muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
    }
}

private fun copyTextToClipboard(text: String) {

    runCatching {
        java.awt.Toolkit.getDefaultToolkit().systemClipboard
            .setContents(java.awt.datatransfer.StringSelection(text), null)
    }
}
@Composable
private fun MessageEntry(vm: ChatViewModel, entry: Entry) {
    val theme = vm.theme
    when (entry.role) {
        "user" -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Column(horizontalAlignment = Alignment.End) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = theme.raised,
                    modifier = Modifier.widthIn(max = 560.dp),
                ) {
                    Text(
                        entry.text,
                        color = theme.ink,
                        style = Ui.body,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
                if (entry.timestamp > 0) {
                    Text(timeLabel(entry.timestamp), color = theme.muted, fontSize = 10.5.sp, modifier = Modifier.padding(top = 3.dp, end = 2.dp))
                }
            }
        }
        "tool" -> ToolEntry(theme, entry)
        "system" -> Text(entry.text, color = theme.muted, style = Ui.small)
        else -> Column(Modifier.fillMaxWidth()) {
            if (entry.thinking.isNotBlank()) ReasoningCard(theme, entry)
            if (entry.text.isNotBlank()) {
                MarkdownText(entry.text, Modifier.fillMaxWidth())
                var copied by remember(entry.id) { mutableStateOf(false) }
                androidx.compose.runtime.LaunchedEffect(copied) {
                    if (copied) { kotlinx.coroutines.delay(1500); copied = false }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.IconButton(
                        onClick = { copyTextToClipboard(entry.text); copied = true },
                        modifier = Modifier.size(24.dp),
                    ) {
                        androidx.compose.material3.Icon(
                            if (copied) androidx.compose.material.icons.Icons.Filled.Check else androidx.compose.material.icons.Icons.Filled.ContentCopy,
                            contentDescription = t("Kopier", "Copy"),
                            tint = if (copied) theme.brand else theme.muted,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    if (entry.timestamp > 0) {
                        Text(timeLabel(entry.timestamp), color = theme.muted, fontSize = 10.5.sp)
                    }
                }
                if (entry.streaming) Text("â–", color = theme.brand, fontSize = 13.sp)
            }

            if (entry.timestamp > 0) {
                Text(
                    timeLabel(entry.timestamp),
                    color = theme.muted,
                    fontSize = 10.5.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/** The model's reasoning: quiet, collapsed, with its own space instead of a card frame. */
@Composable
private fun ReasoningCard(theme: ThemeSpec, entry: Entry) {
    var open by remember(entry.id) { mutableStateOf(entry.streaming) }
    val hoverSource = rowHover()
    val hovered by hoverSource.collectIsHoveredAsState()
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(if (hovered) theme.raised.copy(alpha = 0.5f) else Color.Transparent)
                .hoverable(hoverSource)
                .clickable { open = !open }
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(5.dp).clip(CircleShape).background(theme.brand.copy(alpha = 0.8f)))
            Spacer(Modifier.width(8.dp))
            Text(
                if (entry.streaming) t("Tenker …", "Thinking …") else t("Tenkte", "Thought"),
                color = theme.muted,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.width(6.dp))
            Text("${entry.thinking.length} " + t("tegn", "chars"), color = theme.muted.copy(alpha = 0.6f), fontSize = 10.5.sp)
            Spacer(Modifier.weight(1f))
            Icon(
                if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = null, tint = theme.muted, modifier = Modifier.size(15.dp),
            )
        }
        if (open) {
            Row(Modifier.fillMaxWidth().padding(start = 10.dp)) {
                Box(Modifier.width(1.5.dp).heightIn(min = 12.dp).background(theme.border.copy(alpha = 0.6f)))
                Text(
                    entry.thinking,
                    color = theme.muted,
                    style = Ui.small,
                    modifier = Modifier.padding(start = 10.dp, top = 2.dp, bottom = 6.dp, end = 6.dp),
                )
            }
        }
    }
}

/**
 * A tool call: what ran, and what came back. Results that look like a unified diff
 * are rendered line by line in green/red instead of as a wall of monospace text.
 */
@Composable
private fun ToolEntry(theme: ThemeSpec, entry: Entry) {
    var open by remember(entry.id) { mutableStateOf(false) }
    val hoverSource = rowHover()
    val hovered by hoverSource.collectIsHoveredAsState()
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = theme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, theme.border.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth()
                    .background(if (hovered) theme.raised.copy(alpha = 0.45f) else Color.Transparent)
                    .hoverable(hoverSource)
                    .clickable { open = !open }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(7.dp).clip(CircleShape)
                        .background(if (entry.isError) Color(0xFFE5534B) else theme.brand),
                )
                Spacer(Modifier.width(9.dp))
                Text(
                    entry.toolName.ifBlank { t("verktøy", "tool") },
                    color = theme.ink,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
                if (entry.command.isNotBlank()) {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        entry.command.lineSequence().first(),
                        color = theme.muted,
                        style = Ui.code,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (entry.isError) {
                    Spacer(Modifier.width(8.dp))
                    Text(t("feil", "error"), color = Color(0xFFE5534B), fontSize = 10.5.sp)
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null, tint = theme.muted, modifier = Modifier.size(16.dp),
                )
            }
            if (open) {
                Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp)) {
                    if (entry.command.isNotBlank()) {
                        ToolBlockLabel(t("Kommando", "Command"), theme)
                        ToolBlock(entry.command, theme)
                    }
                    val body = toolText(entry.text)
                    if (body.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        ToolBlockLabel(if (entry.isError) t("Feil", "Error") else t("Resultat", "Result"), theme)
                        if (looksLikeDiff(body)) {
                            DiffBlock(body, theme)
                        } else {
                            ToolBlock(body, theme)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolBlockLabel(text: String, theme: ThemeSpec) {
    Text(
        text.uppercase(),
        color = theme.muted.copy(alpha = 0.85f),
        fontSize = 9.5.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.7.sp,
        modifier = Modifier.padding(bottom = 4.dp),
    )
}

/** Monospace output in its own well, capped in height so a long build log cannot swallow the chat. */
@Composable
private fun ToolBlock(text: String, theme: ThemeSpec) {
    val shown = if (text.length > 40_000) text.take(40_000) + "\n…" else text
    Box(
        Modifier.fillMaxWidth().heightIn(max = 260.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(theme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(shown, color = theme.ink.copy(alpha = 0.9f), style = Ui.code)
    }
}

/**
 * Tool results arrive as JSON (often `[{"text": "..."}]`). Unwrap that once so the
 * card shows the command's own output instead of escaped JSON.
 */
private fun toolText(raw: String): String {
    val trimmed = raw.trim()
    if (!trimmed.startsWith("[") || !trimmed.contains("\"text\"")) return raw
    val unwrapped = runCatching {
        val array = org.json.JSONArray(trimmed)
        buildString {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val text = item.optString("text")
                if (text.isNotBlank()) append(text)
            }
        }
    }.getOrNull()
    return unwrapped?.ifBlank { raw } ?: raw
}

private fun looksLikeDiff(text: String): Boolean {
    if (!text.contains('\n')) return false
    var plus = 0
    var minus = 0
    for (line in text.lineSequence().take(120)) {
        when {
            line.startsWith("@@") -> return true
            line.startsWith("+") && !line.startsWith("+++") -> plus++
            line.startsWith("-") && !line.startsWith("---") -> minus++
        }
    }
    return plus > 0 && minus > 0
}

private val ADD_BG = Color(0x1F3FB950)
private val DEL_BG = Color(0x1FF85149)
private val ADD_INK = Color(0xFF4CC38A)
private val DEL_INK = Color(0xFFF08C86)

/** Unified diff: green additions, red removals, muted hunk headers. */
@Composable
private fun DiffBlock(text: String, theme: ThemeSpec) {
    val lines = text.lineSequence().take(600).toList()
    Column(
        Modifier.fillMaxWidth().heightIn(max = 300.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(theme.background)
            .verticalScroll(rememberScrollState())
            .padding(vertical = 6.dp),
    ) {
        for (line in lines) {
            val (background, ink) = when {
                line.startsWith("@@") -> theme.brand.copy(alpha = 0.10f) to theme.brand
                line.startsWith("+") && !line.startsWith("+++") -> ADD_BG to ADD_INK
                line.startsWith("-") && !line.startsWith("---") -> DEL_BG to DEL_INK
                line.startsWith("diff --git") || line.startsWith("index ") -> Color.Transparent to theme.muted
                else -> Color.Transparent to theme.ink.copy(alpha = 0.85f)
            }
            Text(
                line.ifBlank { " " },
                color = ink,
                style = Ui.code,
                maxLines = 1,
                overflow = TextOverflow.Clip,
                softWrap = false,
                modifier = Modifier.fillMaxWidth().background(background).padding(horizontal = 10.dp),
            )
        }
    }
}
// ---------------------------------------------------------------- composer

@Composable
private fun CodexComposer(vm: ChatViewModel, onOpenModels: () -> Unit) {
    val theme = vm.theme
    val working = vm.busy || vm.modelSwitchPercent in 0..99
    var composerFocused by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = Ui.ContentMax).fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp)) {
            if (vm.assistantStep.isNotBlank()) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val pulsing = vm.assistantPhase != AssistantPhase.Ready &&
                        vm.assistantPhase != AssistantPhase.Listening
                    Box(
                        Modifier.size(7.dp).clip(CircleShape)
                            .background(if (pulsing) theme.brand else theme.brand.copy(alpha = 0.45f)),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(vm.assistantStep, color = theme.muted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (vm.ompMissing || vm.ompInstallBusy || vm.ompInstallError.isNotBlank()) {
                // Guided OMP installation: the PC has no agent yet, so the app
                // downloads and installs it there instead of asking the user to
                // open a terminal.
                Column(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(8.dp)).background(theme.brand.copy(alpha = 0.10f))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                ) {
                    Text(
                        if (vm.ompInstallError.isNotBlank() || vm.ompInstall != null) vm.ompInstallLabel()
                        else t("OMP mangler på PC-en. Appen kan installere det for deg.",
                            "OMP is missing on the PC. The app can install it for you."),
                        color = if (vm.ompInstallError.isNotBlank()) Color(0xFFE5534B) else theme.muted,
                        fontSize = 12.sp,
                    )
                    val percent = vm.ompInstallPercent()
                    if (vm.ompInstallBusy) {
                        Spacer(Modifier.height(7.dp))
                        if (percent >= 0) {
                            LinearProgressIndicator(progress = percent / 100f, modifier = Modifier.fillMaxWidth().height(3.dp))
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp))
                        }
                    }
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (!vm.ompInstallBusy) {
                            Text(
                                if (vm.ompInstallError.isNotBlank()) t("Prøv igjen", "Retry") else t("Installer OMP", "Install OMP"),
                                color = theme.brand, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { vm.installOmp() }.padding(vertical = 2.dp),
                            )
                        }
                        Text(
                            t("Lukk", "Dismiss"),
                            color = theme.muted, fontSize = 12.sp,
                            modifier = Modifier.clickable { vm.dismissOmpInstall() }.padding(vertical = 2.dp),
                        )
                    }
                }
            }
            if (vm.loopGuardText.isNotBlank()) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(8.dp)).background(Color(0x22E5534B))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(vm.loopGuardText, color = Color(0xFFE5534B), fontSize = 12.sp, modifier = Modifier.weight(1f))
                    if (vm.loopGuardCanRetry) {
                        Text(
                            t("Prøv igjen", "Retry"),
                            color = Color(0xFFE5534B), fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { vm.retryLast() }.padding(horizontal = 8.dp),
                        )
                    }
                    IconButton(onClick = { vm.clearLoopGuard() }, modifier = Modifier.size(22.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = null, tint = Color(0xFFE5534B), modifier = Modifier.size(14.dp))
                    }
                }
            }
            if (vm.contextNoticeLevel.isNotBlank()) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(8.dp)).background(theme.raised)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(vm.contextNoticeText, color = theme.ink, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Text(
                        t("Komprimer", "Compact"),
                        color = theme.brand, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { vm.compactContext() }.padding(horizontal = 8.dp),
                    )
                }
            }
            if (vm.error.isNotBlank()) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(8.dp)).background(Color(0x22E5534B))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(vm.error, color = Color(0xFFE5534B), fontSize = 12.sp, modifier = Modifier.weight(1f))
                    if (vm.error.contains("Konteksten er full", ignoreCase = true)) {
                        Text(
                            t("Ny samtale", "New chat"),
                            color = Color(0xFFE5534B),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable {
                                vm.clearError()
                                vm.newSession(vm.activeCwd)
                            }.padding(horizontal = 8.dp),
                        )
                    }
                    if (vm.error.contains("lokal modell jobber", ignoreCase = true)) {
                        Text(
                            t("Frigjør", "Release"),
                            color = Color(0xFFE5534B),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { vm.releaseGpu() }.padding(horizontal = 8.dp),
                        )
                    }
                    IconButton(onClick = { vm.clearError() }, modifier = Modifier.size(22.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = null, tint = Color(0xFFE5534B), modifier = Modifier.size(14.dp))
                    }
                }
            }
            if (vm.assistantNotice.isNotBlank()) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(8.dp)).background(theme.raised.copy(alpha = 0.6f))
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(vm.assistantNotice, color = theme.muted, fontSize = 11.5.sp, modifier = Modifier.weight(1f))
                    IconButton(onClick = { vm.clearAssistantNotice() }, modifier = Modifier.size(20.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = null, tint = theme.muted, modifier = Modifier.size(12.dp))
                    }
                }
            }
            androidx.compose.runtime.LaunchedEffect(vm.modelSwitchText) {
                val ready = vm.modelSwitchText.startsWith("Modell klar") || vm.modelSwitchText.startsWith("Skyen er klar")
                if (ready) {
                    kotlinx.coroutines.delay(2500)
                    vm.clearModelSwitchText()
                }
            }
            if (vm.modelSwitchText.isNotBlank()) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        vm.modelSwitchText,
                        color = theme.brand,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (vm.modelSwitchPercent in 0..99) {
                        Text("${vm.modelSwitchPercent} %", color = theme.muted, fontSize = 11.sp)
                    }
                }
                if (vm.modelSwitchPercent in 0..99) {
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = vm.modelSwitchPercent / 100f,
                        modifier = Modifier.fillMaxWidth().height(2.dp).padding(bottom = 6.dp),
                        color = theme.brand,
                        trackColor = theme.raised,
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = theme.surface,
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    if (composerFocused) theme.brand.copy(alpha = 0.55f) else theme.border.copy(alpha = 0.45f),
                ),
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Box(Modifier.fillMaxWidth().heightIn(min = 24.dp, max = 160.dp)) {
                        if (vm.draft.isBlank()) {
                            Text(t("Skriv en oppgave …", "Write a task …"), color = theme.muted, fontSize = 14.sp)
                        }
                        BasicTextField(
                            value = vm.draft,
                            onValueChange = { vm.updateDraft(it) },
                            textStyle = Ui.body.copy(color = theme.ink),
                            cursorBrush = SolidColor(theme.brand),
                            modifier = Modifier.fillMaxWidth().onFocusChanged { composerFocused = it.isFocused }.onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown && event.key == Key.Enter && !event.isShiftPressed) {
                                    if (vm.busy) vm.stop() else vm.send(vm.draft)
                                    true
                                } else false
                            },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ModeChips(vm)
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            onClick = onOpenModels,
                            shape = RoundedCornerShape(999.dp),
                            color = theme.raised,
                        ) {
                            Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    t("Velg modell", "Choose model"),
                                    color = theme.muted, fontSize = 11.5.sp, maxLines = 1,
                                )
                                Spacer(Modifier.width(4.dp))
                                Icon(Icons.Filled.ExpandMore, contentDescription = null, tint = theme.muted, modifier = Modifier.size(13.dp))
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        if (vm.assistantListening) {
                            AssistantWave(vm, theme)
                            Spacer(Modifier.width(8.dp))
                        }
                        Surface(
                            onClick = { vm.toggleAssistantMic() },
                            shape = CircleShape,
                            color = if (vm.assistantListening) theme.brand.copy(alpha = 0.22f) else theme.raised,
                            modifier = Modifier.size(30.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Filled.Mic,
                                    contentDescription = t("Snakk", "Speak"),
                                    tint = if (vm.assistantListening) theme.brand else theme.muted,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            onClick = { if (working) vm.stop() else vm.send(vm.draft) },
                            shape = CircleShape,
                            color = if (working) theme.raised else theme.brand,
                            modifier = Modifier.size(30.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    if (working) Icons.Filled.Stop else Icons.Filled.ArrowUpward,
                                    contentDescription = if (working) t("Stopp", "Stop") else t("Send", "Send"),
                                    tint = if (working) theme.ink else theme.background,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantWave(vm: ChatViewModel, theme: ThemeSpec) {
    val level = vm.assistantLevel
    Row(verticalAlignment = Alignment.CenterVertically) {
        val weights = floatArrayOf(0.5f, 1f, 0.7f)
        weights.forEach { weight ->
            val height = (3f + level * 13f * weight).dp
            Box(
                Modifier.width(2.5.dp).height(height)
                    .clip(RoundedCornerShape(2.dp))
                    .background(theme.brand.copy(alpha = 0.85f)),
            )
            Spacer(Modifier.width(2.dp))
        }
    }
}

@Composable
private fun ModeChips(vm: ChatViewModel) {
    val theme = vm.theme
    val options = listOf(
        "chat" to t("Chat", "Chat"),
        "plan" to t("Plan", "Plan"),
        "build" to t("Bygg", "Build"),
    )
    Row(
        Modifier.clip(RoundedCornerShape(999.dp)).background(theme.raised).padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((id, label) in options) {
            val active = vm.chatMode == id
            Box(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (active) theme.brand.copy(alpha = 0.18f) else Color.Transparent)
                    .selectable(
                        selected = active,
                        role = androidx.compose.ui.semantics.Role.RadioButton,
                        onClick = { vm.chooseChatMode(id) },
                    )
                    .padding(horizontal = 11.dp, vertical = 5.dp),
            ) {
                Text(
                    label,
                    color = if (active) theme.brand else theme.muted,
                    fontSize = 11.5.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CodexStatusLine(vm: ChatViewModel) {
    val theme = vm.theme
    LaunchedEffect(vm.modelSwitchUntil) {
        if (vm.modelSwitchUntil in 1..(Long.MAX_VALUE / 2)) {
            val left = vm.modelSwitchUntil - System.currentTimeMillis()
            if (left > 0) kotlinx.coroutines.delay(left)
            if (System.currentTimeMillis() >= vm.modelSwitchUntil) vm.expireModelSwitch()
        }
    }
    val rate = vm.stream.tokensPerSecond
    val context = buildString {
        if (vm.activeModelName.isNotBlank()) append(vm.activeModelName)
        if (rate > 0) { if (isNotEmpty()) append(" · "); append("${rate.toInt()} tok/s") }
        if (vm.contextTokens > 0) {
            if (isNotEmpty()) append(" · ")
            append(formatTokenCount(vm.contextTokens))
            if (vm.contextWindow > 0) append(" / " + formatTokenCount(vm.contextWindow))
            append(" tok")
        }
        if (vm.busy && vm.stream.phase.isNotBlank()) { if (isNotEmpty()) append(" · "); append(vm.stream.phase) }
    }
    val window = vm.contextWindow
    val tokens = vm.contextTokens
    val ratio = if (window > 0) (tokens.toFloat() / window).coerceIn(0f, 1f) else 0f
    val barColor = when {
        ratio < 0.6f -> Color(0xFF4CC26A)
        ratio < 0.85f -> Color(0xFFE0A93B)
        else -> Color(0xFFE5534B)
    }
    val switching = vm.modelSwitchText.isNotBlank()
    Row(
        Modifier.fillMaxWidth().height(26.dp).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (switching) vm.modelSwitchText else context,
            color = if (switching) theme.brand else theme.muted.copy(alpha = 0.8f),
            fontSize = 10.5.sp,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        if (!switching && window > 0) {
            Box(
                Modifier.width(90.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(theme.raised),
            ) {
                Box(
                    Modifier.fillMaxHeight()
                        .fillMaxWidth(ratio.coerceAtLeast(0.02f))
                        .clip(RoundedCornerShape(2.dp))
                        .background(barColor),
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                formatTokenCount(tokens) + " / " + formatTokenCount(window),
                color = theme.muted.copy(alpha = 0.8f),
                fontSize = 10.5.sp,
            )
        }
    }
}

// ---------------------------------------------------------- command overlay

@Composable
private fun CommandOverlay(vm: ChatViewModel, onDismiss: () -> Unit, onGo: (String) -> Unit) {
    val theme = vm.theme
    var query by remember { mutableStateOf("") }
    val actions = listOf(
        Triple(t("Ny samtale", "New chat"), "chat", Icons.Filled.Add),
        Triple(t("Filer", "Files"), "files", Icons.Outlined.Folder),
        Triple(t("Git", "Git"), "git", Icons.Outlined.AccountTree),
        Triple(t("Terminal", "Terminal"), "terminal", Icons.Filled.Terminal),
        Triple(t("Enheter", "Devices"), "devices", Icons.Outlined.PhoneAndroid),
    )
    val sessions = remember(vm.sessions, query) {
        if (query.isBlank()) emptyList() else vm.sessions.filter { it.title.contains(query, true) }.take(6)
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFF141417),
                border = androidx.compose.foundation.BorderStroke(1.dp, theme.border),
                modifier = Modifier.padding(top = 96.dp).width(560.dp),
            ) {
                Column {
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = Ui.body.copy(color = theme.ink),
                        cursorBrush = SolidColor(theme.brand),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        decorationBox = { inner ->
                            if (query.isBlank()) Text(t("Søk eller hopp til …", "Search or jump to …"), color = theme.muted, fontSize = 14.sp)
                            inner()
                        },
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(theme.border))
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(actions.filter { query.isBlank() || it.first.contains(query, true) }) { action ->
                            PaletteRow(theme, action.first, action.third) {
                                onDismiss()
                                if (action.second == "chat") vm.newSession(vm.activeCwd) else onGo(action.second)
                            }
                        }
                        if (sessions.isNotEmpty()) {
                            item { SectionLabel(t("SAMTALER", "CHATS"), theme) }
                            items(sessions) { session ->
                                PaletteRow(theme, session.title, Icons.Filled.ChevronRight) {
                                    onDismiss()
                                    vm.openSession(session)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PaletteRow(theme: ThemeSpec, label: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = theme.muted, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, color = theme.ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ------------------------------------------------------------------ helpers

internal fun groupSessions(sessions: List<SessionInfo>): List<Pair<String, List<SessionInfo>>> {
    if (sessions.isEmpty()) return emptyList()
    val now = System.currentTimeMillis()
    val day = 86_400_000L
    val labels = linkedMapOf<String, MutableList<SessionInfo>>()
    sessions.sortedByDescending { it.updatedAt }.forEach { session ->
        val age = now - session.updatedAt
        val label = when {
            age < day -> "I DAG"
            age < 2 * day -> "I GÅR"
            age < 7 * day -> "SISTE 7 DAGER"
            else -> "ELDRE"
        }
        labels.getOrPut(label) { mutableListOf() }.add(session)
    }
    return labels.map { it.key to it.value.toList() }
}

private fun relative(ts: Long): String {
    if (ts <= 0) return ""
    val diff = System.currentTimeMillis() - ts
    val minutes = diff / 60_000
    return when {
        minutes < 1 -> "nå"
        minutes < 60 -> "${minutes} m"
        minutes < 24 * 60 -> "${minutes / 60} t"
        else -> SimpleDateFormat("d.MM", Locale.getDefault()).format(Date(ts))
    }
}

/** Mockup wording: 16:41 today, «i går», «3 d», «27. nov» older. */
@Composable
private fun relativeShort(ts: Long): String {
    if (ts <= 0) return ""
    val now = System.currentTimeMillis()
    val diff = now - ts
    val minutes = diff / 60_000
    if (minutes < 1) return t("nå", "now")
    val today = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(now))
    val then = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(ts))
    if (today == then) return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts))
    val yesterday = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(now - 86_400_000L))
    if (then == yesterday) return t("i går", "yesterday")
    if (minutes < 7 * 24 * 60) return t("${diff / 86_400_000L} d", "${diff / 86_400_000L} d")
    return SimpleDateFormat("d. MMM", Locale.getDefault()).format(Date(ts))
}

private fun formatTokenCount(value: Int): String = when {
    value >= 1_000_000 -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
    value >= 1_000 -> String.format(Locale.US, "%.0fK", value / 1_000.0)
    else -> value.toString()
}
enum class ResizeEdge { N, S, E, W, NE, NW, SE, SW }

/** Invisible 6 dp grips on the frameless window's edges and corners. */
@Composable
private fun ResizeHandles(controls: WindowControls) {
    val t = 6.dp
    @Composable fun grip(edge: ResizeEdge, modifier: Modifier, cursor: Int) {
        Box(
            modifier.pointerHoverIcon(PointerIcon(Cursor(cursor))).pointerInput(edge) {
                detectDragGestures { change, drag ->
                    change.consume()
                    controls.resizeBy(edge, drag.x.toInt(), drag.y.toInt())
                }
            },
        )
    }
    Box(Modifier.fillMaxSize()) {
        grip(ResizeEdge.N, Modifier.align(Alignment.TopCenter).fillMaxWidth().height(t), Cursor.N_RESIZE_CURSOR)
        grip(ResizeEdge.S, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(t), Cursor.S_RESIZE_CURSOR)
        grip(ResizeEdge.W, Modifier.align(Alignment.CenterStart).fillMaxHeight().width(t), Cursor.W_RESIZE_CURSOR)
        grip(ResizeEdge.E, Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(t), Cursor.E_RESIZE_CURSOR)
        grip(ResizeEdge.NW, Modifier.align(Alignment.TopStart).size(t * 2), Cursor.NW_RESIZE_CURSOR)
        grip(ResizeEdge.NE, Modifier.align(Alignment.TopEnd).size(t * 2), Cursor.NE_RESIZE_CURSOR)
        grip(ResizeEdge.SW, Modifier.align(Alignment.BottomStart).size(t * 2), Cursor.SW_RESIZE_CURSOR)
        grip(ResizeEdge.SE, Modifier.align(Alignment.BottomEnd).size(t * 2), Cursor.SE_RESIZE_CURSOR)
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
        Text(label.uppercase(), color = LocalThemeSpec.current.muted, fontSize = 10.5.sp, letterSpacing = 0.6.sp)
    }
}
