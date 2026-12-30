package app.fresence.card.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import app.fresence.card.media.unfold.standingAt
import app.fresence.card.tile.PostRingEntry
import app.fresence.uikit.pressable

const val VIEWER_PREVIOUS_FRIEND = "viewer_previous_friend"
const val VIEWER_NEXT_FRIEND = "viewer_next_friend"

internal data class FriendsBeside(val previous: PostRingEntry, val next: PostRingEntry)

@Composable
internal fun BoxScope.FriendPills(viewer: MediaViewerState, friend: TileSite, beside: FriendsBeside, room: () -> RowRoom) {
    FriendPill(VIEWER_PREVIOUS_FRIEND, { viewer.turnsTo(friend, -1) }, { room().previous }) { beside.previous.avatar(PreviewHeight) }
    FriendPill(VIEWER_NEXT_FRIEND, { viewer.turnsTo(friend, 1) }, { room().next }) { beside.next.avatar(PreviewHeight) }
}

@Composable
private fun FriendPill(tag: String, onClick: () -> Unit, span: () -> RowSpan?, content: @Composable BoxScope.() -> Unit) {
    val (top, foot) = with(LocalDensity.current) { PreviewInset.toPx() to (PreviewInset + PreviewHeight).toPx() }
    Box(
        Modifier.standingAt { span()?.let { Rect(it.left, top, it.right, foot) } ?: Rect.Zero }
            .clearAndSetSemantics { testTag = tag }
            .focusProperties { canFocus = false }
            .pressable(enabled = LocalStageReach.current, indication = null, onClick = onClick),
        content = content,
    )
}
