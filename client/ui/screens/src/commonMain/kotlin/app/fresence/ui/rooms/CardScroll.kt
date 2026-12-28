package app.fresence.ui.rooms

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import app.fresence.ui.room.clip.FabDipGap
import app.fresence.ui.room.sticker.NoteOverhang
import app.fresence.uikit.frameStepSeconds
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

private const val FOLLOW_TIMEOUT_S = 1.5f

@Stable
internal class CardScroll(private val detail: Section, private val phase: () -> CardPhase, private val send: (CardEvent) -> Unit) {
    var bottom by mutableFloatStateOf(0f)
        private set
    var frame = Rect.Zero
        private set
    var size by mutableStateOf(IntSize.Zero)
    val bringIntoView = BringIntoViewRequester()

    fun placed(at: Rect) {
        frame = at
        bottom = at.bottom
    }

    private class Shown(
        val account: String,
        val list: ExpandFollow?,
        val expanded: Boolean,
        val hasDetail: Boolean,
        val incomingSticker: Boolean,
        val density: Density,
    )

    private val shows = MutableStateFlow<Shown?>(null)

    fun shown(account: String, list: ExpandFollow?, expanded: Boolean, hasDetail: Boolean, incomingSticker: Boolean, density: Density) {
        shows.value = Shown(account, list, expanded, hasDetail, incomingSticker, density)
    }

    suspend fun run(): Unit = coroutineScope {
        val shown = shows.filterNotNull()
        launch { shown.distinctUntilChangedBy { it.account to it.list?.dip }.collectLatest(::keepDockBelow) }
        launch { shown.distinctUntilChangedBy { it.expanded }.collectLatest(::followOpening) }
        launch { shown.distinctUntilChangedBy { it.incomingSticker }.collectLatest(::followNote) }
    }

    private suspend fun keepDockBelow(shown: Shown) {
        val dip = shown.list?.dip ?: return
        snapshotFlow { bottom }.collect { if (!phase().following) dip.track(shown.account, it) }
    }

    private suspend fun followOpening(shown: Shown): Unit = coroutineScope {
        val list = shown.list
        if (!shown.expanded) list?.dip?.release(shown.account)
        launch { bringIntoViewWhileOpening(list) }
        if (list != null && shown.expanded && shown.hasDetail) keepGrowthAbove(shown.account, list, shown.density)
    }

    private suspend fun bringIntoViewWhileOpening(list: ExpandFollow?) {
        snapshotFlow { size }.collectLatest { size ->
            if (list == null && detail.opening && detail.moving) {
                bringIntoView.bringIntoView(Rect(0f, 0f, size.width.toFloat(), size.height.toFloat()))
            }
        }
    }

    private suspend fun keepGrowthAbove(account: String, list: ExpandFollow, density: Density) {
        val clearance = with(density) { list.clearance.toPx() }
        val edge = with(density) { FabDipGap.toPx() - CardPadding.toPx() }
        val opening = !detail.open
        var previous = withFrameNanos { it }
        var elapsed = 0f
        send(CardEvent.FollowStarted(FollowKind.EXPAND))
        try {
            do {
                val now = withFrameNanos { it }
                val seconds = frameStepSeconds(previous, now)
                previous = now
                elapsed += seconds
                val growth = detail.growth(seconds)
                val dip = list.dip?.takeIf { it.shown }
                val overflow = if (dip == null) {
                    bottom + growth + clearance - list.viewport().bottom
                } else {
                    val need = bottom + growth + edge - dip.homeTop
                    val dipped = need.coerceAtMost(dip.room).coerceAtLeast(dip.value)
                    if (dipped > dip.value) dip.follow(dipped, account, edge)
                    need - dipped
                }
                if (opening && overflow > 0f) list.scroll.dispatchRawDelta(overflow)
            } while (!detail.open && elapsed < FOLLOW_TIMEOUT_S && !list.scroll.isScrollInProgress)
        } finally {
            send(CardEvent.FollowEnded(FollowKind.EXPAND))
        }
    }

    private suspend fun followNote(shown: Shown) {
        val list = shown.list
        if (list == null || !shown.incomingSticker) return
        val overhang = with(shown.density) { NoteOverhang.toPx() }
        val from = list.scroll.value
        val dip = list.dip?.takeIf { it.shown }
        val edge = overhang + with(shown.density) { FabDipGap.toPx() }
        val start = dip?.value ?: 0f
        val need = if (dip == null) {
            bottom + overhang + with(shown.density) { list.clearance.toPx() } - list.viewport().bottom
        } else {
            bottom + edge - dip.homeTop
        }
        val dipped = if (dip == null) start else need.coerceAtMost(dip.room).coerceAtLeast(start)
        val overflow = need - dipped
        if (overflow <= 0f && dipped == start) return
        send(CardEvent.FollowStarted(FollowKind.STICKER))
        try {
            Animatable(0f).animateTo(1f, Motion.panel(Motion.RestFraction)) {
                if (dip != null && dipped > start) dip.follow(start + (dipped - start) * value, shown.account, edge)
                if (overflow > 0f) list.scroll.dispatchRawDelta(from + overflow * value - list.scroll.value)
            }
        } finally {
            send(CardEvent.FollowEnded(FollowKind.STICKER))
        }
    }
}
