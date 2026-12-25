package app.fresence.ui.editor

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import app.fresence.card.tile.source
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.onboarding.sample.sampleModel
import fresence.content.v1.TextValue
import fresence.content.v1.Value
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val Passed = Value(text = TextValue(text = "passed"))

@OptIn(ExperimentalTestApi::class)
class EditorPushedValuesTest : MainClockTest() {
    @Test
    fun aPushedNameIsOfferedWithNothingSelectedAndItsTileIsBoundToThisDevice() = screen(mapOf("build" to Passed)) { agent ->
        val offer = "$OFFER_TILE_TAG:build"
        val row = grids().row
        onRoot().performTouchInput { click(row.cellCenter(col = 1, row = 0, cols = 1, rows = 1)) }
        mainClock.autoAdvance = true
        onAllNodes(hasScrollToNodeAction()).let { it[it.fetchSemanticsNodes().lastIndex] }.performScrollToNode(hasText("From scripts"))
        onAllNodesWithTag(offer, useUnmergedTree = true).onFirst().performScrollTo()
        onAllNodesWithTag(offer, useUnmergedTree = true).onFirst().performClick()
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(SAVE_MS)

        val tile = (agent.layout().row + agent.layout().detail).single()
        assertEquals("set_build", tile.source)
        assertEquals("build", tile.label)
        assertEquals(agent.model.value.me?.device?.bytes, tile.measure?.ref?.device)
    }

    @Test
    fun aDeviceWithNoPushedValuesOffersNoScriptSource() = screen(emptyMap()) { _ ->
        assertTrue(onAllNodesWithTag("$OFFER_TILE_TAG:build", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    private fun screen(pushed: Map<String, Value>, check: ComposeUiTest.(SampleAgent) -> Unit) {
        val clock = DemoClock()
        val agent = SampleAgent(clock, sampleModel(clock.now()).copy(pushed = pushed))
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList()) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            check(agent)
        }
    }
}
