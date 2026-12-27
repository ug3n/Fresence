@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.tile

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.Density
import app.fresence.card.grid.CARD_RESIZE_MS
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.editor.collapsed
import app.fresence.ui.editor.height
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.uikit.TapRule
import app.fresence.uikit.chaos
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlinx.coroutines.CoroutineScope
import kotlin.random.nextInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val TILE_SEED = 20261125
private const val TILE_TOUCHES = 100
private const val TILE_SLOW_FACTOR = 6
private const val TILE_MAX_PAUSE_FRAMES = 20
private const val TILE_TAP_FRAMES = 40
private const val TILE_SETTLE_ONE_IN = 2
private const val TILE_FACE_FROM = 0.3f
private const val TILE_FACE_TO = 0.7f
private const val TILE_LOAD_MS = 10_000L
private const val TILE_REACH = 40f
private const val PHOTO = "Photo"
private const val CLOSE = "Close"
private const val PEEK_HOLD_MS = 1100L
private const val PHONE_TAP_MS = 100L
private const val EXIT_FULL = "Exit full screen"
private val REOPEN_FRAMES = listOf(1, 4, 16)
private const val POSTS_PILL = "Photo and clip"
private const val PAPER_AREA = "sticker-area"
private const val PAPER_CORNER = 8f

@OptIn(ExperimentalTestApi::class)
class TileInOpenCardChaosTest : MainClockTest() {
    private val now = Instant.parse("2026-10-06T12:00:00Z")
    private val window = Size(720f, 1560f)
    private lateinit var owner: String

    private fun runBare(testTimeout: Duration = 60.seconds, block: ComposeUiTest.() -> Unit) = runSkikoOnMainClock(window, testTimeout = testTimeout) {
        block()
    }

    private fun ComposeUiTest.showExpandedCard() {
        val clock = DemoClock(now)
        val base = sampleModel(now)
        val room = base.rooms.first { room -> room.members.any { it.account == Sample.nora } }
        val nora = room.members.first { it.account == Sample.nora }
        owner = base.cards.getValue(room.id).getValue(nora.account).card.name
        val model = base.copy(
            rooms = listOf(room.copy(members = listOf(nora))),
            cards = mapOf(room.id to mapOf(nora.account to base.cards.getValue(room.id).getValue(nora.account))),
        )
        val agent = SampleAgent(clock, model)
        val cards = CardAmbient(FakeClipDecoder(playhead = 20.seconds, length = 60.seconds, mutedShows = true))
        lateinit var actions: CoroutineScope
        setContent {
            actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            CompositionLocalProvider(*LocalCardAmbient providesWithMedia cards, LocalDensity provides Density(1.75f)) {
                TestShell(state, BarePlatform(), actions, computer = false, clock = clock)
            }
        }
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)
        waitForIdle()
        onAllNodesWithText(owner).onLast().performScrollTo().performClick()
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)
        waitForIdle()
        waitUntil(timeoutMillis = TILE_LOAD_MS) {
            mainClock.advanceTimeByFrame()
            shown(PHOTO)
        }
    }

    private fun ComposeUiTest.shown(description: String) = onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.cardOpen() = if (shown(PHOTO) || shown(CLOSE) || shown(EXIT_FULL)) "open" else "closed"

    private fun ComposeUiTest.rest() {
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)
        waitForIdle()
    }

    private fun ComposeUiTest.paperOpen() = onAllNodesWithTag(PAPER_AREA).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.closePaper() {
        phoneTap(onNodeWithTag(PAPER_AREA).fetchSemanticsNode().boundsInRoot.topLeft + Offset(PAPER_CORNER, PAPER_CORNER))
        rest()
        assertFalse(paperOpen(), "a tap beside the sticker paper left it open")
    }

    private fun ComposeUiTest.layerAt(point: Offset): String {
        if (paperOpen()) return "sticker paper"
        val hit = onAllNodes(
            SemanticsMatcher("clickable at $point") { it.config.getOrNull(SemanticsActions.OnClick) != null && it.boundsInRoot.contains(point) },
        ).fetchSemanticsNodes().lastOrNull() ?: return "card"
        return when (hit.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()) {
            PHOTO -> "photo tile"
            CLOSE -> "close button"
            else -> if (hit.boundsInRoot.width >= window.width) "viewer" else "card"
        }
    }

    private fun ComposeUiTest.holdOnThePhoto(secondFinger: Boolean) {
        val tile = onNodeWithContentDescription(PHOTO)
        tile.performTouchInput {
            down(0, center)
            advanceEventTime(PEEK_HOLD_MS / 2)
            if (secondFinger) {
                down(1, Offset(width * 0.9f, height * 0.1f))
                advanceEventTime(PHONE_TAP_MS)
                up(1)
            }
            advanceEventTime(PEEK_HOLD_MS / 2)
            up(0)
        }
        rest()
        val centre = onNodeWithContentDescription(PHOTO).fetchSemanticsNode().boundsInRoot.center
        val layer = layerAt(centre)
        assertTrue(
            layer == "photo tile" || layer == "viewer" || layer == "sticker paper",
            "after a hold of ${PEEK_HOLD_MS}ms ${if (secondFinger) "with a second finger tapping" else ""} the top layer over the tile is $layer, not the tile, its viewer or the sticker paper",
        )
        assertEquals("open", cardOpen())
    }

    @Test
    fun aHoldOnAPhotoTileLeavesTheTileItsViewerOrTheStickerPaperOnTopAtRestAlsoWithASecondFingerTapping() = runBare {
        showExpandedCard()
        holdOnThePhoto(secondFinger = false)
        if (paperOpen()) closePaper()
        if (shown(CLOSE)) {
            closeViewer()
            rest()
        }
        holdOnThePhoto(secondFinger = true)
    }

    private fun ComposeUiTest.phoneTap(at: Offset) = onRoot().performTouchInput {
        down(at)
        advanceEventTime(PHONE_TAP_MS)
        up()
    }

    private fun ComposeUiTest.closeViewer() {
        phoneTap(onNodeWithTag(VIEWER_CLOSE).fetchSemanticsNode().boundsInRoot.center)
    }

    @Test
    fun aTapOnAPhotoTileSoonAfterTheViewerClosesLeavesTheCardOpen() {
        val closedAfter = REOPEN_FRAMES.filter { frames ->
            var collapsed = false
            runBare {
                showExpandedCard()
                mainClock.autoAdvance = false
                val photo = onNodeWithContentDescription(PHOTO).fetchSemanticsNode().boundsInRoot
                phoneTap(photo.center)
                rest()
                assertTrue(shown(CLOSE), "the photo opened no viewer")
                closeViewer()
                repeat(frames) { mainClock.advanceTimeByFrame() }
                phoneTap(Offset(photo.center.x, photo.top + photo.height * TILE_FACE_TO))
                rest()
                collapsed = onAllNodesWithText(POSTS_PILL).fetchSemanticsNodes().isNotEmpty()
            }
            collapsed
        }
        assertEquals(emptyList(), closedAfter, "frames between the viewer close and a tap on the photo that closed the card")
    }

    @Test
    fun twitchyTapsOnATileInsideAnOpenCardOpenAndMinimiseItAndNeverCloseTheCard() = runBare(testTimeout = twitchyTimeout(TILE_TOUCHES * TILE_SLOW_FACTOR)) {
        val touches = twitchyTouches(TILE_TOUCHES)
        showExpandedCard()
        mainClock.autoAdvance = false
        val kinds = listOf("tap on the tile face", "tap on close", "drag on the tile")
        val run = chaos(
            TILE_SEED,
            touches,
            kinds,
            restore = {
                var restored = false
                if (paperOpen()) {
                    closePaper()
                    restored = true
                }
                if (shown(EXIT_FULL)) {
                    onNodeWithContentDescription(EXIT_FULL).performClick()
                    rest()
                    restored = true
                }
                if (shown(PHOTO) && !shown(CLOSE) && layerAt(onNodeWithContentDescription(PHOTO).fetchSemanticsNode().boundsInRoot.center) == "viewer") {
                    onRoot().performTouchInput { swipeDown() }
                    rest()
                    restored = true
                }
                if (cardOpen() == "closed") {
                    onAllNodesWithText(owner).onLast().performScrollTo().performClick()
                    rest()
                    restored = true
                }
                restored
            },
        ) {
            fun tapClose(): Boolean {
                if (!shown(CLOSE)) return false
                val bounds = onNodeWithContentDescription(CLOSE).fetchSemanticsNode().boundsInRoot
                tap(onRoot(), bounds.center, TapRule.keeps("close button", { layerAt(bounds.center) }, { cardOpen() }, frames = TILE_TAP_FRAMES))
                played("tap on close")
                return true
            }
            var strict: Boolean
            val tileOnTop =
                shown(PHOTO) && !shown(CLOSE) && layerAt(onNodeWithContentDescription(PHOTO).fetchSemanticsNode().boundsInRoot.center) == "photo tile"
            if (random.nextInt(0 until 3) < 2 && tileOnTop) {
                val bounds = onNodeWithContentDescription(PHOTO).fetchSemanticsNode().boundsInRoot
                val face = Rect(
                    bounds.left + bounds.width * TILE_FACE_FROM,
                    bounds.top + bounds.height * TILE_FACE_FROM,
                    bounds.left + bounds.width * TILE_FACE_TO,
                    bounds.top + bounds.height * TILE_FACE_TO,
                )
                val touch =
                    twitchTap(onRoot(), TILE_REACH, face, TapRule.keeps("photo tile", { layerAt(bounds.center) }, { cardOpen() }, frames = TILE_TAP_FRAMES))
                played(if (touch.tapped) "tap on the tile face" else "drag on the tile")
                strict = touch.tapped
            } else {
                strict = tapClose()
            }
            pause(TILE_MAX_PAUSE_FRAMES)
            val settled = random.nextInt(TILE_SETTLE_ONE_IN) == 0
            if (settled) {
                rest()
                if (strict) assertEquals("open", cardOpen(), "${what()}: a tap inside the card closed it")
            }
            settled
        }
        rest()
        assertEquals("open", cardOpen(), "the card closed (seed ${run.seed})")
    }
}
