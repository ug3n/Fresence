package app.fresence.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.uikit.FRAME_ACTION
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.SHEET_HANDLE_TAG
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SheetMarkTest {
    private val actions = mutableListOf<String?>()
    private val marks = FrameMarks { key, value -> if (key == FRAME_ACTION) actions += value }

    @Test
    fun aFingerDragOfTheSheetIsMarkedAndTheMarkEndsAfterTheSettle() = runComposeUiTest {
        setContent {
            MaterialTheme {
                WithRunner {
                    CompositionLocalProvider(LocalFrameMarks provides marks) {
                        FresenceSheet(onDismiss = {}) { Box(Modifier.height(200.dp)) }
                    }
                }
            }
        }
        waitForIdle()
        mainClock.advanceTimeBy(2000)
        assertNull(actions.last())
        actions.clear()

        onNodeWithTag(SHEET_HANDLE_TAG).performTouchInput {
            down(center)
            repeat(DRAG_STEPS) {
                moveBy(Offset(0f, DRAG_STEP_PX))
                mainClock.advanceTimeByFrame()
            }
        }
        assertTrue(actions.any { "sheet" in it.orEmpty() }, "not marked during the drag: $actions")
        onNodeWithTag(SHEET_HANDLE_TAG).performTouchInput { up() }
        mainClock.advanceTimeBy(3000)
        assertNull(actions.last())
    }

    @Test
    fun aBackSwipeHeldStillKeepsTheSheetMarkedUntilTheReturnSettles() = runComposeUiTest {
        val back = TestBack()
        setContent {
            MaterialTheme {
                WithRunner {
                    CompositionLocalProvider(LocalFrameMarks provides marks) {
                        FresenceSheet(onDismiss = {}) {
                            val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
                            DisposableEffect(dispatcher) {
                                dispatcher.addInput(back)
                                onDispose { dispatcher.removeInput(back) }
                            }
                            Box(Modifier.height(200.dp))
                        }
                    }
                }
            }
        }
        waitForIdle()
        mainClock.advanceTimeBy(2000)
        assertNull(actions.last())
        mainClock.autoAdvance = false

        back.dispatch(BackFixture.Event(BackFixture.Phase.STARTED, 0f, 0, 0f, 0))
        back.dispatch(BackFixture.Event(BackFixture.Phase.PROGRESSED, HELD_PROGRESS, 0, 0f, 16))
        mainClock.advanceTimeBy(HOLD_MILLIS)
        assertTrue("sheet" in actions.last().orEmpty(), "not marked while the finger holds the sheet: $actions")
        back.dispatch(BackFixture.Event(BackFixture.Phase.CANCELLED, 0f, 0, 0f, HOLD_MILLIS))
        mainClock.advanceTimeBy(3000)
        assertNull(actions.last())
    }

    private companion object {
        const val HELD_PROGRESS = 0.4f
        const val HOLD_MILLIS = 500L
        const val DRAG_STEPS = 5
        const val DRAG_STEP_PX = 10f
    }
}
