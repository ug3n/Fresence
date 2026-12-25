package app.fresence.uikit

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.theme.StateLayerIndication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private const val TAG = "target"
private val COLOR = Color(0xFF336699)

@OptIn(ExperimentalTestApi::class)
class PressableTest {
    private val source = MutableInteractionSource()
    private val seen = mutableListOf<Any>()
    private var clicks = 0

    private fun androidx.compose.ui.test.ComposeUiTest.show(enabled: Boolean = true, hover: Boolean = true, surface: Boolean = false) {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalIndication provides StateLayerIndication) {
                val target = Modifier.testTag(TAG).size(48.dp)
                if (surface) {
                    PressSurface({ clicks++ }, RectangleShape, COLOR, target, enabled, interactionSource = source, hover = hover) {}
                } else {
                    Pressable({ clicks++ }, target.background(COLOR), enabled, interactionSource = source, hover = hover) {}
                }
            }
            androidx.compose.runtime.LaunchedEffect(Unit) { source.interactions.collect { seen += it } }
        }
        mainClock.advanceTimeBy(100)
    }

    @Test
    fun aTouchClickCallsBackAndLeavesNoHover() = runSkikoComposeUiTest {
        show()
        onNodeWithTag(TAG).performTouchInput { click() }
        mainClock.advanceTimeBy(100)
        assertEquals(1, clicks)
        assertTrue(seen.any { it is PressInteraction.Press }, seen.toString())
        assertTrue(seen.none { it is HoverInteraction.Enter }, seen.toString())
    }

    @Test
    fun aDisabledPressableIgnoresTheClick() = runSkikoComposeUiTest {
        show(enabled = false)
        onNodeWithTag(TAG).performTouchInput { click() }
        mainClock.advanceTimeBy(100)
        assertEquals(0, clicks)
    }

    private fun androidx.compose.ui.test.ComposeUiTest.keepsItsColorUnderTheMouse(surface: Boolean) {
        show(hover = false, surface = surface)
        val rest = onNodeWithTag(TAG).captureToImage().toPixelMap()[10, 10]
        onNodeWithTag(TAG).performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(400)
        assertEquals(rest, onNodeWithTag(TAG).captureToImage().toPixelMap()[10, 10], "a hover = false control changed color under the mouse")
        onNodeWithTag(TAG).performMouseInput { press() }
        mainClock.advanceTimeBy(400)
        assertNotEquals(rest, onNodeWithTag(TAG).captureToImage().toPixelMap()[10, 10], "a hover = false control shows no press layer")
        onNodeWithTag(TAG).performMouseInput { release() }
        mainClock.advanceTimeBy(100)
        assertEquals(1, clicks)
    }

    @Test
    fun aPressableWithoutHoverKeepsItsColorUnderTheMouseAndStillShowsPress() = runSkikoComposeUiTest {
        keepsItsColorUnderTheMouse(surface = false)
    }

    @Test
    fun aPressSurfaceWithoutHoverKeepsItsColorUnderTheMouseAndStillShowsPress() = runSkikoComposeUiTest {
        keepsItsColorUnderTheMouse(surface = true)
    }

    @Test
    fun aMouseHoverDrawsTheStateLayerAndLeavingRemovesIt() = runSkikoComposeUiTest {
        show()
        val rest = onNodeWithTag(TAG).captureToImage().toPixelMap()[10, 10]
        onNodeWithTag(TAG).performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(400)
        assertTrue(seen.any { it is HoverInteraction.Enter }, seen.toString())
        assertNotEquals(rest, onNodeWithTag(TAG).captureToImage().toPixelMap()[10, 10], "no state layer under the mouse")
        onNodeWithTag(TAG).performMouseInput { moveTo(center + androidx.compose.ui.geometry.Offset(500f, 500f)) }
        mainClock.advanceTimeBy(400)
        assertEquals(rest, onNodeWithTag(TAG).captureToImage().toPixelMap()[10, 10], "the state layer stays after the mouse left")
    }
}
