package app.fresence.ui.security

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.ui.room.FrameRuns
import app.fresence.ui.room.composedFrames
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test

private const val STEP_MS = 16L
private const val SETTLED_FRAMES = 2
private const val COMPOSABLES_PER_FRAME = 12
private val Stations = setOf("Station")

@OptIn(ExperimentalTestApi::class)
class SecuritySceneTest {
    private fun ComposeUiTest.wholeLoop(loopMs: Int, scene: @Composable () -> Unit): FrameRuns {
        mainClock.autoAdvance = false
        setContent { MaterialTheme { Box(Modifier.fillMaxSize()) { scene() } } }
        return composedFrames((loopMs / STEP_MS).toInt() + SETTLED_FRAMES + 1, STEP_MS) {}
    }

    @Test
    fun theTransitSceneLightsItsStationsInDraw() = runComposeUiTest {
        wholeLoop(8000) { TransitScene() }.assertCalm(Stations, COMPOSABLES_PER_FRAME, SETTLED_FRAMES)
    }
}
