package app.fresence.card.media

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private val ScrubSettles = 120.milliseconds

private data class HeldRow(val friend: TileSite, val at: Float)

/** The row of previews stands where the pager does, and under the finger while it is held. */
@Stable
internal class PostRowState(private val viewer: MediaViewerState, private val scope: CoroutineScope) {
    private var held by mutableStateOf<HeldRow?>(null)
    private var settling: Job? = null
    private val stack = PictureStack(scope, viewer.items, { viewer.count }, viewer::itemAt) {
        held?.let { firstPageBeside(it.friend) + it.at } ?: viewer.position
    }

    fun scrubs(friend: TileSite): Boolean = held?.friend === friend

    fun shares(friend: TileSite): List<Float> {
        val posts = viewer.postsOf(friend)
        val drawn = stack.drawn
        val shares = posts.map { drawn[it.id] ?: 0f }
        val whole = shares.sum()
        return if (whole > 0f) shares.map { it / whole } else sharesAt(viewer.within(friend, viewer.position), posts.size)
    }

    fun near(friend: TileSite): Int {
        val at = held?.takeIf { it.friend === friend }?.at ?: viewer.within(friend, viewer.heading.toFloat())
        return scrubbedPost(at, viewer.postsOf(friend).size)
    }

    @OptIn(FlowPreview::class)
    fun grab(friend: TileSite) {
        val count = viewer.postsOf(friend).size
        held = HeldRow(friend, viewer.within(friend, viewer.position).coerceIn(0f, (count - 1).coerceAtLeast(0).toFloat()))
        settling?.cancel()
        settling = scope.launch {
            snapshotFlow { near(friend) }.debounce(ScrubSettles).collect { post -> viewer.fadeInPlace(firstPageBeside(friend) + post) }
        }
    }

    fun drag(by: Float, sizes: PreviewSizes) {
        val row = held ?: return
        held = row.copy(at = scrubbedTo(row.at, by, viewer.postsOf(row.friend).size, sizes))
    }

    fun release() {
        val row = held ?: return
        pick(row.friend, near(row.friend))
    }

    fun pick(friend: TileSite, post: Int) {
        settling?.cancel()
        val page = firstPageBeside(friend) + scrubbedPost(post.toFloat(), viewer.postsOf(friend).size)
        stack.fade(landed = page, way = viewer.pager.restPitch)
        held = null
        viewer.fadeInPlace(page)
    }

    private fun firstPageBeside(friend: TileSite): Int = viewer.heading - viewer.within(friend, viewer.heading.toFloat()).roundToInt()
}
