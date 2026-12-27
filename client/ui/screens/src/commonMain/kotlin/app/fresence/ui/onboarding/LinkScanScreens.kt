package app.fresence.ui.onboarding

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.rememberLayoutClass
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.link_arriving
import app.fresence.ui.resources.link_confirm_link
import app.fresence.ui.resources.link_scan_new_camera
import app.fresence.ui.resources.link_scan_new_field
import app.fresence.ui.resources.link_scan_new_paste
import app.fresence.ui.resources.link_scan_new_show
import app.fresence.ui.resources.link_scan_new_title_account
import app.fresence.ui.resources.link_scan_new_title_new
import app.fresence.uikit.BackHandler
import app.fresence.uikit.Button
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticOnChange
import app.fresence.uikit.IconButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.Tooltip
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.resources.action_back
import app.fresence.uikit.safeDrawingAboveKeyboard
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.swapInPlace
import app.fresence.uikit.theme.VideoPalette
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

private val ContentWidth = 480.dp
private val ButtonHeight = 56.dp
private val QuietHeight = 48.dp
private val FadeLength = 96.dp
private val CameraShade = VideoPalette.CameraBackdrop.copy(alpha = 0.6f)
private val TopFade = Brush.verticalGradient(listOf(CameraShade, Color.Transparent))
private val BottomFade = Brush.verticalGradient(listOf(Color.Transparent, CameraShade, VideoPalette.CameraBackdrop.copy(alpha = 0.75f)))

@Composable
fun NewScanScreen(state: NewScanState<*>, platform: Platform, onBack: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val ui by state.ui.collectAsStateWithLifecycle()
    val leaving by state.leaving.collectAsStateWithLifecycle()
    val dialog = rememberLayoutClass(platform.hasHover) == LayoutClass.DESKTOP
    HapticOnChange(ui.outcome())
    val rooms = when (val shown = ui) {
        is NewScanUi.AskLeave -> shown.rooms
        is NewScanUi.Leaving -> shown.rooms
        is NewScanUi.Scanning, NewScanUi.Requesting, is NewScanUi.Waiting, NewScanUi.Done -> emptyList()
    }
    val leave = {
        state.dismiss()
        onBack()
    }
    AnimatedContent(ui, modifier.fillMaxSize(), transitionSpec = { swapInPlace() }, contentKey = { it.step() }, label = "new_scan_step") { shown ->
        when (shown) {
            is NewScanUi.Scanning, is NewScanUi.AskLeave -> ScanStep(
                platform,
                Res.string.link_scan_new_title_new,
                (shown as? NewScanUi.Scanning)?.problem,
                state::scanned,
                state::paste,
                leave,
            )

            is NewScanUi.Leaving -> if (shown.rooms.isEmpty()) {
                LinkBusy(leaving, state::cancelLeaving, leave)
            } else {
                ScanStep(platform, Res.string.link_scan_new_title_new, null, state::scanned, state::paste, onBack = {})
            }

            NewScanUi.Requesting -> LinkBusy(leaving, state::cancelLeaving, leave)
            is NewScanUi.Waiting -> LinkWaiting(shown.check, LinkPeer.Other, leave)
            NewScanUi.Done -> LinkDone(if (platform.hasHover) LinkPeer.Computer else LinkPeer.Phone, thisDevice = true, onDone)
        }
    }
    if (rooms.isNotEmpty()) {
        LeaveRoomsSheet(
            rooms.map { it.value },
            leaving = leaving,
            dialog = dialog,
            onLeave = state::leave,
            onCancelLeaving = state::cancelLeaving,
            onDismiss = if (ui is NewScanUi.Leaving) leave else state::cancelLeave,
        )
    }
}

private fun NewScanUi.step() = when (this) {
    is NewScanUi.Scanning, is NewScanUi.AskLeave -> "scan"
    is NewScanUi.Leaving -> if (rooms.isEmpty()) "busy" else "scan"
    NewScanUi.Requesting -> "busy"
    is NewScanUi.Waiting -> "waiting"
    NewScanUi.Done -> "done"
}

private fun NewScanUi.outcome(): Haptic? = when (this) {
    NewScanUi.Done -> Haptic.JOINED
    is NewScanUi.Scanning -> Haptic.JOIN_FAILED.takeIf { problem != null }
    is NewScanUi.AskLeave, is NewScanUi.Leaving, NewScanUi.Requesting, is NewScanUi.Waiting -> null
}

@Composable
fun AccountScanScreen(
    state: AccountScanState,
    platform: Platform,
    onBack: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    onShowCode: (() -> Unit)? = null,
) {
    val ui by state.ui.collectAsStateWithLifecycle()
    val dialog = rememberLayoutClass(platform.hasHover) == LayoutClass.DESKTOP
    HapticOnChange(ui.outcome())
    AnimatedContent(
        ui,
        modifier.fillMaxSize(),
        transitionSpec = { swapInPlace() },
        contentKey = { it == AccountScanUi.Done },
        label = "account_scan_step",
    ) { shown ->
        if (shown == AccountScanUi.Done) {
            LinkDone(LinkPeer.Other, thisDevice = false, onDone)
        } else {
            ScanStep(
                platform,
                Res.string.link_scan_new_title_account,
                (shown as? AccountScanUi.Scanning)?.problem,
                state::scanned,
                state::paste,
                onBack,
                onShowCode = onShowCode,
            )
        }
    }
    (ui as? AccountScanUi.Confirm)?.let {
        LinkConfirmSheet(
            it.code,
            LinkPeer.Other,
            busy = it.adding,
            dialog = dialog,
            onLink = state::link,
            onCancel = state::cancel,
            problem = it.problem,
            dismissible = !it.serverLeaving,
        )
    }
}

@Composable
fun OutsideLinkConfirm(state: AccountScanState, platform: Platform, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val ui by state.ui.collectAsStateWithLifecycle()
    val dialog = rememberLayoutClass(platform.hasHover) == LayoutClass.DESKTOP
    HapticOnChange(ui.outcome())
    val confirm = ui as? AccountScanUi.Confirm
    val close by rememberUpdatedState(onClose)
    if (confirm == null) {
        LaunchedEffect(state) { close() }
        return
    }
    LinkConfirmSheet(
        confirm.code,
        LinkPeer.Other,
        busy = confirm.adding,
        dialog = dialog,
        onLink = state::link,
        onCancel = onClose,
        modifier = modifier,
        problem = confirm.problem,
        dismissible = !confirm.serverLeaving,
    )
}

private fun AccountScanUi.outcome(): Haptic? = when (this) {
    AccountScanUi.Done -> Haptic.JOINED
    is AccountScanUi.Scanning -> Haptic.JOIN_FAILED.takeIf { problem != null }
    is AccountScanUi.Confirm -> Haptic.JOIN_FAILED.takeIf { problem != null }
}

@Composable
private fun ScanStep(
    platform: Platform,
    pasteTitle: StringResource,
    problem: LinkProblem?,
    onScan: (String) -> Unit,
    onPaste: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onShowCode: (() -> Unit)? = null,
) {
    val scanner = platform.qrScanner
    var unavailable by remember { mutableStateOf(false) }
    var pasting by rememberSaveable { mutableStateOf(false) }
    val camera = scanner != null && !unavailable
    val back = { if (camera && pasting) pasting = false else onBack() }
    BackHandler(onBack = back)
    if (scanner == null || unavailable || pasting) {
        LinkPage(back, modifier) {
            PasteCode(stringResource(pasteTitle), problem, onPaste)
            onShowCode?.let { QuietButton(stringResource(Res.string.link_scan_new_show), it) }
        }
    } else {
        Box(modifier.fillMaxSize().background(VideoPalette.CameraBackdrop)) {
            scanner.Viewfinder(onScan, { unavailable = true }, Modifier.fillMaxSize())
            Box(
                Modifier.fillMaxWidth().background(TopFade).windowInsetsPadding(WindowInsets.safeDrawingWithoutKeyboard)
                    .padding(start = 12.dp, top = 8.dp, end = 12.dp, bottom = FadeLength),
            ) {
                LinkBack(back, VideoPalette.OnCamera)
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(BottomFade).windowInsetsPadding(WindowInsets.safeDrawingWithoutKeyboard)
                    .padding(start = 24.dp, top = FadeLength, end = 24.dp, bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AnimatedContent(problem, transitionSpec = { swapInPlace() }, contentAlignment = Alignment.Center, label = "scan_line") { said ->
                    Text(
                        stringResource(said?.let(::problemText) ?: Res.string.link_scan_new_camera),
                        color = VideoPalette.OnCamera,
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuietButton(stringResource(Res.string.link_scan_new_paste), { pasting = true }, color = VideoPalette.OnCamera)
                    onShowCode?.let { QuietButton(stringResource(Res.string.link_scan_new_show), it, color = VideoPalette.OnCamera) }
                }
            }
        }
    }
}

@Composable
fun PasteCode(title: String, problem: LinkProblem?, onSubmit: (String) -> Unit, modifier: Modifier = Modifier) {
    var code by rememberSaveable { mutableStateOf("") }
    var edited by rememberSaveable(problem) { mutableStateOf(false) }
    val shown = problem.takeUnless { edited }
    val submit = {
        if (code.isNotBlank()) {
            edited = false
            onSubmit(code)
        }
    }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(title, Modifier.fillMaxWidth(), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        OutlinedTextField(
            code,
            {
                edited = edited || it != code
                code = it
            },
            Modifier.fillMaxWidth().focusRequester(rememberFocusOnShow()),
            label = { Text(stringResource(Res.string.link_scan_new_field)) },
            singleLine = true,
            isError = shown != null,
            supportingText = shown?.let { { Text(stringResource(problemText(it))) } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
        )
        Button(
            onClick = submit,
            enabled = code.isNotBlank(),
            shapes = ButtonDefaults.shapes(),
            modifier = Modifier.fillMaxWidth().heightIn(min = ButtonHeight),
        ) {
            Text(stringResource(Res.string.link_confirm_link), style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
internal fun LinkPage(onBack: (() -> Unit)?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawingAboveKeyboard), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = ContentWidth).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 64.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            content()
        }
        Box(Modifier.align(Alignment.TopStart).padding(horizontal = 12.dp, vertical = 8.dp)) { LinkBack(onBack) }
    }
}

@Composable
internal fun LinkArriving(onBack: () -> Unit, modifier: Modifier = Modifier) {
    BackHandler { onBack() }
    LinkPage(onBack, modifier) {
        LoadingIndicator()
        Text(stringResource(Res.string.link_arriving), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
    }
}

@Composable
private fun LinkBack(onBack: (() -> Unit)?, tint: Color = MaterialTheme.colorScheme.onSurface) {
    val label = stringResource(KitRes.string.action_back)
    Tooltip(label) {
        IconButton(onClick = { onBack?.invoke() }, Modifier.size(QuietHeight), enabled = onBack != null) {
            Symbol("arrow_back", contentDescription = label, tint = tint)
        }
    }
}

@Composable
internal fun QuietButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    TextButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = QuietHeight),
        enabled = enabled,
        shapes = ButtonDefaults.shapes(),
        colors = ButtonDefaults.textButtonColors(contentColor = color),
    ) {
        Text(text, style = MaterialTheme.typography.titleSmall)
    }
}
