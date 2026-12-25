package app.fresence.ui.rooms

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.TileGap
import app.fresence.uikit.captureToImage
import app.fresence.uikit.rememberSettle
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.Motion
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class WarmSectionOutlineTest {
    @Test
    fun fusedComputerOutlineIsNotCutAtCardEdge() = runComposeUiTest {
        setContent {
            val shown = Section(rememberSettle(1f, Motion.panel(0.001f)))
            Box(Modifier.testTag("frame").background(Color.White).padding(TileGap)) {
                WarmSection(open = true, state = shown, warm = true) { OutlineSides() }
            }
        }
        waitForIdle()
        assertOutlineSidesDrawn()
    }

    @Test
    fun fusedComputerOutlineInTheRowIsNotCutAtCardEdge() = runComposeUiTest {
        setContent {
            Box(Modifier.testTag("frame").background(Color.White).padding(TileGap)) {
                AnimatedVisibility(true, enter = sectionEnter(), exit = sectionExit()) { OutlineSides() }
            }
        }
        waitForIdle()
        assertOutlineSidesDrawn()
    }

    @Composable
    private fun OutlineSides() {
        val ring = TileGap / 2
        Box(
            Modifier.size(100.dp, 40.dp).drawBehind {
                val r = ring.toPx()
                drawRect(Color.Red, Offset(-r, 0f), Size(r, size.height))
                drawRect(Color.Red, Offset(size.width, 0f), Size(r, size.height))
            },
        )
    }

    private fun androidx.compose.ui.test.ComposeUiTest.assertOutlineSidesDrawn() {
        val ring = TileGap / 2
        val pixels = onNodeWithTag("frame").captureToImage().toPixelMap()
        val row = pixels.height / 2
        val outside = (TileGap - ring / 2).value * density.density
        assertEquals(Color.Red, pixels[outside.toInt(), row], "left outline strip")
        assertEquals(Color.Red, pixels[pixels.width - outside.toInt() - 1, row], "right outline strip")
    }
}
