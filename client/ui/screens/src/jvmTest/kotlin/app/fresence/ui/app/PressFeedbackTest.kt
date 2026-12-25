package app.fresence.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsItem
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.FilledTonalIconButton
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.PressSurface
import app.fresence.uikit.buttonHalo
import app.fresence.uikit.captureToImage
import app.fresence.uikit.keepSheetOpenOnOverscroll
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.FresenceTheme
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3ExpressiveApi::class)
class PressFeedbackTest {
    private val backdrop = Color.White

    private fun ComposeUiTest.haloButton() = setContent {
        MaterialTheme {
            Box(Modifier.testTag("frame").background(backdrop).padding(HALO_ROOM)) {
                val source = remember { MutableInteractionSource() }
                FilledTonalIconButton(
                    onClick = {},
                    modifier = Modifier.testTag("button").buttonHalo(source),
                    shapes = IconButtonDefaults.shapes(),
                    interactionSource = source,
                ) { Text("+") }
            }
        }
    }

    private fun ComposeUiTest.haloPixel(): Color {
        val pixels = onNodeWithTag("frame").captureToImage().toPixelMap()
        val aboveTheButton = onNodeWithTag("button").getBoundsInRoot().top - HALO_PROBE_GAP
        return pixels[pixels.width / 2, with(density) { aboveTheButton.roundToPx() }]
    }

    @Test
    fun pressingAButtonDrawsNoCircleAroundIt() = runComposeUiTest {
        haloButton()
        onNodeWithTag("button").performTouchInput { down(center) }
        mainClock.advanceTimeBy(HALO_SETTLE_MS)
        assertEquals(backdrop, haloPixel())
    }

    @Test
    fun hoveringAButtonStillDrawsTheCircle() = runComposeUiTest {
        haloButton()
        onNodeWithTag("button").performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(HALO_SETTLE_MS)
        assertNotEquals(backdrop, haloPixel())
    }

    private fun ComposeUiTest.wide(content: @Composable (Modifier) -> Unit) = setContent {
        FresenceTheme(null) {
            Box(Modifier.testTag("frame").background(backdrop).focusProperties { onEnter = { cancelFocusChange() } }.focusGroup()) {
                content(Modifier.testTag("button").width(WIDE_BUTTON))
            }
        }
    }

    private fun ComposeUiTest.highlightAcross(): List<Color> {
        val pixels = onNodeWithTag("button").captureToImage().toPixelMap()
        return PROBES.map { pixels[(pixels.width * it).toInt(), PROBE_ROW] }
    }

    @Test
    fun pressingAWidePillHighlightsItsWholeShapeNotAPartialBlob() = runComposeUiTest {
        wide { modifier ->
            PressSurface({}, CircleShape, MaterialTheme.colorScheme.surfaceContainerHighest, modifier) { Text("Delete photo", Modifier.padding(PILL_PADDING)) }
        }
        pressedHighlightCoversTheWholeShape()
    }

    @Test
    fun pressingASettingsRowHighlightsItsWholeShapeNotAPartialBlob() = runComposeUiTest {
        wide { modifier ->
            Box(modifier) { SettingsItem(GroupPosition.SINGLE, "delete", IconTone.ERROR, "Delete photo", "Gone for everyone", onClick = {}) }
        }
        pressedHighlightCoversTheWholeShape()
    }

    private fun ComposeUiTest.pressedHighlightCoversTheWholeShape() {
        mainClock.autoAdvance = false
        val atRest = highlightAcross()
        onNodeWithTag("button").performTouchInput { down(center) }
        repeat(PRESS_SAMPLES) {
            mainClock.advanceTimeBy(PRESS_STEP_MS)
            val pressed = highlightAcross()
            assertEquals(1, pressed.toSet().size, "the highlight is a partial blob at ${(it + 1) * PRESS_STEP_MS} ms: $pressed")
        }
        assertNotEquals(atRest, highlightAcross())
    }

    @Test
    fun pressingAMorphingTonalButtonShowsAnEvenLayerOverTheWholeShapeNotAPartialBlob() = runComposeUiTest {
        setContent {
            FresenceTheme(null) {
                Box(Modifier.background(backdrop).padding(HALO_ROOM)) {
                    FilledTonalButton(onClick = {}, shapes = ButtonDefaults.shapes(), modifier = Modifier.testTag("button").width(WIDE_BUTTON)) {
                        Box(Modifier.height(TALL_CONTENT))
                    }
                }
            }
        }
        mainClock.autoAdvance = false
        val atRest = acrossTheShape()
        onNodeWithTag("button").performTouchInput { down(center) }
        mainClock.advanceTimeBy(MID_PRESS_MS)
        val shifts = atRest.zip(acrossTheShape()) { rest, pressed -> rest.distanceTo(pressed) }
        assertTrue(shifts.min() > MIN_LAYER_SHIFT, "a probe inside the shape did not change mid-press: $shifts")
        assertTrue(shifts.min() > shifts.max() * EVEN_LAYER_RATIO, "the pressed layer is uneven across the shape: $shifts")
    }

    private fun ComposeUiTest.acrossTheShape(): List<Color> {
        val pixels = onNodeWithTag("button").captureToImage().toPixelMap()
        val h = pixels.height.toFloat()
        val w = pixels.width.toFloat()
        val points = listOf(
            w / 2 to h / 2,
            h / 2 to h * 0.2f,
            h / 2 to h * 0.8f,
            w - h / 2 to h * 0.2f,
            w - h / 2 to h * 0.8f,
            h * 0.15f to h / 2,
            w - h * 0.15f to h / 2,
        )
        return points.map { (x, y) -> pixels[x.toInt(), y.toInt()] }
    }

    private fun Color.distanceTo(other: Color): Float = abs(red - other.red) + abs(green - other.green) + abs(blue - other.blue)

    @Test
    fun draggingPastTheTopOfASheetListDoesNotCloseTheSheet() = runComposeUiTest {
        var closed by mutableStateOf(false)
        setContent {
            MaterialTheme {
                WithRunner {
                    FresenceSheet(onDismiss = { closed = true }) {
                        Column(Modifier.keepSheetOpenOnOverscroll().verticalScroll(rememberScrollState()).testTag("list")) {
                            Text("Top", Modifier.fillMaxWidth())
                            Box(Modifier.height(SHEET_LIST_HEIGHT))
                        }
                    }
                }
            }
        }
        onNodeWithText("Top").assertExists()
        onNodeWithTag("list").performTouchInput { repeat(SHEET_SWIPES) { swipeDown() } }
        waitForIdle()
        assertEquals(false, closed)
    }

    private companion object {
        val HALO_ROOM = 24.dp
        val HALO_PROBE_GAP = 3.dp
        const val HALO_SETTLE_MS = 400L
        val WIDE_BUTTON = 320.dp
        val PROBES = listOf(0.1f, 0.2f, 0.3f, 0.7f, 0.8f, 0.9f)
        const val PROBE_ROW = 4
        val PILL_PADDING = 12.dp
        const val PRESS_STEP_MS = 24L
        const val PRESS_SAMPLES = 4
        val TALL_CONTENT = 48.dp
        const val MID_PRESS_MS = 48L
        const val MIN_LAYER_SHIFT = 0.02f
        const val EVEN_LAYER_RATIO = 0.9f
        val SHEET_LIST_HEIGHT = 800.dp
        const val SHEET_SWIPES = 3
    }
}
