package app.fresence.ui.onboarding

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.BusyLabel
import app.fresence.ui.connection.ServerAction
import app.fresence.ui.offer.ProblemFace
import app.fresence.ui.offer.TicketProblem
import app.fresence.ui.offer.rememberOfferQr
import app.fresence.ui.offer.rememberQrScan
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.Platform
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_done
import app.fresence.ui.resources.action_paste
import app.fresence.ui.resources.action_scan
import app.fresence.ui.resources.device_link_code_not_made
import app.fresence.ui.resources.device_link_existing_add
import app.fresence.ui.resources.device_link_existing_added
import app.fresence.ui.resources.device_link_existing_added_body
import app.fresence.ui.resources.device_link_existing_body
import app.fresence.ui.resources.device_link_existing_input
import app.fresence.ui.resources.device_link_existing_title
import app.fresence.ui.resources.device_link_new_title
import app.fresence.ui.resources.device_link_new_waiting
import app.fresence.ui.resources.device_link_problem_code_used
import app.fresence.ui.resources.device_link_problem_expired
import app.fresence.ui.resources.device_link_problem_failed
import app.fresence.ui.resources.device_link_problem_for_new_device
import app.fresence.ui.resources.device_link_problem_from_new_device
import app.fresence.ui.resources.device_link_problem_invalid
import app.fresence.ui.resources.device_link_problem_offline
import app.fresence.ui.resources.device_link_problem_other_server
import app.fresence.ui.resources.device_link_problem_refused
import app.fresence.ui.resources.invite_offline
import app.fresence.ui.resources.invite_offline_hint
import app.fresence.ui.resources.scan_failed
import app.fresence.uikit.BackHandler
import app.fresence.uikit.Button
import app.fresence.uikit.CopiedHold
import app.fresence.uikit.CopySymbol
import app.fresence.uikit.Disclosed
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticOnChange
import app.fresence.uikit.IconButton
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.OutlinedButton
import app.fresence.uikit.PressSurface
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.limitText
import app.fresence.uikit.rememberAnswer
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.rememberPaste
import app.fresence.uikit.resources.action_back
import app.fresence.uikit.resources.action_copied
import app.fresence.uikit.resources.action_copy
import app.fresence.uikit.safeDrawingAboveKeyboard
import app.fresence.uikit.theme.QrPlate
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

private val ContentWidth = 480.dp
private val QrSize = 220.dp
private val DesktopContentWidth = 560.dp
private val DesktopQrSize = 320.dp
private val DesktopInset = 64.dp
private val QrPadding = 16.dp
private val ButtonHeight = 48.dp
private val HeadingGap = 24.dp

// onBack: null while leaving is not possible. onDone: the new device got its account, or the existing device is finished.
@Composable
fun LinkDeviceScreen(
    state: LinkDeviceState,
    platform: Platform,
    onBack: (() -> Unit)?,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    layout: LayoutClass = LayoutClass.PHONE,
    onServer: (() -> Unit)? = null,
) {
    val ui by state.ui.collectAsStateWithLifecycle()
    HapticOnChange(ui.outcome())
    LinkDeviceContent(
        ui, platform, onBack.takeIf { ui.dismissible }, onDone, state::retry, state::type, state::add, state::scanned, modifier, layout, onServer,
    )
}

internal fun LinkDeviceUi.outcome(): Haptic? = when {
    linked || added -> Haptic.JOINED
    role == LinkRole.ExistingDevice && problem != null -> Haptic.JOIN_FAILED
    else -> null
}

@Composable
fun LinkDeviceContent(
    ui: LinkDeviceUi,
    platform: Platform,
    onBack: (() -> Unit)?,
    onDone: () -> Unit,
    onRetry: () -> Unit,
    onType: (String) -> Unit,
    onAdd: () -> Unit,
    onScan: (String) -> Unit,
    modifier: Modifier = Modifier,
    layout: LayoutClass = LayoutClass.PHONE,
    onServer: (() -> Unit)? = null,
) {
    val currentDone by rememberUpdatedState(onDone)
    BackHandler { onBack?.invoke() }
    LaunchedEffect(ui.linked) { if (ui.linked) currentDone() }
    val centred = layout == LayoutClass.DESKTOP && ui.role == LinkRole.NewDevice
    Box(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawingAboveKeyboard), contentAlignment = Alignment.TopCenter) {
        if (centred) {
            Box(Modifier.align(Alignment.TopStart).padding(horizontal = 24.dp, vertical = 8.dp)) { BackArrow(onBack) }
            Box(Modifier.align(Alignment.TopEnd).padding(horizontal = 24.dp, vertical = 8.dp)) { ServerAction(onServer) }
            Column(
                Modifier.align(Alignment.Center).widthIn(max = DesktopContentWidth).verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = DesktopInset),
            ) { ShowCode(ui, onRetry, DesktopQrSize) }
        } else {
            Column(Modifier.widthIn(max = ContentWidth).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    BackArrow(onBack)
                    if (ui.role == LinkRole.NewDevice) ServerAction(onServer)
                }
                Spacer(Modifier.height(24.dp))
                when (ui.role) {
                    LinkRole.NewDevice -> ShowCode(ui, onRetry, QrSize)
                    LinkRole.ExistingDevice -> Crossfade(ui.added, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()) { added ->
                        EnterCode(ui, added, platform, onDone, onType, onAdd, onScan)
                    }
                }
            }
        }
    }
}

@Composable
private fun BackArrow(onBack: (() -> Unit)?) {
    Tooltip(stringResource(KitRes.string.action_back)) {
        IconButton(onClick = { onBack?.invoke() }, Modifier.size(ButtonHeight), enabled = onBack != null) {
            Symbol("arrow_back", contentDescription = stringResource(KitRes.string.action_back))
        }
    }
}

@Composable
private fun Heading(title: StringResource, body: StringResource) {
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(title), Modifier.fillMaxWidth(), style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(body),
            Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(HeadingGap))
    }
}

internal fun problemText(problem: LinkProblem) = when (problem) {
    LinkProblem.Offline -> Res.string.device_link_problem_offline
    LinkProblem.InvalidCode -> Res.string.device_link_problem_invalid
    LinkProblem.OtherServer -> Res.string.device_link_problem_other_server
    LinkProblem.CodeUsed -> Res.string.device_link_problem_code_used
    LinkProblem.Expired -> Res.string.device_link_problem_expired
    LinkProblem.Refused -> Res.string.device_link_problem_refused
    LinkProblem.CodeForNewDevice -> Res.string.device_link_problem_for_new_device
    LinkProblem.CodeFromNewDevice -> Res.string.device_link_problem_from_new_device
    is LinkProblem.Limited -> limitText(problem.limit)
    LinkProblem.Failed -> Res.string.device_link_problem_failed
}

@Composable
private fun codeProblem(problem: LinkProblem, onRetry: () -> Unit) = when (problem) {
    LinkProblem.Offline -> TicketProblem(stringResource(Res.string.invite_offline), stringResource(Res.string.invite_offline_hint), onRetry)
    else -> {
        val hint = (problem as? LinkProblem.Limited)?.let { stringResource(limitText(it.limit)) }
        TicketProblem(stringResource(Res.string.device_link_code_not_made), hint, onRetry, icon = "error")
    }
}

@Composable
private fun ShowCode(ui: LinkDeviceUi, onRetry: () -> Unit, qr: Dp) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(Res.string.device_link_new_title),
            Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(32.dp))
        val code = ui.code
        val problem = ui.problem?.takeIf { code == null }?.let { codeProblem(it, onRetry) }
        Surface(color = QrPlate, shape = MaterialTheme.shapes.large) {
            Crossfade(code ?: problem, Modifier.padding(QrPadding).size(qr), animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()) { shown ->
                Box(Modifier.size(qr), contentAlignment = Alignment.Center) {
                    when (shown) {
                        is String -> Image(rememberOfferQr(shown), contentDescription = null, Modifier.size(qr))
                        is TicketProblem -> ProblemFace(shown, Modifier.fillMaxSize())
                        else -> LoadingIndicator()
                    }
                }
            }
        }
        Disclosed(code) { OfferCode(it) }
    }
}

@Composable
private fun OfferCode(code: String) {
    val runner = LocalRunner.current
    val copied = rememberAnswer<Unit> { CopiedHold }
    val colors = MaterialTheme.colorScheme
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(24.dp))
        LinkPictureRow(code)
        Spacer(Modifier.height(32.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.weight(1f, fill = false).heightIn(min = ButtonHeight).background(colors.surfaceContainerHigh, CircleShape)
                    .padding(start = 12.dp, end = 20.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LoadingIndicator(Modifier.size(28.dp))
                Text(stringResource(Res.string.device_link_new_waiting), style = MaterialTheme.typography.labelLarge)
            }
            val copyLabel = stringResource(if (copied.value != null) KitRes.string.action_copied else KitRes.string.action_copy)
            Tooltip(copyLabel) {
                PressSurface(
                    onClick = { runner.copy(code) { copied.show(Unit) } },
                    shape = CircleShape,
                    color = colors.secondaryContainer,
                    modifier = Modifier.size(ButtonHeight),
                ) {
                    Box(contentAlignment = Alignment.Center) { CopySymbol(copied.value != null, contentDescription = copyLabel) }
                }
            }
        }
    }
}

@Composable
private fun EnterCode(
    ui: LinkDeviceUi,
    added: Boolean,
    platform: Platform,
    onDone: () -> Unit,
    onType: (String) -> Unit,
    onAdd: () -> Unit,
    onScan: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        if (added) {
            Symbol("check_circle", size = 48.dp, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(16.dp))
            Heading(Res.string.device_link_existing_added, Res.string.device_link_existing_added_body)
            Button(onClick = onDone, modifier = Modifier.fillMaxWidth().heightIn(min = ButtonHeight), shapes = ButtonDefaults.shapes()) {
                Text(stringResource(Res.string.action_done))
            }
            return
        }
        val paste = rememberPaste(onType)
        val scan = rememberQrScan(platform) { onScan(it) }
        Heading(Res.string.device_link_existing_title, Res.string.device_link_existing_body)
        OutlinedTextField(
            ui.input,
            onType,
            Modifier.fillMaxWidth().focusRequester(rememberFocusOnShow()),
            label = { Text(stringResource(Res.string.device_link_existing_input)) },
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            minLines = 3,
            maxLines = 5,
            supportingText = ui.problem?.let { { Text(stringResource(problemText(it))) } },
            isError = ui.problem != null,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (ui.canAdd) onAdd() }),
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = paste, modifier = Modifier.weight(1f).heightIn(min = ButtonHeight), shapes = ButtonDefaults.shapes()) {
                Text(stringResource(Res.string.action_paste))
            }
            if (platform.qrScanner != null) {
                FilledTonalButton(
                    onClick = scan.start,
                    modifier = Modifier.weight(1f).heightIn(min = ButtonHeight),
                    shapes = ButtonDefaults.shapes(),
                ) {
                    if (scan.failed) {
                        Symbol("error", Modifier.padding(end = ButtonDefaults.IconSpacing), ButtonDefaults.IconSize, MaterialTheme.colorScheme.error)
                    }
                    Text(stringResource(if (scan.failed) Res.string.scan_failed else Res.string.action_scan))
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Button(onClick = onAdd, enabled = ui.canAdd, modifier = Modifier.fillMaxWidth().heightIn(min = ButtonHeight), shapes = ButtonDefaults.shapes()) {
            BusyLabel(ui.busy, stringResource(Res.string.device_link_existing_add))
        }
    }
}
