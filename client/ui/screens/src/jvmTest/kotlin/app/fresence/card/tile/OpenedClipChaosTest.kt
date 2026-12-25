package app.fresence.card.tile

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CARD_RESIZE_MS
import app.fresence.card.grid.CardGrid
import app.fresence.card.media.CLIP_GLYPH_TAG
import app.fresence.media.FakeClipEngine
import app.fresence.ui.app.TileTime
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class OpenedClipChaosTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")
    private val engine = FakeClipEngine(length = CLIP_LENGTH)

    @Test
    fun twitchyTapsSeeksAndScrollsLeaveTheClipPlayingPausedEndedOrInTheMiniNeverTwo() =
        runSkikoComposeUiTest(PhoneWindow, testTimeout = twitchyTimeout(twitchyTouches(TOUCHES))) {
            val seed = twitchySeed(SEED)
            val random = Random(seed)
            show(listOf(reel("a", 2, start), reel("b", 1, start)))
            openTile()
            play(1.seconds)
            repeat(twitchyTouches(TOUCHES)) { touch ->
                val gesture = twitch(onRoot(), random, PhoneWindow.width * 0.5f)
                play(FRAME * random.nextInt(1, SETTLE_FRAMES))
                val what = "touch $touch of seed $seed, ${gesture.text}"
                play(RESTING)
                assertNoTwoPlayers(what)
                if (!viewerOpen()) {
                    openTile()
                    return@repeat
                }
                assertRestingClipIsPlayingPausedOrEnded(what)
            }
        }

    private val engineState get() = listOf(A, B).joinToString { "$it pos=${engine.position(it)} vol=${engine.volume(it)} run=${engine.running(it)}" }

    private fun assertNoTwoPlayers(what: String) {
        listOf(A, B).forEach { file ->
            assertTrue(engine.running(file) <= 1, "${engine.running(file)} players of $file after $what")
        }
    }

    private fun ComposeUiTest.assertRestingClipIsPlayingPausedOrEnded(what: String) {
        val file = listOf(A, B).firstOrNull { engine.position(it) != null } ?: return
        val before = engine.position(file)!!
        val heard = engine.volume(file) > 0f
        val marked = glyphShown()
        play(WAIT)
        val after = engine.position(file)!!
        assertTrue(heard || marked, "$file neither plays nor shows a glyph at rest after $what; $engineState")
        if (!heard) assertTrue(after == before, "$file at $before moved to $after while not playing after $what")
        if (heard) assertTrue(after > before, "$file at $before stood while heard after $what")
    }

    private fun ComposeUiTest.viewerOpen() = onAllNodesWithContentDescription(CLOSE).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.glyphShown() = onAllNodesWithTag(CLIP_GLYPH_TAG, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.show(items: List<SeriesItem>) {
        val clips = items.filterIsInstance<SeriesItem.Reel>()
        val state = elements { clips.lastOrNull()?.let { clip(it.clip) } }
        val series = TileSeries(items, emptySet(), onShare = {})
        val cards = CardAmbient(engine)
        mainClock.autoAdvance = false
        setContent {
            TileTime(start, *LocalCardAmbient providesWithMedia cards) {
                MaterialTheme {
                    WithFullScreen(on = true) {
                        CardGrid(OneTile.views(state), GridKind.DETAIL, null, clips.lastOrNull()?.file, series = series)
                    }
                }
            }
        }
        play(CARD_RESIZE_MS.milliseconds * 2)
    }

    private fun ComposeUiTest.openTile() {
        onAllNodesWithContentDescription(CLIP_TILE)[0].performTouchInput { click(center) }
        play(CARD_RESIZE_MS.milliseconds * 4)
    }

    private fun ComposeUiTest.play(by: Duration) {
        repeat((by / FRAME).toInt().coerceAtLeast(1)) {
            engine.advance(FRAME)
            mainClock.advanceTimeBy(FRAME.inWholeMilliseconds)
            waitForIdle()
        }
    }

    private companion object {
        const val A = "a.mp4"
        const val B = "b.mp4"
        const val CLOSE = "Close"
        const val CLIP_TILE = "Clip"
        const val TOUCHES = 40
        const val SEED = 20261215
        const val SETTLE_FRAMES = 20
        val CLIP_LENGTH = 600.seconds
        val FRAME = 16.milliseconds
        val RESTING = 1.seconds
        val WAIT = 400.milliseconds
        val OneTile = listOf(tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 2, rows = 2)))
    }
}
