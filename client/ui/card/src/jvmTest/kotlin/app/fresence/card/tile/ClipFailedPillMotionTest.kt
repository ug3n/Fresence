package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.fresence.card.media.PlaybackFailedPill
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertTrue

private const val TAG = "failed_pill"
private const val FADE_PROBE_MS = 32L
private const val SETTLE_MS = 2000L
private const val EDGE_PROBE_DP = 8

@OptIn(ExperimentalTestApi::class)
class ClipFailedPillMotionTest {
    private fun ComposeUiTest.pillShade(): Float {
        val image = onNodeWithTag(TAG).captureToImage()
        return image.toPixelMap()[image.width / 2, EDGE_PROBE_DP].red
    }

    private fun ComposeUiTest.stage(failed: MutableState<Boolean>) {
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Box(Modifier.size(320.dp, 200.dp).background(Color.White), contentAlignment = Alignment.Center) {
                    PlaybackFailedPill(failed.value, Modifier.testTag(TAG))
                }
            }
        }
    }

    @Test
    fun playbackFailedPillFadesInInsteadOfPopping() = runComposeUiTest {
        mainClock.autoAdvance = false
        val failed = mutableStateOf(false)
        stage(failed)
        failed.value = true
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeBy(FADE_PROBE_MS)
        val mid = pillShade()
        mainClock.advanceTimeBy(SETTLE_MS)
        val full = pillShade()
        assertTrue(full < 0.45f, "the settled pill should be dark, red is $full")
        assertTrue(mid > full + 0.05f && mid < 0.95f, "two frames after the failure the pill should be part way faded in, red is $mid (settled $full)")
    }

    @Test
    fun playbackFailedPillFadesOutInsteadOfVanishing() = runComposeUiTest {
        mainClock.autoAdvance = false
        val failed = mutableStateOf(true)
        stage(failed)
        mainClock.advanceTimeBy(SETTLE_MS)
        val full = pillShade()
        failed.value = false
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeBy(FADE_PROBE_MS)
        val mid = pillShade()
        assertTrue(mid > full + 0.05f && mid < 0.95f, "two frames after the failure clears the pill should be part way faded out, red is $mid (settled $full)")
    }
}
