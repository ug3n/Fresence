package app.fresence.card.media

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import app.fresence.card.tile.PhoneWindow
import app.fresence.uikit.chaos
import app.fresence.uikit.position
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class MediaStagePageChaosTest : MediaStageRig() {
    @Test
    fun twitchyPageSwipesKeepDotsAndBottomControlsOnTheirPageAndStillDragClosed() {
        val touches = twitchyTouches(120)
        runSkikoComposeUiTest(PhoneWindow, testTimeout = twitchyTimeout(touches)) { twitchyViewer(touches, 20261126) }
    }

    @Test
    fun twitchyTouchesOnTheStripNeverJumpItAndLeaveItOnThePageOfTheViewer() {
        val touches = twitchyTouches(60)
        runSkikoComposeUiTest(PhoneWindow, testTimeout = twitchyTimeout(touches)) { twitchyStrip(touches) }
    }

    private fun ComposeUiTest.twitchyStrip(touches: Int) {
        openSeries()
        reopen()
        val pager = checkNotNull(checkNotNull(screen).opened.first().screenPager)
        val strip = onNodeWithTag(VIEWER_DOTS)

        fun widths() = PhotoColors.indices.map { at ->
            onAllNodesWithTag(viewerThumbTag("photo_$at"), useUnmergedTree = true).fetchSemanticsNodes().single().boundsInRoot.width
        }
        chaos(STRIP_SEED, touches, listOf(TURNED), cancels = true) {
            val before = pager.currentPage
            var last = widths()

            fun step() {
                val now = widths()
                val steps = now.zip(last) { to, from -> abs(to - from) }
                assertTrue(steps.all { it <= WIDTH_STEP }, "${what()}: the thumbs went from $last to $now in a frame")
                last = now
            }
            twitch(strip, PhoneWindow.width * REACH, each = ::step)
            val rested = wait(MAX_WAIT_FRAMES * 2) { step() }.let { !pager.isScrollInProgress && widths().count { it == THUMB_WIDE } == 1 }
            if (rested) {
                assertEquals(pager.position, widths().indexOf(THUMB_WIDE).toFloat(), "${what()}: the strip and the viewer rest on other posts")
            }
            if (pager.currentPage != before) played(TURNED)
            rested
        }
    }

    private companion object {
        const val STRIP_SEED = 20261227
        const val TURNED = "turned"
        const val WIDTH_STEP = 20f
        const val THUMB_WIDE = 60f
    }
}
