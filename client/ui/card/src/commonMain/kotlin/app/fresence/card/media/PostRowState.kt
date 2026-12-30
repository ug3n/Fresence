package app.fresence.card.media

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.uikit.eachFrame
import app.fresence.uikit.frameStepSeconds
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private val ScrubSettles = 120.milliseconds

private data class HeldRow(val friend: TileSite, val scrub: RowScrub)

private data class RowDrift(val friend: TileSite, val by: Float)

/** The row of previews stands where the pager does; under a finger it stands still and the finger points at a post. */
@Stable
internal class PostRowState(private val viewer: MediaViewerState, private val scope: CoroutineScope) {
    private var held by mutableStateOf<HeldRow?>(null)
    private var drift by mutableStateOf<RowDrift?>(null)
    private var holding: Job? = null
    private val stack = PictureStack(scope, viewer.items, { viewer.count }, viewer::itemAt) {
        held?.let { firstPageBeside(it.friend) + pointed(it) } ?: viewer.position
    }

    fun scrubs(friend: TileSite): Boolean = held?.friend === friend

    fun shares(friend: TileSite): List<Float> {
        val posts = viewer.postsOf(friend)
        val drawn = stack.drawn
        val shares = posts.map { drawn[it.id] ?: 0f }
        val whole = shares.sum()
        return if (whole > 0f) shares.map { it / whole } else sharesAt(viewer.within(friend, viewer.position), posts.size)
    }

    fun startOf(friend: TileSite, row: List<PreviewCell>, room: RowRoom): Float {
        held?.takeIf { it.friend === friend }?.let { return it.scrub.startOf(row) }
        val left = drift?.takeIf { it.friend === friend }?.by ?: 0f
        return row.leftAtRest(room) + left * (1f - stack.risen)
    }

    fun near(friend: TileSite): Int {
        val at = held?.takeIf { it.friend === friend }?.let(::pointed) ?: viewer.within(friend, viewer.heading.toFloat())
        return scrubbedPost(at, viewer.postsOf(friend).size)
    }

    fun grab(friend: TileSite, scrub: RowScrub) {
        stack.fade(landed = viewer.heading, way = viewer.pager.restPitch)
        held = HeldRow(friend, scrub)
        drift = null
        holding?.cancel()
        holding = scope.launch {
            launch { showsWhatIsPointedAt(friend) }
            runsAtTheEdges()
        }
    }

    @OptIn(FlowPreview::class)
    private suspend fun showsWhatIsPointedAt(friend: TileSite) =
        snapshotFlow { near(friend) }.debounce(ScrubSettles).collect { post -> viewer.fadeInPlace(firstPageBeside(friend) + post) }

    private suspend fun runsAtTheEdges() = snapshotFlow { held?.let { it.scrub.runs(countOf(it)) } == true }.collectLatest { runs ->
        eachFrame({ runs }) { nanos ->
            held = held?.let { it.copy(scrub = it.scrub.ran(frameStepSeconds(0, nanos), countOf(it))) }
        }
    }

    fun drag(by: Float) {
        held = held?.let { it.copy(scrub = it.scrub.copy(finger = it.scrub.finger + by)) }
    }

    fun release(row: List<PreviewCell>, room: RowRoom) {
        val friend = held?.friend ?: return
        pick(friend, near(friend), row, room)
    }

    fun pick(friend: TileSite, post: Int, row: List<PreviewCell>, room: RowRoom) {
        holding?.cancel()
        val page = firstPageBeside(friend) + scrubbedPost(post.toFloat(), viewer.postsOf(friend).size)
        stack.fade(landed = page, way = viewer.pager.restPitch)
        drift = if (row.isEmpty()) null else RowDrift(friend, row.first().left - row.leftAtRest(room))
        held = null
        viewer.fadeInPlace(page)
    }

    private fun pointed(row: HeldRow): Float = row.scrub.position.coerceIn(0f, (countOf(row) - 1).coerceAtLeast(0).toFloat())

    private fun countOf(row: HeldRow): Int = viewer.postsOf(row.friend).size

    private fun firstPageBeside(friend: TileSite): Int = viewer.heading - viewer.within(friend, viewer.heading.toFloat()).roundToInt()
}
