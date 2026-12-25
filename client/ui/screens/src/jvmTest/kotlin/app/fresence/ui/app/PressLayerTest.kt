package app.fresence.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.uikit.captureToImage
import app.fresence.uikit.pressLayer
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

@OptIn(ExperimentalTestApi::class)
class PressLayerTest {
    private val backdrop = Color.White

    private fun ComposeUiTest.tile(enabled: Boolean = true) {
        setContent {
            MaterialTheme {
                val source = remember { MutableInteractionSource() }
                Box(
                    Modifier.testTag("tile").size(TILE).background(backdrop)
                        .pressLayer(source, RectangleShape, enabled = enabled, tint = Color.Black)
                        .clickable(source, indication = null) {},
                )
            }
        }
    }

    private fun ComposeUiTest.tileCentre(): Color {
        val image = onNodeWithTag("tile").captureToImage().toPixelMap()
        return with(density) { image[(TILE.toPx() / 2).toInt(), (TILE.toPx() / 2).toInt()] }
    }

    @Test
    fun aCardTileUnderTheMouseKeepsItsColor() = runComposeUiTest {
        tile()
        onNodeWithTag("tile").performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(backdrop, tileCentre())
        onNodeWithTag("tile").performMouseInput { moveTo(Offset(1f, 1f)) }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(backdrop, tileCentre())
    }

    @Test
    fun aTouchPressDrawsTheLayerAndReleaseTakesItAway() = runComposeUiTest {
        tile()
        onNodeWithTag("tile").performTouchInput { down(center) }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertNotEquals(backdrop, tileCentre())
        onNodeWithTag("tile").performTouchInput { up() }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(backdrop, tileCentre())
    }

    @Test
    fun aDisabledTileDrawsNoLayerWhenPressed() = runComposeUiTest {
        tile(enabled = false)
        onNodeWithTag("tile").performTouchInput { down(center) }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(backdrop, tileCentre())
    }

    private companion object {
        val TILE = 80.dp
        const val SETTLE_MS = 400L
    }
}
