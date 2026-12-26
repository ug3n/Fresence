package app.fresence.ui.room

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.model.RoomId
import app.fresence.ui.BarGlyph
import app.fresence.ui.model.JoinProblem
import app.fresence.ui.model.JoinRowItem
import app.fresence.ui.model.RoomItem
import app.fresence.ui.model.roomLabel
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.join_banned
import app.fresence.ui.resources.join_row_cancel
import app.fresence.ui.resources.join_row_dismiss
import app.fresence.ui.resources.join_row_refused
import app.fresence.ui.resources.join_row_room
import app.fresence.ui.resources.join_row_title
import app.fresence.ui.resources.join_update
import app.fresence.ui.resources.room_invite
import app.fresence.ui.resources.room_join
import app.fresence.ui.resources.room_members
import app.fresence.ui.resources.room_menu
import app.fresence.ui.resources.room_mute
import app.fresence.ui.resources.room_new
import app.fresence.ui.resources.room_unmute
import app.fresence.ui.room.clip.fill
import app.fresence.uikit.Button
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.Haptic
import app.fresence.uikit.IconButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.pressable
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.resources.limit_invite_full
import app.fresence.uikit.theme.FocusLayer
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.TextFocusBleed
import app.fresence.uikit.theme.cardSurface
import app.fresence.uikit.theme.floatingSurface
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNot
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

internal class RoomMenu(
    val rooms: List<RoomItem>,
    val current: RoomId?,
    val onSelect: (RoomId) -> Unit,
    val onInvite: (() -> Unit)?,
    val onMembers: () -> Unit,
    val joins: List<JoinRowItem> = emptyList(),
    val onCancelJoin: (JoinRowItem) -> Unit = {},
    val onMute: (RoomId, Boolean) -> Unit = { _, _ -> },
    val onNewRoom: () -> Unit = {},
    val onJoinRoom: () -> Unit = {},
) {
    val title: String get() = rooms.firstOrNull { it.id == current }?.name.orEmpty()
    val titleBroken: Boolean get() = rooms.firstOrNull { it.id == current }?.broken == true

    fun sameAs(other: RoomMenu?): Boolean =
        other != null && other.rooms === rooms && other.current == current && (other.onInvite == null) == (onInvite == null) && other.joins == joins
}

@Composable
@Suppress("ktlint:standard:max-line-length")
internal fun RoomTitle(title: String, expanded: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, broken: Boolean = false) {
    val description = stringResource(Res.string.room_menu)
    Row(
        modifier.heightIn(
            min = 48.dp,
        ).clickable(
            interactionSource = null,
            indication = FocusLayer(MaterialTheme.shapes.small, bleed = TextFocusBleed),
            role = Role.Button,
            onClickLabel = description,
            onClick = onClick,
        ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(roomLabel(title), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (broken) Symbol("link_off", size = 20.dp, tint = MaterialTheme.colorScheme.error)
        Symbol(if (expanded) "expand_less" else "expand_more", size = BarGlyph, tint = MaterialTheme.colorScheme.outline)
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
internal fun RoomPanel(menu: RoomMenu, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val others = menu.rooms.filter { it.id != menu.current }
    LaunchedEffect(Unit) { warmRoomPageStrings() }
    fun closing(action: () -> Unit) = {
        onClose()
        action()
    }
    Surface(modifier.padding(horizontal = 8.dp), shape = MaterialTheme.shapes.extraLarge, color = colors.cardSurface, shadowElevation = 6.dp) {
        Column(Modifier.animateContentSize(Motion.panel(IntSize.VisibilityThreshold)).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Spacer(Modifier.height(HeaderSlot))
            val listed = others.size + 2
            Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(RowGap)) {
                others.forEachIndexed { i, room ->
                    PanelRow(closing { menu.onSelect(room.id) }, rowShape(i, listed), "room_panel_row") {
                        RowLabel(roomLabel(room.name))
                        if (room.joining) Symbol("hourglass_top", size = 20.dp, tint = colors.onSurfaceVariant)
                        MuteButton(room.muted) { menu.onMute(room.id, !room.muted) }
                    }
                }
                PanelRow(closing(menu.onNewRoom), rowShape(listed - 2, listed), "room_panel_new") {
                    Symbol("add", size = 22.dp, tint = colors.primary)
                    RowLabel(stringResource(Res.string.room_new), colors.primary)
                }
                PanelRow(closing(menu.onJoinRoom), rowShape(listed - 1, listed), "room_panel_join") {
                    Symbol("arrow_forward", size = 22.dp, tint = colors.primary)
                    RowLabel(stringResource(Res.string.room_join), colors.primary)
                }
            }
            if (menu.joins.isNotEmpty()) {
                JoinRows(
                    menu.joins,
                    menu.onCancelJoin,
                    Modifier.padding(start = 8.dp, end = 8.dp, top = 12.dp),
                    fill = colors.surfaceContainerHighest,
                )
            }
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                menu.onInvite?.let { invite ->
                    PanelButton("person_add", stringResource(Res.string.room_invite), closing(invite), Modifier.weight(1f), primary = true)
                }
                PanelButton("group", stringResource(Res.string.room_members), closing(menu.onMembers), Modifier.weight(1f))
            }
        }
    }
}

private val RowGap = 2.dp
private val RowInner = 6.dp

private fun rowShape(index: Int, count: Int): Shape {
    val top = if (index == 0) SegmentOuter else RowInner
    val bottom = if (index == count - 1) SegmentOuter else RowInner
    return RoundedCornerShape(top, top, bottom, bottom)
}

@Composable
internal fun JoinRows(
    joins: List<JoinRowItem>,
    onCancel: (JoinRowItem) -> Unit,
    modifier: Modifier = Modifier,
    fill: Color = MaterialTheme.colorScheme.floatingSurface,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(RowGap)) {
        joins.forEachIndexed { i, join ->
            key(join.write.target) { JoinRow(join, rowShape(i, joins.size), fill) { onCancel(join) } }
        }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun JoinRow(join: JoinRowItem, shape: Shape, fill: Color, onCancel: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val refused = join.refusal != null
    Row(
        Modifier.fillMaxWidth().heightIn(
            min = 56.dp,
        ).clip(shape).background(fill).padding(start = 16.dp, top = 8.dp, end = 4.dp, bottom = 8.dp).testTag("join_row"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Symbol(if (refused) "error" else "hourglass_top", size = 20.dp, tint = if (refused) colors.error else colors.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(
                join.refusal?.let { refusalText(it) } ?: stringResource(Res.string.join_row_title),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                stringResource(Res.string.join_row_room, roomLabel(join.roomName)),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
        val cancel = stringResource(if (refused) Res.string.join_row_dismiss else Res.string.join_row_cancel)
        Tooltip(cancel) {
            IconButton(onClick = onCancel, modifier = Modifier.size(48.dp).testTag("join_row_cancel"), shapes = IconButtonDefaults.shapes()) {
                Symbol("close", size = 20.dp, contentDescription = cancel)
            }
        }
    }
}

@Composable
private fun refusalText(problem: JoinProblem): String = when (problem) {
    JoinProblem.Banned -> stringResource(Res.string.join_banned)
    JoinProblem.UpdateNeeded -> stringResource(Res.string.join_update)
    JoinProblem.InviteFull -> stringResource(KitRes.string.limit_invite_full)
    else -> stringResource(Res.string.join_row_refused)
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check", "ktlint:standard:max-line-length")
private fun PanelButton(symbol: String, label: String, onClick: () -> Unit, modifier: Modifier, primary: Boolean = false) {
    val content: @Composable RowScope.() -> Unit = {
        Symbol(symbol, size = 18.dp)
        Text(label, Modifier.padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    val sized = modifier.heightIn(min = 56.dp)
    val padding = PaddingValues(horizontal = 8.dp)
    if (primary) {
        Button(onClick = onClick, modifier = sized, shapes = ButtonDefaults.shapes(), contentPadding = padding, content = content)
    } else {
        FilledTonalButton(onClick = onClick, modifier = sized, shapes = ButtonDefaults.shapes(), contentPadding = padding, content = content)
    }
}

@Composable
private fun PanelRow(onClick: () -> Unit, shape: Shape, tag: String, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .pressable(interactionSource = remember { WithoutPress() }, onClick = onClick)
            .padding(start = 16.dp, end = 8.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun RowScope.RowLabel(label: String, color: Color = Color.Unspecified) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun MuteButton(muted: Boolean, onToggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val label = stringResource(if (muted) Res.string.room_unmute else Res.string.room_mute)
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val disc by animateColorAsState(
        if (muted) colors.secondaryContainer else colors.secondaryContainer.copy(alpha = 0f),
        MaterialTheme.motionScheme.defaultEffectsSpec(),
    )
    val haptics = rememberHaptics()
    Tooltip(label) {
        IconButton(
            onClick = {
                haptics.play(if (muted) Haptic.SWITCH_ON else Haptic.SWITCH_OFF)
                onToggle()
            },
            shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.size(40.dp).testTag("room_panel_mute"),
            colors = IconButtonDefaults.iconButtonColors(containerColor = disc),
        ) {
            Crossfade(muted, animationSpec = effects) { off ->
                Symbol(
                    if (off) "notifications_off" else "notifications",
                    size = 20.dp,
                    tint = if (off) colors.onSecondaryContainer else colors.onSurfaceVariant,
                    contentDescription = label,
                )
            }
        }
    }
}

private class WithoutPress(private val source: MutableInteractionSource = MutableInteractionSource()) : MutableInteractionSource by source {
    override val interactions: Flow<Interaction> = source.interactions.filterNot { it is PressInteraction }
}
