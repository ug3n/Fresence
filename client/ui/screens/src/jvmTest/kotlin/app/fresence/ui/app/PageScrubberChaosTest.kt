package app.fresence.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import app.fresence.uikit.PAGE_DOTS_MAX
import app.fresence.uikit.PageScrubber
import app.fresence.uikit.RestCheck
import app.fresence.uikit.chaos
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SCRUBBER = "scrubber"
private const val PAGES = PAGE_DOTS_MAX + 5
private const val SCRUBBER_SEED = 20261215
private const val SCRUBBER_TOUCHES = 150
private const val SCRUBBER_REACH = 120f
private const val SCRUBBER_WAIT_FRAMES = 12

@OptIn(ExperimentalTestApi::class)
class PageScrubberChaosTest {
    @Test
    fun twitchyTouchesOnTheScrubberSelectOnlyOnATapAndLeaveNoBubbleAtRest() {
        val touches = twitchyTouches(SCRUBBER_TOUCHES)
        runComposeUiTest(testTimeout = twitchyTimeout(touches)) { scrub(touches) }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.scrub(touches: Int) {
        mainClock.autoAdvance = false
        val selects = mutableListOf<Int>()
        val scrubs = mutableListOf<Int>()
        setContent {
            MaterialTheme {
                Box { PageScrubber(PAGES, { 3f }, { "Page $it" }, { selects += it }, { scrubs += it }, Modifier.testTag(SCRUBBER)) }
            }
        }
        mainClock.advanceTimeBy(100)
        fun bubbles() = onAllNodesWithText("/ $PAGES", substring = true).fetchSemanticsNodes(atLeastOneRootRequired = false).size
        val kinds = listOf("tapped", "cancelled", "doubled", "dragged")
        val bubble = RestCheck("scrub bubble") { bubbles().takeIf { it > 0 }?.let { "$it shown" } }
        val run = chaos(SCRUBBER_SEED, touches, kinds, cancels = true, minPlayed = 0, rest = listOf(bubble)) {
            val selected = selects.size
            val touch = twitch(onNodeWithTag(SCRUBBER), SCRUBBER_REACH)
            repeat(2) { frame() }
            val kind = when {
                touch.cancelled -> "cancelled"
                touch.doubled -> "doubled"
                touch.tapped -> "tapped"
                else -> "dragged"
            }
            played(kind)
            if (touch.tapShaped && (touch.cancelled || touch.doubled)) assertEquals(selected, selects.size, "${what()}: a $kind tap selects a page")
            if (touch.tapped) assertEquals(selected + 1, selects.size, "${what()}: a tap selects once")
            assertTrue((selects + scrubs).all { it in 0 until PAGES }, "${what()}: a page outside the series: $selects $scrubs")
            wait(SCRUBBER_WAIT_FRAMES)
            true
        }
        assertTrue(run.count("tapped") > 0 && run.count("cancelled") > 0, "the run played taps and cancels")
    }
}
