package app.fresence.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LoadingIndicatorDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.fresence.model.AccountLeaving
import app.fresence.ui.BusyLabel
import app.fresence.ui.avatar.Avatar
import app.fresence.ui.model.Presence
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.account_leave_sent
import app.fresence.ui.resources.account_leave_sent_hint
import app.fresence.ui.resources.account_leave_waiting
import app.fresence.ui.resources.account_leave_waiting_hint
import app.fresence.ui.resources.action_done
import app.fresence.ui.resources.link_confirm_cancel
import app.fresence.ui.resources.link_confirm_computer
import app.fresence.ui.resources.link_confirm_link
import app.fresence.ui.resources.link_confirm_match
import app.fresence.ui.resources.link_confirm_other
import app.fresence.ui.resources.link_confirm_phone
import app.fresence.ui.resources.link_confirm_press_computer
import app.fresence.ui.resources.link_confirm_press_other
import app.fresence.ui.resources.link_confirm_press_phone
import app.fresence.ui.resources.link_confirm_title
import app.fresence.ui.resources.link_done_computer
import app.fresence.ui.resources.link_done_other
import app.fresence.ui.resources.link_done_phone
import app.fresence.ui.resources.link_done_this_computer
import app.fresence.ui.resources.link_done_this_phone
import app.fresence.ui.resources.link_leave_join
import app.fresence.ui.resources.link_leave_title
import app.fresence.ui.resources.roompage_leave_title
import app.fresence.uikit.BackHandler
import app.fresence.uikit.Button
import app.fresence.uikit.CancelButton
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.Symbol
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.swapInPlace
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private const val ShownRooms = 4
private val RoomFace = 56.dp
private val ActionHeight = 56.dp
private val SheetPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp)

enum class LinkPeer { Computer, Phone, Other }

@Composable
fun LinkConfirmSheet(
    check: String,
    other: LinkPeer,
    busy: Boolean,
    dialog: Boolean,
    onLink: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    problem: LinkProblem? = null,
    dismissible: Boolean = true,
) {
    FresenceSheet(
        onCancel,
        dismissible = !busy && dismissible,
        padding = SheetPadding,
        spacing = 20.dp,
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier,
        dialog = dialog,
    ) {
        LinkConfirm(check, other, busy, onLink, onCancel, problem, dismissible)
    }
}

@Suppress("ktlint:compose:modifier-missing-check")
@Composable
fun ColumnScope.LinkConfirm(
    check: String,
    other: LinkPeer,
    busy: Boolean,
    onLink: () -> Unit,
    onCancel: () -> Unit,
    problem: LinkProblem? = null,
    dismissible: Boolean = true,
    focus: FocusRequester = remember { FocusRequester() },
) {
    StepTitle(stringResource(Res.string.link_confirm_title))
    LinkPictureRow(check)
    Quiet(
        stringResource(
            when (other) {
                LinkPeer.Computer -> Res.string.link_confirm_computer
                LinkPeer.Phone -> Res.string.link_confirm_phone
                LinkPeer.Other -> Res.string.link_confirm_other
            },
        ),
    )
    problem?.let { Quiet(stringResource(problemText(it)), color = MaterialTheme.colorScheme.error) }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = onLink,
            enabled = !busy,
            shapes = ButtonDefaults.shapes(),
            modifier = Modifier.focusRequester(focus).fillMaxWidth().heightIn(min = ActionHeight),
        ) {
            BusyLabel(busy, stringResource(Res.string.link_confirm_link), MaterialTheme.typography.titleMedium)
        }
        QuietButton(stringResource(Res.string.link_confirm_cancel), onCancel, Modifier.fillMaxWidth(), enabled = !busy && dismissible)
    }
}

@Composable
fun LinkWaiting(check: String, other: LinkPeer, onBack: () -> Unit, modifier: Modifier = Modifier) {
    BackHandler(onBack = onBack)
    LinkPage(onBack, modifier) {
        StepTitle(
            stringResource(
                when (other) {
                    LinkPeer.Computer -> Res.string.link_confirm_press_computer
                    LinkPeer.Phone -> Res.string.link_confirm_press_phone
                    LinkPeer.Other -> Res.string.link_confirm_press_other
                },
            ),
        )
        LinkPictureRow(check)
        Quiet(stringResource(Res.string.link_confirm_match))
    }
}

@Composable
fun LinkDone(peer: LinkPeer, thisDevice: Boolean, onDone: () -> Unit, modifier: Modifier = Modifier) {
    BackHandler(onBack = onDone)
    LinkPage(onBack = onDone, modifier) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally) {
            LinkDoneStep(peer, thisDevice, onDone)
        }
    }
}

@Suppress("ktlint:compose:modifier-missing-check")
@Composable
fun ColumnScope.LinkDoneStep(peer: LinkPeer, thisDevice: Boolean, onDone: () -> Unit, focus: FocusRequester = remember { FocusRequester() }) {
    val text = when (peer) {
        LinkPeer.Computer -> if (thisDevice) Res.string.link_done_this_computer else Res.string.link_done_computer
        LinkPeer.Phone -> if (thisDevice) Res.string.link_done_this_phone else Res.string.link_done_phone
        LinkPeer.Other -> Res.string.link_done_other
    }
    Symbol("check_circle", size = 96.dp, tint = MaterialTheme.colorScheme.primary)
    StepTitle(stringResource(text))
    QuietButton(stringResource(Res.string.action_done), onDone, Modifier.focusRequester(focus))
}

@Composable
fun LeaveRoomsSheet(
    rooms: List<String>,
    leaving: AccountLeaving?,
    dialog: Boolean,
    onLeave: () -> Unit,
    onCancelLeaving: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    pressed: Boolean = false,
) {
    FresenceSheet(
        onDismiss,
        dismissible = leaving != AccountLeaving.SENT,
        padding = SheetPadding,
        spacing = 20.dp,
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier,
        dialog = dialog,
    ) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            RoomFaces(rooms)
            val ask = @Composable { AskLeave(rooms, onLeave, onDismiss, enabled = !pressed) }
            LeaveSteps(leaving, onCancelLeaving, roomFor = ask, before = ask)
        }
    }
}

@Composable
private fun AskLeave(rooms: List<String>, onLeave: () -> Unit, onDismiss: () -> Unit, enabled: Boolean, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxHeight(), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
        StepTitle(leaveTitle(rooms))
        Column(
            Modifier.padding(top = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onLeave, ButtonDefaults.shapes(), Modifier.fillMaxWidth().heightIn(min = ActionHeight), enabled) {
                Text(stringResource(Res.string.link_leave_join), style = MaterialTheme.typography.titleMedium)
            }
            QuietButton(stringResource(Res.string.link_confirm_cancel), onDismiss, Modifier.fillMaxWidth(), enabled = enabled)
        }
    }
}

@Composable
internal fun <S> LeaveOver(
    ui: S,
    stepUnlessBusy: (S) -> String?,
    leaving: AccountLeaving?,
    onCancelLeaving: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (S) -> Unit,
) {
    KeyedContent(
        leaving to ui,
        modifier = modifier.fillMaxSize(),
        transitionSpec = { swapInPlace() },
        contentKey = { (leave, shown) -> if (leave == null) stepUnlessBusy(shown) else null },
        label = "link_step",
    ) { (leave, shown) ->
        if (leave != null || stepUnlessBusy(shown) == null) LinkBusy(leave, onCancelLeaving, onBack) else content(shown)
    }
}

@Composable
private fun LinkBusy(leaving: AccountLeaving?, onCancelLeaving: () -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val back = onBack.takeUnless { leaving == AccountLeaving.SENT }
    BackHandler { back?.invoke() }
    LinkPage(back, modifier) {
        LeaveSteps(leaving, onCancelLeaving) { Box(Modifier.fillMaxSize(), Alignment.Center) { LoadingIndicator() } }
    }
}

@Composable
private fun LeaveSteps(
    leaving: AccountLeaving?,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    roomFor: @Composable () -> Unit = {},
    before: @Composable () -> Unit,
) {
    Box(modifier.fillMaxWidth()) {
        Box(Modifier.onlyTakesRoom()) { roomFor() }
        Box(Modifier.onlyTakesRoom()) { LeaveStep(AccountLeaving.WAITING, onCancel) { Spacer(Modifier.size(LoadingIndicatorDefaults.ContainerHeight)) } }
        KeyedContent(
            leaving,
            modifier = Modifier.matchParentSize(),
            transitionSpec = { swapInPlace() },
            label = "leave_step",
            contentKey = { step -> step?.let { it == AccountLeaving.WAITING } },
        ) { step ->
            if (step == null) before() else LeaveStep(step, onCancel)
        }
    }
}

private fun Modifier.onlyTakesRoom() = clearAndSetSemantics {}.layout { measurable, constraints ->
    val size = measurable.measure(constraints)
    layout(size.width, size.height) {}
}

@Composable
private fun LeaveStep(
    leaving: AccountLeaving,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    indicator: @Composable () -> Unit = { LoadingIndicator() },
) {
    val waiting = leaving == AccountLeaving.WAITING
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StepTitle(stringResource(if (waiting) Res.string.account_leave_waiting else Res.string.account_leave_sent))
            Quiet(stringResource(if (waiting) Res.string.account_leave_waiting_hint else Res.string.account_leave_sent_hint))
        }
        indicator()
        if (waiting) CancelButton(onCancel)
    }
}

@Composable
private fun RoomFaces(rooms: List<String>, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        rooms.take(ShownRooms).forEach { Avatar(it, Presence.Unknown, size = RoomFace) }
        if (rooms.size > ShownRooms) {
            Box(Modifier.size(RoomFace).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape), Alignment.Center) {
                Text("+${rooms.size - ShownRooms}", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun leaveTitle(rooms: List<String>): String {
    val only = rooms.singleOrNull()?.takeIf { it.isNotBlank() }
    return if (only != null) {
        stringResource(Res.string.roompage_leave_title, only)
    } else {
        pluralStringResource(Res.plurals.link_leave_title, rooms.size, rooms.size)
    }
}

@Composable
private fun StepTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.fillMaxWidth(), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
}

@Composable
private fun Quiet(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, modifier.fillMaxWidth(), color = color, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
}
