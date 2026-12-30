package app.fresence.card.media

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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fresence.card.media.unfold.standingAt
import app.fresence.card.tile.PostRingEntry
import app.fresence.uikit.Symbol
import app.fresence.uikit.pressable

const val VIEWER_PREVIOUS_FRIEND = "viewer_previous_friend"
const val VIEWER_NEXT_FRIEND = "viewer_next_friend"

private val ClosedPill = PreviewHeight
private val ReadablePill = 104.dp
private val OpenPill = 140.dp
private val PillGap = 8.dp
private val NameSides = 6.dp
private val PillChevron = 18.dp
private const val NAME_SHOWS_FROM = 0.6f

@Composable
internal fun pillSizes(next: PostRingEntry): PillSizes {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.titleSmall
    val density = LocalDensity.current
    val name = next.name()
    return remember(measurer, style, density, name) {
        with(density) {
            val whole = (ClosedPill + PillChevron + NameSides * 3).toPx() + measurer.measure(name, style, maxLines = 1).size.width
            PillSizes(ClosedPill.toPx(), whole.coerceAtMost(ReadablePill.toPx()), whole.coerceAtMost(OpenPill.toPx()), PillGap.toPx())
        }
    }
}

internal data class FriendsBeside(val previous: PostRingEntry, val next: PostRingEntry)

@Composable
internal fun BoxScope.FriendPills(viewer: MediaViewerState, friend: TileSite, beside: FriendsBeside, pills: RowPills, room: () -> RowRoom) {
    val named = { if (pills.fitsName) room().named else 0f }
    FriendPill(VIEWER_PREVIOUS_FRIEND, { viewer.turnsTo(friend, -1) }, { room().previous }, { 0f }) { beside.previous.avatar(ClosedPill) }
    FriendPill(VIEWER_NEXT_FRIEND, { viewer.turnsTo(friend, 1) }, { room().next }, named) {
        if (pills.fitsName) FriendName(beside.next.name(), pills.open, named)
        beside.next.avatar(ClosedPill)
    }
}

@Composable
private fun FriendPill(tag: String, onClick: () -> Unit, span: () -> RowSpan?, named: () -> Float, content: @Composable BoxScope.() -> Unit) {
    val (top, foot) = with(LocalDensity.current) { PreviewInset.toPx() to (PreviewInset + ClosedPill).toPx() }
    val ground = MaterialTheme.colorScheme.secondaryContainer
    Box(
        Modifier.standingAt { span()?.let { Rect(it.left, top, it.right, foot) } ?: Rect.Zero }
            .drawBehind { drawRoundRect(ground, cornerRadius = CornerRadius(size.height / 2), alpha = named().coerceIn(0f, 1f)) }
            .clearAndSetSemantics { testTag = tag }
            .focusProperties { canFocus = false }
            .pressable(enabled = LocalStageReach.current, indication = null, onClick = onClick),
        content = content,
    )
}

@Composable
private fun BoxScope.FriendName(name: String, open: Float, named: () -> Float) {
    val ink = MaterialTheme.colorScheme.onSecondaryContainer
    val width = with(LocalDensity.current) { open.toDp() }
    Box(Modifier.matchParentSize().clip(CircleShape).graphicsLayer { alpha = ((named() - NAME_SHOWS_FROM) / (1f - NAME_SHOWS_FROM)).coerceIn(0f, 1f) }) {
        Row(
            Modifier.wrapContentWidth(Alignment.Start, unbounded = true).fillMaxHeight().requiredWidth(width)
                .padding(start = ClosedPill + NameSides, end = NameSides),
            horizontalArrangement = Arrangement.spacedBy(NameSides),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(name, Modifier.weight(1f), color = ink, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Symbol("chevron_right", size = PillChevron, tint = ink)
        }
    }
}
