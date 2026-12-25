package app.fresence.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.pressSpring
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val FRAME = "press_frame"
private const val PAD_DP = 10
private const val SIDE_DP = 120f
private const val SETTLE_MS = 1500L

@OptIn(ExperimentalTestApi::class)
class PressSpringTest {
    private var composed = 0
    private var held by mutableStateOf(false)

    private fun androidx.compose.ui.test.ComposeUiTest.card(read: (() -> Boolean)?) = setContent {
        MaterialTheme {
            SideEffect { composed++ }
            val source = remember { MutableInteractionSource() }
            val press = if (read != null) Modifier.pressSpring(source, held = read) else Modifier.pressSpring(source, held = held)
            Box(Modifier.testTag(FRAME).background(Color.White).padding(PAD_DP.dp)) { Box(Modifier.size(SIDE_DP.dp).then(press).background(Color.Red)) }
        }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.cardWidth(): Float {
        val pixels = onNodeWithTag(FRAME).captureToImage().toPixelMap()
        val row = pixels.height / 2
        return (0 until pixels.width).count { pixels[it, row] == Color.Red } / density.density
    }

    @Test
    fun aHeldCardSinksByItsInsetAndReturnsWhenReleased() = runComposeUiTest {
        card { held }
        waitForIdle()
        assertEquals(SIDE_DP, cardWidth(), 1f)
        held = true
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(SIDE_DP - 6f, cardWidth(), 1f)
        held = false
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(SIDE_DP, cardWidth(), 1f)
    }

    @Test
    fun aPressOnASourceThatIsSwappedForAnotherBeforeItsReleaseLeavesTheCardUnsunk() = runComposeUiTest {
        val first = MutableInteractionSource()
        var source by mutableStateOf(first)
        setContent {
            MaterialTheme {
                Box(Modifier.testTag(FRAME).background(Color.White).padding(PAD_DP.dp)) {
                    Box(Modifier.size(SIDE_DP.dp).pressSpring(source).background(Color.Red))
                }
            }
        }
        waitForIdle()
        check(first.tryEmit(PressInteraction.Press(Offset.Zero)))
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(SIDE_DP - 6f, cardWidth(), 1f)
        source = MutableInteractionSource()
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(SIDE_DP, cardWidth(), 1f, "a press seen on the old source keeps the card sunk")
    }

    @Test
    fun aCardThatStartsHeldIsAlreadySunk() = runComposeUiTest {
        held = true
        card { held }
        waitForIdle()
        assertEquals(SIDE_DP - 6f, cardWidth(), 1f)
    }

    @Test
    fun readingHeldThroughALambdaRecomposesNothing() = runComposeUiTest {
        card { held }
        waitForIdle()
        val before = composed
        held = true
        mainClock.advanceTimeBy(SETTLE_MS)
        held = false
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(before, composed, "the card's composition ran when held changed")
    }

    @Test
    fun aBooleanHeldStillWorksAndRecomposesItsCaller() = runComposeUiTest {
        card(null)
        waitForIdle()
        val before = composed
        held = true
        mainClock.advanceTimeBy(SETTLE_MS)
        assertTrue(composed > before, "the control did not recompose")
        assertEquals(SIDE_DP - 6f, cardWidth(), 1f)
    }
}
