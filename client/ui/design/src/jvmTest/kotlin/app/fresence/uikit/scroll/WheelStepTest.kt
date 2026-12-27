package app.fresence.uikit.scroll

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val TAG = "wheel"

@OptIn(ExperimentalTestApi::class)
class WheelStepTest {
    @Test
    fun aNotchStepsOnceAndCtrlWheelIsLeftToZoom() = runComposeUiTest {
        val steps = mutableListOf<Int>()
        var passed = 0
        val latch = WheelLatch { steps += it }
        setContent {
            Box(
                Modifier.pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type == PointerEventType.Scroll && event.changes.none { it.isConsumed }) passed++
                        }
                    }
                },
            ) {
                Box(Modifier.size(100.dp).testTag(TAG).stepPerWheelNotch(latch))
            }
        }
        val wheel = onNodeWithTag(TAG)

        wheel.performMouseInput {
            moveTo(center)
            scroll(1f)
            scroll(1f)
            scroll(-1f)
        }
        waitForIdle()
        assertEquals(listOf(1, 1, -1), steps)
        assertEquals(0, passed)

        wheel.performKeyInput { keyDown(Key.CtrlLeft) }
        wheel.performMouseInput { scroll(1f) }
        wheel.performKeyInput { keyUp(Key.CtrlLeft) }
        waitForIdle()
        assertEquals(listOf(1, 1, -1), steps)
        assertEquals(1, passed)
    }
}
