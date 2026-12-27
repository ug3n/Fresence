package app.fresence.ui.rooms

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.ClientError
import app.fresence.model.MAX_INVITE_DAYS
import app.fresence.model.MAX_INVITE_USES
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsItem
import app.fresence.ui.offer.OfferTicket
import app.fresence.ui.offer.TicketDetail
import app.fresence.ui.offer.TicketFaces
import app.fresence.ui.offer.TicketProblem
import app.fresence.ui.offer.WideTicketMin
import app.fresence.ui.platform.AppOnly
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.rememberLayoutClass
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.invite_days
import app.fresence.ui.resources.invite_days_label
import app.fresence.ui.resources.invite_fewer
import app.fresence.ui.resources.invite_from
import app.fresence.ui.resources.invite_here_more
import app.fresence.ui.resources.invite_here_one
import app.fresence.ui.resources.invite_here_two
import app.fresence.ui.resources.invite_join_room
import app.fresence.ui.resources.invite_more
import app.fresence.ui.resources.invite_no_limit
import app.fresence.ui.resources.invite_not_made
import app.fresence.ui.resources.invite_offline
import app.fresence.ui.resources.invite_offline_hint
import app.fresence.ui.resources.invite_options
import app.fresence.ui.resources.invite_options_line
import app.fresence.ui.resources.invite_other
import app.fresence.ui.resources.invite_people
import app.fresence.ui.resources.invite_people_label
import app.fresence.ui.resources.ticket_invite
import app.fresence.ui.viewmodel.roomErrorText
import app.fresence.uikit.Disclosed
import app.fresence.uikit.ExpandChevron
import app.fresence.uikit.FilledTonalIconButton
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.SegmentedChoice
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.buttonHalo
import app.fresence.uikit.keepSheetOpenOnOverscroll
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val InviteDialogWidth = 640.dp
private val SegmentPadding = PaddingValues(horizontal = 8.dp)
private val StepperTextWidth = 112.dp
private val HoldDelay = 400.milliseconds
private val RepeatStart = 160.milliseconds
private val RepeatFloor = 35.milliseconds
private const val REPEAT_SPEEDUP = 0.88
private val FollowEndWindow = 1.seconds
internal const val INVITE_OPTIONS_TAG = "invite_options"

@Composable
private fun inviteProblem(error: ClientError, retry: () -> Unit) = when (error) {
    ClientError.Offline, ClientError.NotSent -> TicketProblem(stringResource(Res.string.invite_offline), stringResource(Res.string.invite_offline_hint), retry)
    else -> TicketProblem(stringResource(Res.string.invite_not_made), roomErrorText(error), retry)
}

class InviteEvents(
    val onPass: () -> Unit,
    val onRetry: () -> Unit,
    val onToggleOptions: () -> Unit,
    val onUses: (Int, Boolean) -> Unit,
    val onDays: (Int, Boolean) -> Unit,
)

@Composable
fun InviteLinkSheet(state: InviteState, platform: Platform, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    val events = remember(state) {
        InviteEvents(
            state::passedOn,
            state::retry,
            state::toggleOptions,
            { uses, custom -> state.setUses(uses, custom) },
            { days, custom -> state.setDays(days, custom) },
        )
    }
    InviteLinkContent(ui, events, platform, onDismiss, modifier)
}

@Composable
fun InviteLinkContent(ui: InviteUiState, events: InviteEvents, platform: Platform, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val scroll = rememberScrollState()
    var previousLink by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(ui.link, ui.error) {
        if (ui.link != null) {
            previousLink = ui.link
        } else if (ui.error != null) {
            previousLink = null
        }
    }
    val padding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp)
    val dialog = rememberLayoutClass(platform.hasHover) == LayoutClass.DESKTOP
    FresenceSheet(
        onDismiss,
        padding = padding,
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier,
        dialog = dialog,
        dialogWidth = InviteDialogWidth,
    ) {
        BoxWithConstraints {
            val wide = maxWidth >= WideTicketMin
            Column(
                Modifier.keepSheetOpenOnOverscroll().verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                OfferTicket(
                    ui.link ?: previousLink,
                    platform,
                    label = stringResource(Res.string.ticket_invite),
                    title = stringResource(Res.string.invite_join_room, ui.roomName),
                    enabled = ui.link != null,
                    onPass = events.onPass,
                    locked = AppOnly.INVITE_LINK in platform.appOnly,
                    problem = ui.error?.let { inviteProblem(it, events.onRetry) },
                ) {
                    ui.inviter?.let { TicketDetail(stringResource(Res.string.invite_from, it)) }
                    TicketFaces(ui.here, alreadyHere(ui.here))
                }
                Box(Modifier.testTag(INVITE_OPTIONS_TAG)) { if (wide) OpenOptions(ui, events) else Options(ui, events) }
            }
            val growing = if (wide) ui.customUses || ui.customDays else ui.optionsOpen
            LaunchedEffect(growing, ui.customUses, ui.customDays) {
                if (growing) scroll.followEnd()
            }
        }
    }
}

private suspend fun ScrollState.followEnd() {
    withTimeoutOrNull(FollowEndWindow) {
        merge(snapshotFlow { maxValue }.map { true }, interactionSource.interactions.filterIsInstance<DragInteraction.Start>().map { false })
            .takeWhile { it }
            .collect { scrollTo(maxValue) }
    }
}

@Composable
private fun Options(ui: InviteUiState, events: InviteEvents) {
    val people = if (ui.uses == MAX_INVITE_USES) {
        stringResource(Res.string.invite_no_limit)
    } else {
        pluralStringResource(Res.plurals.invite_people, ui.uses, ui.uses)
    }
    val title = if (ui.optionsOpen) {
        stringResource(Res.string.invite_options)
    } else {
        stringResource(Res.string.invite_options_line, people, pluralStringResource(Res.plurals.invite_days, ui.days, ui.days))
    }
    SettingsItem(
        GroupPosition.SINGLE,
        "tune",
        IconTone.NEUTRAL,
        title,
        null,
        onClick = events.onToggleOptions,
        container = MaterialTheme.colorScheme.surfaceContainerHigh,
        below = { OptionChoices(ui, events) },
        belowOpen = ui.optionsOpen,
    ) {
        val open = animateFloatAsState(if (ui.optionsOpen) 1f else 0f, Motion.panel(0.001f))
        ExpandChevron(ui.optionsOpen, { open.value }, stringResource(Res.string.invite_options)) { events.onToggleOptions() }
    }
}

@Composable
private fun OptionChoices(ui: InviteUiState, events: InviteEvents) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PeopleChoice(ui, events, 12.dp, Modifier.padding(top = 4.dp))
        DaysChoice(ui, events, 12.dp, Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun OpenOptions(ui: InviteUiState, events: InviteEvents) {
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        PeopleChoice(ui, events, 8.dp, Modifier.weight(1f))
        DaysChoice(ui, events, 8.dp, Modifier.weight(1f))
    }
}

@Composable
private fun PeopleChoice(ui: InviteUiState, events: InviteEvents, gap: Dp, modifier: Modifier = Modifier) {
    Choice(stringResource(Res.string.invite_people_label), gap, modifier) {
        PresetsWithOther(InviteUsesPresets, ui.uses, ui.customUses, events.onUses)
        Disclosed(Unit.takeIf { ui.customUses }) {
            Stepper(pluralStringResource(Res.plurals.invite_people, ui.uses, ui.uses), ui.uses, MAX_INVITE_USES) { events.onUses(it, true) }
        }
    }
}

@Composable
private fun DaysChoice(ui: InviteUiState, events: InviteEvents, gap: Dp, modifier: Modifier = Modifier) {
    Choice(stringResource(Res.string.invite_days_label), gap, modifier) {
        PresetsWithOther(InviteDaysPresets, ui.days, ui.customDays, events.onDays)
        Disclosed(Unit.takeIf { ui.customDays }) {
            Stepper(pluralStringResource(Res.plurals.invite_days, ui.days, ui.days), ui.days, MAX_INVITE_DAYS) { events.onDays(it, true) }
        }
    }
}

@Composable
private fun Choice(label: String, gap: Dp, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(gap)) {
        Text(label, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(content = content)
    }
}

// null is the "Other" segment.
@Composable
private fun PresetsWithOther(presets: List<Int>, value: Int, custom: Boolean, onChange: (Int, Boolean) -> Unit) {
    SegmentedChoice(
        presets + null,
        selected = if (custom) null else value,
        label = { it?.toString() ?: stringResource(Res.string.invite_other) },
        contentPadding = SegmentPadding,
        onSelect = { onChange(it ?: value, it == null) },
    )
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun Stepper(text: String, value: Int, max: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        StepButton("remove", stringResource(Res.string.invite_fewer), value > 1) { onChange(value - 1) }
        Text(
            text,
            Modifier.widthIn(min = StepperTextWidth).padding(horizontal = 16.dp),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        StepButton("add", stringResource(Res.string.invite_more), value < max) { onChange(value + 1) }
    }
}

// A tap steps once, holding repeats faster and faster; the tap that ends a hold is not a step.
@Composable
private fun StepButton(icon: String, label: String, enabled: Boolean, onStep: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val step by rememberUpdatedState(onStep)
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(pressed, enabled) {
        if (!pressed || !enabled) return@LaunchedEffect
        held = false
        delay(HoldDelay)
        held = true
        var wait = RepeatStart
        while (true) {
            step()
            delay(wait)
            wait = (wait * REPEAT_SPEEDUP).coerceAtLeast(RepeatFloor)
        }
    }
    Tooltip(label) {
        FilledTonalIconButton(
            onClick = { if (!held) step() },
            modifier = Modifier.buttonHalo(source, enabled),
            enabled = enabled,
            shapes = IconButtonDefaults.shapes(),
            interactionSource = source,
        ) {
            Symbol(icon, size = 20.dp, contentDescription = label)
        }
    }
}

@Composable
private fun alreadyHere(names: List<String>): String? = when (names.size) {
    0 -> null
    1 -> stringResource(Res.string.invite_here_one, names[0])
    2 -> stringResource(Res.string.invite_here_two, names[0], names[1])
    else -> stringResource(Res.string.invite_here_more, names[0], names[1], names.size - 2)
}
