package app.fresence.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.Tooltip
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class TooltipTest {
    @Test
    fun hoveringTheBackButtonNamesIt() = runComposeUiTest {
        setContent { MaterialTheme { FresenceTopBar(onBack = {}) { Text("Title") } } }
        onAllNodesWithText("Back").assertCountEquals(0)
        onNodeWithContentDescription("Back").performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(HOVER_WAIT_MS)
        waitForIdle()
        onAllNodesWithText("Back").assertCountEquals(1)
    }

    @Test
    fun passingOverTheBackButtonShowsNoTooltip() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent { MaterialTheme { FresenceTopBar(onBack = {}) { Text("Title") } } }
        onNodeWithContentDescription("Back").performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(PASS_OVER_MS)
        onAllNodesWithText("Back").assertCountEquals(0)
    }

    @Test
    fun leavingTheBackButtonHidesTheTooltip() = runComposeUiTest {
        setContent { MaterialTheme { FresenceTopBar(onBack = {}) { Text("Title") } } }
        onNodeWithContentDescription("Back").performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(HOVER_WAIT_MS)
        waitForIdle()
        onNodeWithContentDescription("Back").performMouseInput { exit() }
        mainClock.advanceTimeBy(HOVER_WAIT_MS)
        waitForIdle()
        onAllNodesWithText("Back").assertCountEquals(0)
    }

    @Test
    fun theAnchorKeepsItsAlignmentInTheParent() = runComposeUiTest {
        setContent {
            MaterialTheme {
                Box(Modifier.size(PARENT_SIDE)) {
                    Tooltip("Sound", Modifier.align(Alignment.CenterEnd)) { Box(Modifier.size(ANCHOR_SIDE).semantics { contentDescription = "Sound" }) }
                }
            }
        }
        onNodeWithContentDescription("Sound").assertLeftPositionInRootIsEqualTo(PARENT_SIDE - ANCHOR_SIDE)
    }
}

private val PARENT_SIDE = 200.dp
private val ANCHOR_SIDE = 40.dp

private const val HOVER_WAIT_MS = 2000L
private const val PASS_OVER_MS = 600L
