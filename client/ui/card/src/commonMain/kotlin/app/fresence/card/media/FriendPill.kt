package app.fresence.card.media

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.card.media.unfold.standingAt
import app.fresence.card.tile.PostRingEntry
import app.fresence.uikit.Symbol
import app.fresence.uikit.pressable

const val VIEWER_PREVIOUS_FRIEND = "viewer_previous_friend"
const val VIEWER_NEXT_FRIEND = "viewer_next_friend"

private val PillHeight = 48.dp
private val ClosedPill = PillHeight
private val ReadablePill = 96.dp
private val OpenPill = 140.dp
private val PillGap = 12.dp
private val PillAvatar = 40.dp
private val AvatarInset = (ClosedPill - PillAvatar) / 2
private val PillEnd = 6.dp
private val PillChevron = 20.dp

internal fun Density.pillSizes() = PillSizes(ClosedPill.toPx(), ReadablePill.toPx(), OpenPill.toPx(), PillGap.toPx())

internal data class FriendsBeside(val previous: PostRingEntry, val next: PostRingEntry)

@Composable
internal fun BoxScope.FriendPills(viewer: MediaViewerState, friend: TileSite, room: RowRoom, row: () -> List<PreviewCell>) {
    val (previous, next) = viewer.friendsBeside(friend) ?: return
    FriendPill(VIEWER_PREVIOUS_FRIEND, room, { viewer.turnsTo(friend, -1) }, { room.previous(row()) }) { previous.avatar(PillAvatar) }
    val nextCell = { room.next(row()) }
    FriendPill(VIEWER_NEXT_FRIEND, room, { viewer.turnsTo(friend, 1) }, nextCell) { NamedFriend(next, room) { nextCell()?.weight ?: 0f } }
}

@Composable
private fun FriendPill(tag: String, room: RowRoom, onClick: () -> Unit, cell: () -> PreviewCell?, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val height = with(density) { PillHeight.toPx() }
    val top = with(density) { (ScreenRowHeight - PillHeight).toPx() / 2 }
    val closed = room.pills?.closed ?: return
    val standing = { cell()?.takeIf { it.isIn(room.width) }?.squeezed(room.width) }
    Box(
        Modifier.standingAt { standing()?.let { Rect(it.left, top, it.right, top + height) } ?: Rect.Zero }
            .graphicsLayer { alpha = (size.width / FadesBelow.toPx()).coerceAtMost(1f) }
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .clearAndSetSemantics { testTag = tag }
            .focusProperties { canFocus = false }
            .pressable(enabled = LocalStageReach.current, indication = null, onClick = onClick),
    ) {
        Box(
            Modifier.graphicsLayer { alpha = standing()?.let { (2 * it.width / closed - 1f).coerceIn(0f, 1f) } ?: 0f }
                .wrapContentWidth(Alignment.Start, unbounded = true).fillMaxHeight().padding(start = AvatarInset),
            contentAlignment = Alignment.CenterStart,
        ) { content() }
    }
}

@Composable
private fun NamedFriend(owner: PostRingEntry, room: RowRoom, seen: () -> Float) {
    val ink = MaterialTheme.colorScheme.onSecondaryContainer
    val open = with(LocalDensity.current) { (room.pills?.afterLast ?: 0f).toDp() }.coerceAtLeast(ReadablePill)
    Row(
        Modifier.requiredWidth(open - AvatarInset),
        horizontalArrangement = Arrangement.spacedBy(PillEnd),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val named = Modifier.graphicsLayer { alpha = seen() }
        owner.avatar(PillAvatar)
        Text(owner.name(), named.weight(1f), color = ink, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(named.padding(end = PillEnd)) { Symbol("chevron_right", size = PillChevron, tint = ink) }
    }
}
