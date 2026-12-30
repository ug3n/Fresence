package app.fresence.card.media

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.FakeClipDecoder
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.PhoneWindow
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.TileSeries
import app.fresence.card.tile.WithFullScreen
import app.fresence.card.tile.providesWithMedia
import app.fresence.card.tile.reel
import app.fresence.card.tile.shot
import app.fresence.media.Live
import app.fresence.ui.app.TileTime
import app.fresence.uikit.Chaos
import app.fresence.uikit.RestCheck
import app.fresence.uikit.cancelTouch
import app.fresence.uikit.chaos
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class ViewerRowChaosTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")
    private val items: List<SeriesItem> = List(POSTS) { at ->
        if (at % CLIP_EVERY == 1) reel("c$at", POSTS - at, start) else shot("p$at", POSTS - at, start)
    }
    private var screen: MediaScreen? = null
    private var mounted by mutableStateOf(true)
    private var mounts by mutableIntStateOf(0)

    private val viewer get() = screen?.shown

    @Test
    fun twitchyTouchesOnTheRowTheFigureAndTheFilmLeaveTheViewerWholeOrClosed() =
        runSkikoComposeUiTest(PhoneWindow, testTimeout = twitchyTimeout(twitchyTouches(TOUCHES))) {
            open()
            chaos(
                SEED,
                twitchyTouches(TOUCHES),
                Kinds,
                cancels = true,
                rest = listOf(RestCheck("viewer") { broken() }),
                stillOpen = mapOf(Live.Player to 1),
                restore = { restored() },
            ) { touched() }
        }

    private fun ComposeUiTest.open() {
        mainClock.autoAdvance = false
        setContent {
            val series = remember { TileSeries(items, emptySet()) {} }
            val clips = remember { CardAmbient(FakeClipDecoder(playhead = 2.seconds, length = 10.seconds, showsSeeks = true, soundIn = { true })) }
            TileTime(start, *LocalCardAmbient providesWithMedia clips) {
                MaterialTheme {
                    WithFullScreen(on = true) {
                        val media = LocalMediaScreen.current
                        SideEffect { screen = media }
                        if (mounted) {
                            key(mounts) { HostedViewer(series, 0, Rect(0f, 0f, 100f, 100f), {}, { mounted = false }) }
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(OPENS_MS)
        waitForIdle()
    }

    private fun Chaos.restored(): Boolean {
        val shown = viewer
        if (shown == null) {
            mounted = false
            frame()
            mounts++
            mounted = true
            rested()
        } else if (shown.zoom.zoomed && test.placed(VIEWER_CLOSE) == null) {
            test.onRoot().performTouchInput { click(Offset(centerX, centerY)) }
            rested()
            assertTrue(viewer == null || test.placed(VIEWER_CLOSE) != null, "${what()}: a tap on a zoomed post does not bring the controls back")
        } else {
            return false
        }
        return true
    }

    private fun Chaos.rested(): Boolean = settle(
        look = { listOf(viewer?.shown?.id, test.placed(VIEWER_CLOSE)?.boundsInRoot, test.placed(VIEWER_FIGURE)?.boundsInRoot) },
        idle = { viewer?.let { it.zoom.zoomed || test.placed(VIEWER_CLOSE) != null } != false },
        calm = CALM_FRAMES,
    )

    private fun Chaos.touched(): Boolean {
        val kind = Kinds[random.nextInt(Kinds.size)]
        val root = test.onRoot()
        val row = test.placed(VIEWER_DOTS)?.boundsInRoot ?: MediaArea
        val figure = test.placed(VIEWER_FIGURE)?.boundsInRoot ?: row
        val film = test.placed(VIEWER_METER)?.boundsInRoot
        val whole = !caught && viewer?.zoom?.zoomed == false
        fun anywhere(area: Rect) = Offset(area.left + area.width * random.nextFloat(), area.top + area.height * random.nextFloat())
        fun tap(at: Offset) {
            root.performTouchInput { click(at) }
            note("touch $touch: $kind at $at")
        }
        when (kind) {
            SCRUB -> twitch(root, REACH, origin = row)
            PREVIEW -> tap(anywhere(row))
            FIGURE -> tap(figure.center)
            DRAG_FIGURE -> twitch(root, REACH, origin = figure)
            FILM_TAP -> tap(anywhere(film ?: row))
            DRAG_FILM -> twitch(root, REACH, origin = film ?: row)
            SWIPE -> {
                val from = anywhere(MediaArea)
                val by = (if (random.nextBoolean()) 1 else -1) * (SWIPE_LEAST + random.nextFloat() * REACH)
                root.performTouchInput {
                    down(from)
                    repeat(SWIPE_STEPS) { moveBy(Offset(by / SWIPE_STEPS, 0f), delayMillis = 16) }
                }
                lift("$kind by $by from $from")
            }
            MEDIA -> twitch(root, REACH, origin = MediaArea)
            PULL_SHORT, PULL_FAR -> {
                val from = anywhere(MediaArea)
                val by = if (kind == PULL_FAR) FAR_PULL else SHORT_PULL
                root.performTouchInput {
                    down(from)
                    repeat(PULL_STEPS) { moveBy(Offset(0f, by / PULL_STEPS), delayMillis = 32) }
                    repeat(HOLD_STEPS) { move(delayMillis = 32) }
                }
                val cancelled = lift("$kind from $from")
                if (whole && !cancelled) {
                    rested()
                    assertEquals(kind == PULL_SHORT, viewer != null, "${what()}: $kind from $from, the viewer is open: ${viewer != null}")
                }
            }
        }
        played(kind)
        if (random.nextInt(CATCH_ONE_IN) == 0) {
            pause(CAUGHT_FRAMES)
            return false
        }
        assertTrue(rested(), "${what()}: $kind never comes to rest")
        return true
    }

    private fun Chaos.lift(what: String): Boolean {
        val cancelled = random.nextInt(CANCEL_ONE_IN) == 0
        if (cancelled) test.cancelTouch(test.onRoot()) else test.onRoot().performTouchInput { up() }
        note("touch $touch: $what, ${if (cancelled) "cancelled" else "up"}")
        return cancelled
    }

    private fun ComposeUiTest.broken(): String? {
        val shown = viewer
        val chrome = listOf(VIEWER_CLOSE, VIEWER_HEADER, VIEWER_PANEL, VIEWER_DOTS, VIEWER_FIGURE)
        if (shown == null) {
            val left = (chrome + VIEWER_METER + VIEWER_CLIP_EDGE).filter { placed(it) != null }
            return "closed, yet $left stay".takeIf { left.isNotEmpty() }
        }
        if (placed(VIEWER_CLOSE) == null) return "controls hidden on a post that is not zoomed".takeIf { !shown.zoom.zoomed }
        val missing = chrome.filter { placed(it) == null }
        if (missing.isNotEmpty()) return "open without $missing"
        val at = items.indexOfFirst { it.id == shown.shown?.id }
        if (at < 0) return "no post shown"
        val dots = placed(VIEWER_DOTS)!!
        val number = dots.config[SemanticsProperties.StateDescription]
        if (number != "${at + 1} / $POSTS") return "post ${items[at].id} shown, the row says $number"
        val row = dots.boundsInRoot
        val figure = placed(VIEWER_FIGURE)!!
        val on = figure.boundsInRoot.center
        val film = placed(VIEWER_METER)?.boundsInRoot
        val edge = placed(VIEWER_CLIP_EDGE)
        if (items[at] !is SeriesItem.Reel) {
            val text = figure.config.getOrElse(SemanticsProperties.Text) { emptyList() }.joinToString("")
            val stands = Offset(row.left + previewCentre(at, row.width), row.bottom - FIGURE_ABOVE_FOOT)
            return when {
                film != null || edge != null -> "a photo with a film $film or a sound button ${edge?.boundsInRoot}"
                text != "${at + 1}" -> "the figure says $text on post ${at + 1}"
                (on - stands).getDistance() > SLACK -> "the figure stands at $on, its place under photo ${at + 1} is $stands"
                else -> null
            }
        }
        return when {
            film == null || edge == null -> "a clip with film $film and sound button $edge"
            abs(on.y - row.center.y) > SLACK -> "the figure is at y ${on.y}, the middle of the film is ${row.center.y}"
            on.x < film.left || on.x > film.right -> "the figure is at x ${on.x}, outside the film $film"
            else -> null
        }
    }

    private fun previewCentre(at: Int, room: Float): Float {
        val whole = (POSTS - 1) * (SLIM + GAP) + WIDE
        val centre = at * (SLIM + GAP) + WIDE / 2
        val shift = if (whole <= room) (room - whole) / 2 else (room / 2 - centre).coerceIn(room - whole, 0f)
        return centre + shift
    }

    private fun ComposeUiTest.placed(tag: String): SemanticsNode? =
        onAllNodesWithTag(tag, useUnmergedTree = false).fetchSemanticsNodes().firstOrNull { it.layoutInfo.isPlaced }

    private companion object {
        const val SEED = 20261230
        const val TOUCHES = 50
        const val POSTS = 9
        const val CLIP_EVERY = 3
        const val OPENS_MS = 3000L
        const val CALM_FRAMES = 12
        const val CATCH_ONE_IN = 5
        const val CAUGHT_FRAMES = 6
        const val CANCEL_ONE_IN = 6
        const val REACH = 160f
        const val SWIPE_LEAST = 30f
        const val SWIPE_STEPS = 5
        const val PULL_STEPS = 8
        const val HOLD_STEPS = 6
        const val SHORT_PULL = 30f
        const val FAR_PULL = 320f
        const val SLIM = 44f
        const val WIDE = 68f
        const val GAP = 4f
        const val FIGURE_ABOVE_FOOT = 4f
        const val SLACK = 1.5f
        val MediaArea = Rect(30f, 110f, 330f, 430f)
        const val SCRUB = "scrub of the row"
        const val PREVIEW = "tap on a preview"
        const val FIGURE = "tap on the figure"
        const val DRAG_FIGURE = "drag of the figure"
        const val FILM_TAP = "tap on the film"
        const val DRAG_FILM = "drag of the film"
        const val SWIPE = "swipe of the media"
        const val MEDIA = "any touch of the media"
        const val PULL_SHORT = "short pull down"
        const val PULL_FAR = "far pull down"
        val Kinds = listOf(SCRUB, PREVIEW, FIGURE, DRAG_FIGURE, FILM_TAP, DRAG_FILM, SWIPE, MEDIA, PULL_SHORT, PULL_FAR)
    }
}
