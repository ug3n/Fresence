package app.fresence.uikit

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.theme.StateLayerIndication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

private const val TAG = "target"
private const val AWAY = 500f

@OptIn(ExperimentalTestApi::class)
class ButtonsHoverTest {
    private fun androidx.compose.ui.test.ComposeUiTest.mouseOver(control: @Composable (Modifier, Boolean) -> Unit) {
        mainClock.autoAdvance = false
        var hover by mutableStateOf(true)
        setContent {
            CompositionLocalProvider(LocalIndication provides StateLayerIndication) {
                Box(Modifier.size(200.dp).background(Color.White)) { control(Modifier.testTag(TAG).size(120.dp, 56.dp), hover) }
            }
        }
        mainClock.advanceTimeBy(100)
        val target = onNodeWithTag(TAG)
        val rest = target.captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }
        target.performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(400)
        assertNotEquals(rest, target.captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }, "hover = true shows no hover layer")
        target.performMouseInput { moveTo(center + Offset(AWAY, AWAY)) }
        mainClock.advanceTimeBy(400)
        runOnIdle { hover = false }
        mainClock.advanceTimeBy(100)
        target.performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(400)
        assertEquals(rest, target.captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }, "hover = false changed color under the mouse")
    }

    @Test
    fun aButtonWithoutHoverKeepsItsColorUnderTheMouse() = runSkikoComposeUiTest { mouseOver { m, hover -> Button({}, m, hover = hover) {} } }

    @Test
    fun aFilledTonalButtonWithoutHoverKeepsItsColorUnderTheMouse() = runSkikoComposeUiTest {
        mouseOver { m, hover -> FilledTonalButton({}, m, hover = hover) {} }
    }

    @Test
    fun anOutlinedButtonWithoutHoverKeepsItsColorUnderTheMouse() = runSkikoComposeUiTest {
        mouseOver { m, hover -> OutlinedButton({}, m, hover = hover) {} }
    }

    @Test
    fun aTextButtonWithoutHoverKeepsItsColorUnderTheMouse() = runSkikoComposeUiTest { mouseOver { m, hover -> TextButton({}, m, hover = hover) {} } }

    @Test
    fun anIconButtonWithoutHoverKeepsItsColorUnderTheMouse() = runSkikoComposeUiTest { mouseOver { m, hover -> IconButton({}, m, hover = hover) {} } }

    @Test
    fun aFilledTonalIconButtonWithoutHoverKeepsItsColorUnderTheMouse() = runSkikoComposeUiTest {
        mouseOver { m, hover -> FilledTonalIconButton({}, m, hover = hover) {} }
    }

    @Test
    fun aToggleButtonWithoutHoverKeepsItsColorUnderTheMouse() = runSkikoComposeUiTest {
        mouseOver { m, hover -> ToggleButton(false, {}, m, hover = hover) {} }
    }

    @Test
    fun aFilterChipWithoutHoverKeepsItsColorUnderTheMouse() = runSkikoComposeUiTest {
        mouseOver { m, hover -> FilterChip(false, {}, {}, m, hover = hover) }
    }

    @Test
    fun anInputChipWithoutHoverKeepsItsColorUnderTheMouse() = runSkikoComposeUiTest {
        mouseOver { m, hover -> InputChip(false, {}, {}, m, hover = hover) }
    }

    @Test
    fun aDropdownMenuItemWithoutHoverKeepsItsColorUnderTheMouse() = runSkikoComposeUiTest {
        mouseOver { m, hover -> DropdownMenuItem({}, {}, m, hover = hover) }
    }
}
