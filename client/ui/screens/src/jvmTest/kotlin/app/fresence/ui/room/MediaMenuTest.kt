package app.fresence.ui.room

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.ui.app.WithRunner
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class MediaMenuTest {
    private var open by mutableStateOf(false)
    private var dismissals = 0

    private fun ComposeUiTest.menu() {
        setContent {
            MaterialTheme {
                WithRunner {
                    Box(Modifier.fillMaxSize()) {
                        MediaMenuShell(open, fabTop = { 96.dp }, onDismiss = {
                            dismissals++
                            open = false
                        }) { Text("Gallery") }
                    }
                }
            }
        }
        mainClock.autoAdvance = false
    }

    private fun ComposeUiTest.pixels() = onRoot().captureToImage().toPixelMap().buffer

    @Test
    fun theBodyIsMountedBeforeTheGrowMoves() = runComposeUiTest {
        menu()
        val closed = pixels()
        runOnIdle { open = true }
        mainClock.advanceTimeByFrame()
        onNodeWithText("Gallery").assertExists()
        assertTrue(pixels().contentEquals(closed), "the first frame of the open already draws the menu or the scrim")
        mainClock.advanceTimeBy(800)
        assertFalse(pixels().contentEquals(closed))
    }

    @Test
    fun theBodyStaysMountedUntilTheCloseHasRun() = runComposeUiTest {
        menu()
        runOnIdle { open = true }
        mainClock.advanceTimeBy(800)
        runOnIdle { open = false }
        mainClock.advanceTimeBy(48)
        onNodeWithText("Gallery").assertExists()
        mainClock.advanceTimeBy(1500)
        onNodeWithText("Gallery").assertDoesNotExist()
    }

    @Test
    fun aTapOnTheScrimWhileItClosesDoesNotDismissAgain() = runComposeUiTest {
        menu()
        runOnIdle { open = true }
        mainClock.advanceTimeBy(800)
        runOnIdle { open = false }
        mainClock.advanceTimeBy(48)
        onRoot().performTouchInput { click(Offset(10f, 10f)) }
        mainClock.advanceTimeBy(48)
        assertEquals(0, dismissals)
    }

    @Test
    fun aTapOnPlainTextInsideTheMenuDoesNotStepBack() = runComposeUiTest {
        menu()
        runOnIdle { open = true }
        mainClock.advanceTimeBy(800)
        onNodeWithText("Gallery", useUnmergedTree = true).performTouchInput { click() }
        mainClock.advanceTimeBy(48)
        assertEquals(0, dismissals)
    }
}
