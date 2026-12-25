package app.fresence.ui.room.clip

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.FakeClipSession
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

private val idleSession = FakeClipSession().apply { records = false }

@OptIn(ExperimentalTestApi::class)
class ClipFabTouchTest {
    private object Unpermitted : ClipRecorder {
        override val permitted = false

        override suspend fun requestPermissions() = false

        @Composable
        override fun rememberSession(): ClipSession = idleSession
    }

    @Test
    fun aTapJustOutsideTheSmallerDiscStillReachesTheRecordButtonAndNotTheCardUnderIt() = runComposeUiTest {
        var taps = 0
        var cardTaps = 0
        lateinit var control: ClipControl
        setContent {
            MaterialTheme {
                control = remember { ClipControl() }
                Box(Modifier.size(360.dp, 760.dp)) {
                    Box(Modifier.fillMaxSize().clickable { cardTaps++ })
                    Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 120.dp)) {
                        ClipFab(Unpermitted, control, menuOpen = false, onTap = { taps++ })
                    }
                }
            }
        }
        waitForIdle()
        val disc = runOnIdle { checkNotNull(control.fab).boundsInRoot() }
        assertEquals(with(density) { ClipFabSize.toPx() }, disc.width, "the drawn disc is not $ClipFabSize")
        val reach = with(density) { (ClipFabTouchPad - 1.dp).toPx() }
        for (at in listOf(Offset(disc.center.x, disc.top - reach), Offset(disc.right + reach, disc.center.y), Offset(disc.center.x, disc.bottom + reach))) {
            onRoot().performTouchInput { click(at) }
            waitForIdle()
        }
        assertEquals(3, taps, "a tap within $ClipFabTouch of the button missed it")
        assertEquals(0, cardTaps, "a tap within $ClipFabTouch of the button went to the card under it")
    }
}
