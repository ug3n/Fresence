package app.fresence.ui.settings

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.shell.DesktopShell
import app.fresence.model.shell.ShellFailure
import app.fresence.model.shell.ShellHost
import app.fresence.model.shell.ShellLink
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsColumn
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.SwitchItem
import app.fresence.ui.factory.AgentRow
import app.fresence.ui.factory.AgentSplitButton
import app.fresence.ui.factory.SaidSheet
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.connect_shell_busy
import app.fresence.ui.resources.connect_shell_by
import app.fresence.ui.resources.connect_shell_connect
import app.fresence.ui.resources.connect_shell_connecting
import app.fresence.ui.resources.connect_shell_copied
import app.fresence.ui.resources.connect_shell_copies
import app.fresence.ui.resources.connect_shell_copy
import app.fresence.ui.resources.connect_shell_known
import app.fresence.ui.resources.connect_shell_late
import app.fresence.ui.resources.connect_shell_leave_page
import app.fresence.ui.resources.connect_shell_left
import app.fresence.ui.resources.connect_shell_match
import app.fresence.ui.resources.connect_shell_match_off
import app.fresence.ui.resources.connect_shell_match_on
import app.fresence.ui.resources.connect_shell_no_folder
import app.fresence.ui.resources.connect_shell_not_restored
import app.fresence.ui.resources.connect_shell_not_restored_hint
import app.fresence.ui.resources.connect_shell_restored
import app.fresence.ui.resources.connect_shell_runs
import app.fresence.ui.resources.connect_shell_section
import app.fresence.ui.resources.connect_shell_stop
import app.fresence.ui.resources.connect_shell_touches
import app.fresence.ui.resources.connect_shell_unknown
import app.fresence.ui.resources.connect_shell_who
import app.fresence.ui.resources.connect_shell_will
import app.fresence.ui.resources.connect_shell_will_any
import app.fresence.ui.resources.connect_shell_yours
import app.fresence.ui.resources.factory_another_agent
import app.fresence.ui.resources.factory_cancel
import app.fresence.ui.resources.factory_said
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeKind
import app.fresence.uikit.Symbol
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.swapInPlace
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource

private val PictureHeight = 300.dp
private val StackedUnder = 480.dp
internal val ShellCorner = RoundedCornerShape(24.dp)

internal enum class ShellLook { FRESENCE, SHELL }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun ConnectShellPage(host: ShellHost, onBack: (() -> Unit)?) {
    val link by host.link.collectAsStateWithLifecycle()
    var found by remember(host) { mutableStateOf<List<TileAgentProgram>?>(null) }
    val focused = LocalWindowInfo.current.isWindowFocused
    val working = link is ShellLink.Connecting
    LaunchedEffect(host, focused, working) {
        if (!working) host.look()
        found = host.agents()
    }
    Scaffold(topBar = { FresenceTopBar(onBack) { Text(stringResource(Res.string.connect_shell_section)) } }) { padding ->
        val agents = found ?: return@Scaffold
        KeyedContent(
            link,
            contentKey = { it.page },
            transitionSpec = { swapInPlace(clip = false) },
            label = "connect_shell_page",
            modifier = Modifier.padding(padding),
        ) { shown ->
            when (shown) {
                ShellLink.Looking -> Box(Modifier.fillMaxSize())
                is ShellLink.Connected -> SettingsColumn(Modifier) { ConnectedShell(host, shown) }
                is ShellLink.Ready, is ShellLink.Connecting -> ConnectSteps(host, agents, shown.face(agents))
            }
        }
    }
}

private enum class ShellPage { LOOKING, CONNECT, CONNECTED }

private val ShellLink.page: ShellPage
    get() = when (this) {
        ShellLink.Looking -> ShellPage.LOOKING
        is ShellLink.Ready, is ShellLink.Connecting -> ShellPage.CONNECT
        is ShellLink.Connected -> ShellPage.CONNECTED
    }

private sealed interface PanelFace {
    val known: DesktopShell?

    /** `agent` is null before the first choice. */
    data class Offer(override val known: DesktopShell?, val folder: Boolean, val agent: TileAgentProgram?, val failed: ShellFailure?) : PanelFace

    data class Working(override val known: DesktopShell?, val agent: String) : PanelFace
}

private fun ShellLink.face(agents: List<TileAgentProgram>): PanelFace = when (this) {
    is ShellLink.Ready -> PanelFace.Offer(known, folder, agents.firstOrNull { it.picked && it.starts }, failed)
    is ShellLink.Connecting -> PanelFace.Working(known, agent)
    ShellLink.Looking, is ShellLink.Connected -> error("$page has no panel")
}

@Composable
private fun ConnectSteps(host: ShellHost, agents: List<TileAgentProgram>, face: PanelFace) = SettingsColumn(Modifier) {
    val known = face.known
    val runner = LocalRunner.current
    var look by rememberSaveable { mutableStateOf(ShellLook.FRESENCE) }
    var choosing by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    val match = known == null && look == ShellLook.SHELL
    val busy = stringResource(Res.string.connect_shell_busy)
    val copied = stringResource(Res.string.connect_shell_copied)
    val handOut = { runner.runOnce("shell-hand-out", { host.handOut(match) }) { prompt -> runner.copy(prompt) { runner.tell(copied) } } }
    val connect = { agent: TileAgentProgram ->
        runner.runOnce("shell-connect", { host.connect(agent.id, match) }) { started -> if (!started) runner.tell(busy, NoticeKind.ERROR) }
    }

    ShellRow(known, stringResource(if (known == null) Res.string.connect_shell_unknown else Res.string.connect_shell_known))
    ShellDesktop(if (match) ShellLook.SHELL else ShellLook.FRESENCE, Modifier.fillMaxWidth().height(PictureHeight).clip(ShellCorner))
    if (known == null) MatchSwitch(look, enabled = face is PanelFace.Offer) { look = it }
    Panel(
        face,
        onConnect = connect,
        onChoose = { choosing = true },
        onHandOut = handOut,
        onStop = { runner.runOnce("shell-stop", host::stop) },
        onReadWords = { said = host.said() },
    )
    if (choosing) {
        WhoConnectsSheet(agents, onClose = { choosing = false }, onConnect = connect, onHandOut = handOut)
    }
    said?.let { SaidSheet(it) { said = null } }
}

@Composable
internal fun ShellRow(known: DesktopShell?, summary: String) = SettingsGroup {
    val author = known?.author
    val title = when {
        known == null -> stringResource(Res.string.connect_shell_yours)
        author == null -> known.name
        else -> stringResource(Res.string.connect_shell_by, known.name, author)
    }
    SettingsItem(
        GroupPosition.SINGLE,
        if (known == null) "desktop_windows" else "check",
        if (known == null) IconTone.NEUTRAL else IconTone.PRIMARY,
        title,
        summary,
    )
}

@Composable
private fun MatchSwitch(look: ShellLook, enabled: Boolean, onLook: (ShellLook) -> Unit) = SettingsGroup {
    val on = look == ShellLook.SHELL
    SwitchItem(
        GroupPosition.SINGLE,
        "palette",
        IconTone.NEUTRAL,
        stringResource(Res.string.connect_shell_match),
        stringResource(if (on) Res.string.connect_shell_match_on else Res.string.connect_shell_match_off),
        checked = on,
        onCheckedChange = { if (enabled) onLook(if (it) ShellLook.SHELL else ShellLook.FRESENCE) },
    )
}

@Composable
private fun Panel(
    face: PanelFace,
    onConnect: (TileAgentProgram) -> Unit,
    onChoose: () -> Unit,
    onHandOut: () -> Unit,
    onStop: () -> Unit,
    onReadWords: () -> Unit,
) {
    Box(Modifier.fillMaxWidth().clip(ShellCorner).background(MaterialTheme.colorScheme.surfaceContainer)) {
        KeyedContent(face, transitionSpec = { swapInPlace(clip = false) }, contentKey = { it::class }, label = "connect_shell_panel") { shown ->
            when (shown) {
                is PanelFace.Working -> PanelRow(
                    { WorkingMark() },
                    stringResource(Res.string.connect_shell_connecting, shown.agent),
                    stringResource(Res.string.connect_shell_leave_page),
                ) { FilledTonalButton(onStop, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.connect_shell_stop)) } }
                is PanelFace.Offer -> PanelRow(
                    { OfferMark(shown.failed != null) },
                    offerTitle(shown),
                    offerHint(shown),
                    onReadWords.takeIf { shown.failed != null },
                ) { OfferButton(shown, onConnect, onChoose, onHandOut) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WorkingMark() = CircularWavyProgressIndicator(Modifier.size(40.dp))

@Composable
private fun OfferMark(failed: Boolean) {
    val colors = MaterialTheme.colorScheme
    Symbol(if (failed) "error" else "draw", size = 28.dp, tint = if (failed) colors.error else colors.primary)
}

@Composable
private fun offerTitle(offer: PanelFace.Offer): String = when (offer.failed) {
    ShellFailure.AGENT_LEFT -> stringResource(Res.string.connect_shell_left)
    ShellFailure.OUT_OF_TIME -> stringResource(Res.string.connect_shell_late)
    ShellFailure.NOT_RESTORED -> stringResource(Res.string.connect_shell_not_restored)
    null -> if (offer.folder && offer.agent != null) {
        stringResource(Res.string.connect_shell_will, offer.agent.name)
    } else {
        stringResource(Res.string.connect_shell_will_any)
    }
}

@Composable
private fun offerHint(offer: PanelFace.Offer): String = stringResource(
    when (offer.failed) {
        ShellFailure.AGENT_LEFT, ShellFailure.OUT_OF_TIME -> Res.string.connect_shell_restored
        ShellFailure.NOT_RESTORED -> Res.string.connect_shell_not_restored_hint
        null -> if (offer.folder) Res.string.connect_shell_touches else Res.string.connect_shell_no_folder
    },
)

@Composable
private fun OfferButton(offer: PanelFace.Offer, onConnect: (TileAgentProgram) -> Unit, onChoose: () -> Unit, onHandOut: () -> Unit) {
    val label = stringResource(Res.string.connect_shell_connect)
    when {
        !offer.folder -> TallButton(stringResource(Res.string.connect_shell_copy), onHandOut, icon = "content_copy")
        offer.agent == null -> TallButton(label, onChoose)
        else -> AgentSplitButton({ onConnect(offer.agent) }, onChoose) { Text(label, style = MaterialTheme.typography.titleMedium) }
    }
}

@Composable
internal fun TallButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: String? = null) {
    Button(onClick, modifier = modifier.heightIn(min = 56.dp), shapes = ButtonDefaults.shapes()) {
        icon?.let { Symbol(it, Modifier.padding(end = 8.dp), size = 20.dp) }
        Text(label, style = MaterialTheme.typography.titleMedium)
    }
}

@Suppress("ktlint:compose:content-slot-reused")
@Composable
private fun PanelRow(mark: @Composable () -> Unit, title: String, hint: String, onReadWords: (() -> Unit)? = null, button: @Composable () -> Unit) {
    val resized = Modifier.fillMaxWidth().animateContentSize(Motion.panel(IntSize.VisibilityThreshold))
    BoxWithConstraints(resized.padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 16.dp)) {
        if (maxWidth < StackedUnder) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PanelWords(mark, title, hint, onReadWords)
                Box(Modifier.align(Alignment.End)) { button() }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { PanelWords(mark, title, hint, onReadWords) }
                button()
            }
        }
    }
}

@Composable
private fun PanelWords(mark: @Composable () -> Unit, title: String, hint: String, onReadWords: (() -> Unit)?) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        mark()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            onReadWords?.let { TextButton(it, contentPadding = PaddingValues(Dp.Hairline)) { Text(stringResource(Res.string.factory_said)) } }
        }
    }
}

@Composable
private fun WhoConnectsSheet(agents: List<TileAgentProgram>, onClose: () -> Unit, onConnect: (TileAgentProgram) -> Unit, onHandOut: () -> Unit) {
    val (starting, byHand) = agents.partition { it.starts }
    val copies = stringResource(Res.string.connect_shell_copies)
    val closing = { act: () -> Unit ->
        onClose()
        act()
    }
    FresenceSheet(onClose, padding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 16.dp), spacing = 8.dp) {
        Text(stringResource(Res.string.connect_shell_who), Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.headlineSmall)
        for (agent in starting) AgentRow("computer", agent.name, stringResource(Res.string.connect_shell_runs)) { closing { onConnect(agent) } }
        for (agent in byHand) AgentRow("content_copy", agent.name, copies) { closing(onHandOut) }
        AgentRow("content_copy", stringResource(Res.string.factory_another_agent), copies) { closing(onHandOut) }
        TextButton(onClose, Modifier.fillMaxWidth()) { Text(stringResource(Res.string.factory_cancel)) }
    }
}
