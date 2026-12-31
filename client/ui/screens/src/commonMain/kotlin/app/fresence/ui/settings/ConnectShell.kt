package app.fresence.ui.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalWindowInfo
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
import app.fresence.ui.factory.AskAgents
import app.fresence.ui.factory.AskBody
import app.fresence.ui.factory.AskChip
import app.fresence.ui.factory.AskFilledButton
import app.fresence.ui.factory.AskMenu
import app.fresence.ui.factory.AskRunRow
import app.fresence.ui.factory.AskSend
import app.fresence.ui.factory.AskTonalButton
import app.fresence.ui.factory.Drawers
import app.fresence.ui.factory.FieldWidth
import app.fresence.ui.factory.PickAgent
import app.fresence.ui.factory.askChipPlace
import app.fresence.ui.factory.askPlate
import app.fresence.ui.factory.askSendPlace
import app.fresence.ui.factory.starter
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.connect_shell_busy
import app.fresence.ui.resources.connect_shell_by
import app.fresence.ui.resources.connect_shell_connecting
import app.fresence.ui.resources.connect_shell_copied
import app.fresence.ui.resources.connect_shell_copy
import app.fresence.ui.resources.connect_shell_dismiss
import app.fresence.ui.resources.connect_shell_known
import app.fresence.ui.resources.connect_shell_late
import app.fresence.ui.resources.connect_shell_left
import app.fresence.ui.resources.connect_shell_match
import app.fresence.ui.resources.connect_shell_match_off
import app.fresence.ui.resources.connect_shell_match_on
import app.fresence.ui.resources.connect_shell_no_agent
import app.fresence.ui.resources.connect_shell_no_folder
import app.fresence.ui.resources.connect_shell_not_restored
import app.fresence.ui.resources.connect_shell_section
import app.fresence.ui.resources.connect_shell_task
import app.fresence.ui.resources.connect_shell_task_mine
import app.fresence.ui.resources.connect_shell_unknown
import app.fresence.ui.resources.connect_shell_yours
import app.fresence.ui.resources.factory_stop
import app.fresence.ui.resources.factory_try_again
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeKind
import app.fresence.uikit.Symbol
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.swapInPlace
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

private val PictureHeight = 300.dp
internal val ShellCorner = RoundedCornerShape(24.dp)

internal enum class ShellLook { FRESENCE, SHELL }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun ConnectShellPage(host: ShellHost, onBack: (() -> Unit)?) {
    val link by host.link.collectAsStateWithLifecycle()
    val runner = LocalRunner.current
    val agents = remember(host, runner) { AskAgents(host, runner.actions) }
    val drawers by agents.drawers.collectAsStateWithLifecycle()
    val focused = LocalWindowInfo.current.isWindowFocused
    val working = link is ShellLink.Connecting
    LaunchedEffect(host, focused, working) {
        if (!working) host.look()
        agents.load()
    }
    Scaffold(topBar = { FresenceTopBar(onBack) { Text(stringResource(Res.string.connect_shell_section)) } }) { padding ->
        if (!drawers.looked) return@Scaffold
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
                is ShellLink.Ready, is ShellLink.Connecting -> ConnectSteps(host, drawers, agents::pick, shown.face())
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

    data class Offer(override val known: DesktopShell?, val folder: Boolean, val failed: ShellFailure?) : PanelFace

    data class Working(override val known: DesktopShell?, val agent: String, val startedAt: Instant) : PanelFace
}

private fun ShellLink.face(): PanelFace = when (this) {
    is ShellLink.Ready -> PanelFace.Offer(known, folder, failed)
    is ShellLink.Connecting -> PanelFace.Working(known, agent, startedAt)
    ShellLink.Looking, is ShellLink.Connected -> error("$page has no panel")
}

private fun PanelFace.sender(starter: TileAgentProgram?) = starter.takeIf { this is PanelFace.Offer && folder && failed == null }

@Composable
private fun ConnectSteps(host: ShellHost, drawers: Drawers, onPick: PickAgent, face: PanelFace) = SettingsColumn(Modifier) {
    val known = face.known
    val runner = LocalRunner.current
    var look by rememberSaveable { mutableStateOf(ShellLook.FRESENCE) }
    val match = known == null && look == ShellLook.SHELL
    val busy = stringResource(Res.string.connect_shell_busy)
    val copied = stringResource(Res.string.connect_shell_copied)
    val events = ConnectEvents(
        onConnect = { agent ->
            runner.runOnce("shell-connect", { host.connect(agent.id, match) }) { started -> if (!started) runner.tell(busy, NoticeKind.ERROR) }
        },
        onPick = onPick,
        onHandOut = { runner.runOnce("shell-hand-out", { host.handOut(match) }) { prompt -> runner.copy(prompt) { runner.tell(copied) } } },
        onStop = { runner.runOnce("shell-stop", host::stop) },
        onDismiss = { runner.runOnce("shell-dismiss", host::dismiss) },
    )

    ShellRow(known, stringResource(if (known == null) Res.string.connect_shell_unknown else Res.string.connect_shell_known))
    ShellDesktop(if (match) ShellLook.SHELL else ShellLook.FRESENCE, Modifier.fillMaxWidth().height(PictureHeight).clip(ShellCorner))
    if (known == null) MatchSwitch(look, enabled = face is PanelFace.Offer) { look = it }
    ConnectAsk(face, drawers, events)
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

private class ConnectEvents(
    val onConnect: (TileAgentProgram) -> Unit,
    val onPick: PickAgent,
    val onHandOut: () -> Unit,
    val onStop: () -> Unit,
    val onDismiss: () -> Unit,
)

@Composable
private fun ConnectAsk(face: PanelFace, drawers: Drawers, events: ConnectEvents) {
    val starter = drawers.starter()
    val shell = face.known?.name
    val task = if (shell == null) stringResource(Res.string.connect_shell_task_mine) else stringResource(Res.string.connect_shell_task, shell)
    val open by animateFloatAsState(if (face.sender(starter) != null) 1f else 0f, Motion.settle, label = "connect_shell_ask_open")
    KeyedContent(
        face,
        contentKey = { it.sender(starter) != null },
        transitionSpec = { swapInPlace(clip = false) },
        label = "connect_shell_ask",
        modifier = Modifier.fillMaxWidth().askPlate(MaterialTheme.colorScheme.surfaceContainerHighest) { open },
    ) { shown ->
        val agent = shown.sender(starter)
        if (agent != null) {
            ConnectField(task, drawers, events.onPick) { events.onConnect(agent) }
        } else {
            ConnectRow(shown, task, starter, events)
        }
    }
}

@Composable
private fun ConnectField(task: String, drawers: Drawers, onPick: PickAgent, onSend: () -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    val words = MaterialTheme.typography.bodyLarge
    AskBody(1f, 22.dp, 22.dp, { Text(task, Modifier.weight(1f).padding(vertical = 18.dp), style = words) }) { width ->
        AskChip(drawers, choosing, { choosing = true }, askChipPlace(end = 66.dp))
        AskMenu(choosing, drawers, minOf(width, FieldWidth), onPick) { choosing = false }
        AskSend(1f, true, onSend, askSendPlace())
    }
}

@Composable
private fun ConnectRow(face: PanelFace, task: String, starter: TileAgentProgram?, events: ConnectEvents) {
    val working = face as? PanelFace.Working
    AskRunRow(working?.startedAt, task, face.line(), Modifier.fillMaxWidth()) {
        when (face) {
            is PanelFace.Working -> AskTonalButton("stop", stringResource(Res.string.factory_stop), events.onStop)

            is PanelFace.Offer -> {
                if (starter != null && face.folder) {
                    AskFilledButton("refresh", stringResource(Res.string.factory_try_again)) { events.onConnect(starter) }
                } else {
                    AskFilledButton("content_copy", stringResource(Res.string.connect_shell_copy), events.onHandOut)
                }
                if (face.failed != null) AskTonalButton("close", stringResource(Res.string.connect_shell_dismiss), events.onDismiss)
            }
        }
    }
}

@Composable
private fun PanelFace.line(): String = when (this) {
    is PanelFace.Working -> stringResource(Res.string.connect_shell_connecting, agent)

    is PanelFace.Offer -> when (failed) {
        is ShellFailure.AgentLeft -> stringResource(Res.string.connect_shell_left, failed.agent)
        is ShellFailure.OutOfTime -> stringResource(Res.string.connect_shell_late, failed.agent)
        ShellFailure.NotRestored -> stringResource(Res.string.connect_shell_not_restored)
        null -> stringResource(if (folder) Res.string.connect_shell_no_agent else Res.string.connect_shell_no_folder)
    }
}

@Composable
internal fun TallButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: String? = null) {
    Button(onClick, modifier = modifier.heightIn(min = 56.dp), shapes = ButtonDefaults.shapes()) {
        icon?.let { Symbol(it, Modifier.padding(end = 8.dp), size = 20.dp) }
        Text(label, style = MaterialTheme.typography.titleMedium)
    }
}
