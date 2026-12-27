package app.fresence.card.media

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Settle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

private val EnterWait = 2.seconds
private const val SWAP_HALF = 0.5f

// Two friends' viewers side by side on one line: at 0 the earlier friend has the screen, at 1 the later one.
@Stable
internal class FriendCrossing(
    private val scope: CoroutineScope,
    private val leaving: MediaViewerState,
    private val friend: FriendPosts,
    private val forward: Boolean,
    private val over: (FriendCrossing) -> Unit,
) {
    private val start = if (forward) 0f else 1f
    private val end = 1f - start
    private val share = Settle(start, scope, ScreenSpring)
    private var grabbedAt = start
    private var landing: Job? = null
    private var ended = false

    private var entering by mutableStateOf<MediaViewerState?>(null)
    private var committed by mutableStateOf(false)

    val shown: MediaViewerState get() = entering?.takeIf { committed } ?: leaving
    val earlier: MediaViewerState? get() = if (forward) leaving else entering
    val later: MediaViewerState? get() = if (forward) entering else leaving

    fun holds(viewer: MediaViewerState): Boolean = viewer === leaving || viewer === entering

    fun takes(viewer: MediaViewerState): Boolean {
        if (viewer === leaving || viewer.tile.friend !== friend) return false
        entering = viewer
        return true
    }

    fun pagesAway(viewer: MediaViewerState): Float = when (viewer) {
        earlier -> -share.value
        later -> 1f - share.value
        else -> 0f
    }

    // The later friend's chrome lies over the earlier one's, and one of the two is opaque at every share, so the panel never thins out.
    fun chromeOf(viewer: MediaViewerState): Float = when (viewer) {
        earlier -> if (later == null) 1f else ((1f - share.value) / SWAP_HALF).coerceIn(0f, 1f)
        later -> (share.value / SWAP_HALF).coerceIn(0f, 1f)
        else -> 1f
    }

    fun fadeOf(viewer: MediaViewerState): Float = if (viewer === shown) 1f else shown.flight.p.coerceIn(0f, 1f)

    fun risesFrom(viewer: MediaViewerState): Boolean = viewer === earlier && later != null

    val avatarRisen: Float get() = share.value.coerceIn(0f, 1f)

    fun grab() {
        landing?.cancel()
        grabbedAt = share.value
        share.follow(grabbedAt)
    }

    fun drag(pages: Float) = share.follow((grabbedAt - pages).coerceIn(0f, 1f))

    fun letGo(pagesPerSecond: Float, flung: Boolean) {
        val to = when {
            !flung -> if (share.value < SWAP_HALF) 0f else 1f
            pagesPerSecond < 0f -> 1f
            else -> 0f
        }
        land(to, -pagesPerSecond)
    }

    fun cross() = land(end, 0f)

    fun turnBack() {
        if (!committed) land(start, share.velocity)
    }

    private fun land(to: Float, velocity: Float) {
        if (ended) return
        landing?.cancel()
        landing = scope.launch {
            committed = to == end && awaitEntering()
            if (!share.settleTo(if (committed) end else start, velocity).arrived) return@launch
            if (entering == null) awaitEntering()
            finish()
        }
    }

    private suspend fun awaitEntering(): Boolean = withTimeoutOrNull(EnterWait) { snapshotFlow { entering }.first { it != null } } != null

    fun finish() {
        if (ended) return
        ended = true
        landing?.cancel()
        share.stop()
        val arrived = entering?.takeIf { committed }
        over(this)
        if (arrived != null) {
            leaving.tile.friend?.left(on = leaving.shown?.id)
            friend.arriving = false
            leaving.drop()
        } else {
            entering?.drop()
            friend.arriving = false
        }
        scope.launch { shown.tile.friend?.comesIntoSight?.invoke() }
    }

    fun loses(viewer: MediaViewerState) {
        if (viewer === leaving) committed = entering != null
        finish()
    }
}
