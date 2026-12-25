package app.fresence.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.MediaId
import app.fresence.model.MediaItem
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runEagerOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.PhotoSource
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.captureToImage
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import okio.ByteString.Companion.toByteString
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val FRAME_MS = 16L
private const val SETTLED_MS = 700L
private const val WINDOW_WIDTH = 400
private const val WINDOW_HEIGHT = 800
private const val POSTS_LABEL = "Your posts"
private const val JUMP_SHARE = 0.6f
private const val HOST_TAG = "menu_host"
private const val NOTIFY_LABEL = "Notify friends"
private const val NOTIFIED_LABEL = "Friends notified"
private const val BELL_PX = 24f
private const val BELL_STEP_SHARE = 0.3f
private const val CLOSED_FRAMES = 12

@OptIn(ExperimentalTestApi::class)
class PostMenuContentMotionTest : MainClockTest() {
    private val actions = CoroutineScope(Dispatchers.Unconfined)
    private val clock = DemoClock()
    private val sample = SampleAgent(clock)
    private val live = MutableStateFlow(sample.model.value)
    private var notifyCalls = 0
    private val agent = object : Agent by sample {
        override val model = live

        override suspend fun notifyMedia(media: MediaId) {
            notifyCalls++
            notified(clock.now()) { it == media }
        }
    }

    private fun notified(at: Instant?, which: (MediaId) -> Boolean = { true }) = live.update { model ->
        val items = model.media.items.mapValues { (_, shown) -> shown.map { if (which(it.ref.id)) it.copy(notifyAt = at) else it } }
        model.copy(media = model.media.copy(items = items))
    }

    private val mine = live.value.media.items.getValue(Sample.friends).first { it.owner == live.value.me?.account }

    private fun seed(posts: Int) = live.update { model ->
        val items = if (posts == 0) emptyMap() else mapOf(Sample.friends to (0 until posts).map { n -> mine.at(n) })
        model.copy(media = model.media.copy(items = items, uploads = emptyList()))
    }

    private fun MediaItem.at(n: Int): MediaItem {
        val id = MediaId(ref.id.bytes.toByteArray().also { it[0] = (it[0] + n).toByte() }.toByteString())
        return copy(ref = ref.copy(id = id), postedAt = postedAt?.minus(n.hours), expiresAt = expiresAt + n.hours)
    }

    private lateinit var post: PostState

    private fun ComposeUiTest.menu(listOpen: Boolean) {
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(secondaryContainer = Color.Black, onSecondaryContainer = Color.Green)) {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                post = remember { closing(PostState(agent, Sample.friends, clock, Gallery)) }
                val outbox = remember { closing(OutboxState(agent)) }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(now, LocalRunner provides runner, LocalMinute provides rememberMinute(now), LocalTileMotion provides false) {
                    Box(Modifier.width(WINDOW_WIDTH.dp).heightIn(max = WINDOW_HEIGHT.dp).testTag(HOST_TAG)) { PostMenuContent(post, outbox) }
                }
            }
        }
        if (listOpen) {
            runOnIdle { post.openPosts() }
            frames((SETTLED_MS / FRAME_MS).toInt())
        }
    }

    private object Gallery : app.fresence.ui.platform.PhotoSources {
        override val sources = listOf(PhotoSource.CAMERA, PhotoSource.GALLERY)

        override suspend fun pick(source: PhotoSource): String? = null
    }

    private fun ComposeUiTest.frames(count: Int, each: () -> Unit = {}) = repeat(count) {
        mainClock.advanceTimeBy(FRAME_MS)
        each()
    }

    private fun ComposeUiTest.hostHeight() = onNodeWithTag(HOST_TAG).fetchSemanticsNode().boundsInRoot.height

    private fun ComposeUiTest.assertGlides(name: String, tops: List<Float>) {
        val moved = abs(tops.last() - tops.first())
        val biggest = tops.zipWithNext { a, b -> abs(b - a) }.max()
        assertTrue(moved > 8f, "$name: the row did not move at all: $tops")
        assertTrue(biggest < moved * JUMP_SHARE, "$name: the row jumped $biggest of $moved in one frame: $tops")
    }

    private fun ComposeUiTest.openQuietPost() {
        seed(1)
        notified(null)
        menu(listOpen = true)
        runOnIdle { post.open(post.ui.posts.first().media) }
        frames((SETTLED_MS / FRAME_MS).toInt())
    }

    // The test theme paints only the bell glyph green in the right half; the expiry badge shares the colour on the left.
    private fun ComposeUiTest.bell(): Rect? {
        val image = onNodeWithTag(HOST_TAG).captureToImage().toPixelMap()
        var found: Rect? = null
        for (y in 0 until image.height) {
            for (x in image.width / 2 until image.width) {
                val pixel = image[x, y]
                if (pixel.green < 0.5f || pixel.red > 0.3f || pixel.blue > 0.3f) continue
                val dot = Rect(x.toFloat(), y.toFloat(), x + 1f, y + 1f)
                found = found?.let { Rect(minOf(it.left, dot.left), minOf(it.top, dot.top), maxOf(it.right, dot.right), maxOf(it.bottom, dot.bottom)) } ?: dot
            }
        }
        return found
    }

    private fun ComposeUiTest.oneBell(): Rect {
        val drawn = assertNotNull(bell(), "a frame without the bell")
        assertTrue(drawn.width <= BELL_PX && drawn.height <= BELL_PX, "two bells, or one stretched: $drawn")
        return drawn
    }

    private fun ComposeUiTest.flight(start: () -> Unit): List<Offset> {
        val path = mutableListOf(oneBell().center)
        start()
        frames((SETTLED_MS / FRAME_MS).toInt()) { path += oneBell().center }
        return path
    }

    private fun assertFlies(name: String, path: List<Offset>) {
        val moved = (path.last() - path.first()).getDistance()
        val biggest = path.zipWithNext { a, b -> (b - a).getDistance() }.max()
        assertTrue(moved > BELL_PX * 4, "$name: the bell did not move: $path")
        assertTrue(biggest < moved * BELL_STEP_SHARE, "$name: the bell jumped $biggest of $moved in one frame: $path")
    }

    private fun ComposeUiTest.tapNotify() = onNodeWithContentDescription(NOTIFY_LABEL).performClick()

    @Test
    fun theNotifyBellFliesToThePhotoAndBackWithoutAJump() = runEagerOnMainClock {
        openQuietPost()

        assertFlies("onto the photo", flight { tapNotify() })
        assertFlies("back to the button", flight { notified(null) })
    }

    @Test
    fun quickRepeatTapsOnTheNotifyBellEndInOneBell() = runEagerOnMainClock {
        openQuietPost()
        val button = onNodeWithContentDescription(NOTIFY_LABEL).fetchSemanticsNode().boundsInRoot.center

        repeat(3) {
            onRoot().performTouchInput { click(button) }
            frames(4) { oneBell() }
        }
        frames((SETTLED_MS / FRAME_MS).toInt()) { oneBell() }

        assertEquals(1, notifyCalls)
        onAllNodesWithContentDescription(NOTIFIED_LABEL).assertCountEquals(1)
        onAllNodesWithContentDescription(NOTIFY_LABEL).assertCountEquals(0)
    }

    @Test
    fun closingThePostMidMoveLeavesNoBellFlying() = runEagerOnMainClock {
        openQuietPost()
        val from = oneBell().center
        tapNotify()
        frames(6)
        val midway = oneBell().center
        assertTrue((midway - from).getDistance() > BELL_PX, "the bell had not left the button: $from $midway")

        runOnIdle { post.closeSheet() }
        frames(CLOSED_FRAMES)

        assertNull(bell(), "a bell is still drawn over the list")
        frames((SETTLED_MS / FRAME_MS).toInt()) { assertNull(bell(), "a bell came back over the list") }
    }

    @Test
    fun aDeletedPostLeavesTheListWithoutTheRowsBelowItJumping() = runEagerOnMainClock {
        seed(3)
        menu(listOpen = true)
        val heights = mutableListOf(hostHeight())
        runOnIdle { post.delete(post.ui.posts.first().media) }
        frames((SETTLED_MS / FRAME_MS).toInt()) { heights += hostHeight() }

        assertGlides("post row out", heights)
    }

    @Test
    fun theFirstPostMakesThePostsTileGrowInsteadOfAppearingAtOnce() = runEagerOnMainClock {
        seed(0)
        menu(listOpen = false)
        frames(4)
        val widths = mutableListOf<Float>()
        fun width() = onAllNodesWithContentDescription(POSTS_LABEL, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.width
        seed(1)
        frames((SETTLED_MS / FRAME_MS).toInt()) { width()?.let { widths += it } }

        assertTrue(widths.size > 4, "the posts tile never showed: $widths")
        assertTrue(widths.first() < widths.last() * 0.5f, "the tile started at ${widths.first()} of ${widths.last()}")
        assertTrue(widths.zipWithNext().all { (a, b) -> b >= a - 0.5f }, "the tile width is not monotonic: $widths")
    }
}
