package app.fresence.card.media

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlin.math.roundToInt

private data class HeldRow(val friend: TileSite, val at: Float)

/** The row of previews stands where the pager does, and under the finger while it is held. */
@Stable
internal class PostRowState(private val viewer: MediaViewerState, scope: CoroutineScope) {
    private var held by mutableStateOf<HeldRow?>(null)
    private val stack = PictureStack(scope, viewer.items, { viewer.count }, viewer::itemAt) {
        held?.let { firstPageBeside(it.friend) + it.at } ?: viewer.position
    }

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

    fun grab(friend: TileSite) {
        val count = viewer.postsOf(friend).size
        held = HeldRow(friend, viewer.within(friend, viewer.position).coerceIn(0f, (count - 1).coerceAtLeast(0).toFloat()))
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
        val page = firstPageBeside(friend) + scrubbedPost(post.toFloat(), viewer.postsOf(friend).size)
        stack.fade(landed = page, way = viewer.pager.restPitch)
        held = null
        viewer.pick(page)
    }

    private fun firstPageBeside(friend: TileSite): Int = viewer.heading - viewer.within(friend, viewer.heading.toFloat()).roundToInt()
}
