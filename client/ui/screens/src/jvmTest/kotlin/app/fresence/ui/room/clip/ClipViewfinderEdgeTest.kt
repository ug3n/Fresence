package app.fresence.ui.room.clip

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.testPost
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.FakeClipSession
import app.fresence.uikit.captureToImage
import fresence.local.v1.ViewfinderShape
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

private const val STEP_MS = 16L
private const val SETTLE_MS = 2000L
private const val SHADE = 3f / 255f

@OptIn(ExperimentalTestApi::class)
class ClipViewfinderEdgeTest : MainClockTest() {
    private val control = ClipControl()
    private val post by lazy { testPost(SampleAgent(DemoClock())) }
    private var viewfinderAt: Rect? = null
    private var blackGround by mutableStateOf(true)

    private val session = FakeClipSession { control.now }.apply {
        viewfinder = { modifier ->
            Box(modifier.onGloballyPositioned { viewfinderAt = it.boundsInRoot() }) {
                if (blackGround) Box(Modifier.fillMaxSize().background(Color.Black))
                Box(Modifier.fillMaxSize().background(Color.Green))
            }
        }
    }

    private val recorder = object : ClipRecorder {
        override val permitted = true

        override suspend fun requestPermissions() = true

        @Composable
        override fun rememberSession(): ClipSession = remember { session }
    }

    private fun ComposeUiTest.frames(ms: Long) = repeat((ms / STEP_MS).toInt() + 1) { mainClock.advanceTimeBy(STEP_MS) }

    private fun ComposeUiTest.picture() = onRoot().captureToImage().toPixelMap()

    @Test
    fun theShapedViewfinderEdgeHasNoDarkFringeFromTheGroundUnderThePicture() = runOnMainClock {
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                WithRunner { Box(Modifier.size(360.dp, 760.dp)) { ClipOverlay(recorder, control, post) } }
            }
        }
        control.viewfinder = ViewfinderShape.VIEWFINDER_SHAPE_CLOVER
        control.press()
        frames(SETTLE_MS)
        control.release()
        frames(SETTLE_MS)

        val grounded = picture()
        blackGround = false
        frames(STEP_MS)
        val bare = picture()

        val at = checkNotNull(viewfinderAt)
        val fringe = (at.top.toInt() until at.bottom.toInt()).sumOf { y ->
            (at.left.toInt() until at.right.toInt()).count { x ->
                val a = grounded[x, y]
                val b = bare[x, y]
                maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue)) > SHADE
            }
        }
        assertEquals(0, fringe, "pixels of the outline darkened by what lies under the picture")
    }
}
