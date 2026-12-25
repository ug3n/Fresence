package app.fresence.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class LaunchRevealTest {
    private val surface = Color(0xFF203040)

    @Test
    fun aNewWindowDrawsItsSurfaceInsteadOfBlackWhileHomeIsStillComposing() = runComposeUiTest {
        mainClock.autoAdvance = false
        var showing = false
        var composed = false
        setContent {
            Box(Modifier.size(40.dp).testTag("window")) {
                LaunchReveal({ showing }, ready = true, surface) { SideEffect { composed = true } }
            }
        }
        mainClock.advanceTimeBy(1_000)
        assertFalse(composed, "home must wait for the window to show its surface")
        val pixels = onNodeWithTag("window").captureToImage().toPixelMap()
        assertEquals(surface, pixels[pixels.width / 2, pixels.height / 2])

        showing = true
        mainClock.advanceTimeBy(1_000)
        assertTrue(composed, "home must compose once the window shows")
    }
}
