@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.fitsIn
import app.fresence.card.geometry.overlaps
import app.fresence.card.tile.gridPlace
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

private const val TOUCHES = 120
private const val SEED = 20261215
private const val REACH = 900f
private const val BACKGROUND_INSET = 8f

@OptIn(ExperimentalTestApi::class)
class EditorCatalogChaosTest : EditorCatalogScenes() {
    @Test
    fun twitchyTouchesOnACatalogTileAddAtMostOneTileEachAndNeverLeaveOneLifted() {
        val touches = twitchyTouches(TOUCHES)
        runSkikoOnMainClock(Size(WIDE_WIDTH.toFloat(), WIDE_HEIGHT.toFloat()), testTimeout = twitchyTimeout(touches)) { twitchyCatalog(touches) }
    }

    @OptIn(ExperimentalTestApi::class)
    private fun ComposeUiTest.twitchyCatalog(touches: Int) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        showEditor(agent)
        mainClock.advanceTimeBy(HOVER_MS)
        val random = Random(twitchySeed(SEED))
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val background = Offset(BACKGROUND_INSET, root.height - BACKGROUND_INSET)
        var count = 0
        var dropped = 0
        repeat(touches) { touch ->
            onRoot().performTouchInput { click(background) }
            settle()
            assertTrue(galleryShown(), "touch $touch: the gallery did not come back after a click beside the card")
            val thumb = dateThumb()
            val origin = Rect(thumb - Offset(ORIGIN_HALF, ORIGIN_HALF / 2), thumb + Offset(ORIGIN_HALF, ORIGIN_HALF / 2))
            val played = twitch(onRoot(), random, REACH, origin, cancels = true)
            settle(saved = agent)
            val what = "touch $touch (${played.text})"
            assertTrue(onAllNodes(hasTestTag(LIFTED_TILE_TAG)).fetchSemanticsNodes().isEmpty(), "$what: a lifted tile is still drawn at rest")
            val saved = agent.layout()
            val tiles = saved.row.size + saved.detail.size
            assertTrue(tiles - count in 0..1, "$what: the card went from $count to $tiles tiles")
            if (tiles > count && !played.tapped) dropped++
            count = tiles
            for (kind in GridKind.entries) {
                val list = if (kind == GridKind.ROW) saved.row else saved.detail
                list.forEachIndexed { i, a ->
                    assertTrue(a.gridPlace.fitsIn(kind), "$what: a tile at ${a.gridPlace} is outside the $kind grid")
                    list.drop(i + 1).forEach { b ->
                        assertTrue(!a.gridPlace.overlaps(b.gridPlace), "$what: tiles at ${a.gridPlace} and ${b.gridPlace} share a cell in the $kind grid")
                    }
                }
            }
        }
        assertTrue(dropped >= MIN_DROPPED, "no touch dragged a tile onto the card, the run did not reach the drop: $count tiles")
    }
}
