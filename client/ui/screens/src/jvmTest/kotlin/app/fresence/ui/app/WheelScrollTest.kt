package app.fresence.ui.app

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.scroll.horizontalWheel
import app.fresence.uikit.scroll.keyScroll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class WheelScrollTest {
    private lateinit var scroll: ScrollState

    private fun ComposeUiTest.row() {
        setContent {
            scroll = rememberScrollState()
            Row(Modifier.width(100.dp).testTag("row").horizontalScroll(scroll).horizontalWheel(scroll)) {
                repeat(10) { Box(Modifier.size(60.dp)) }
            }
        }
    }

    @Test
    fun aHorizontalWheelMovesAHorizontallyScrollingRow() = runComposeUiTest {
        row()
        onNodeWithTag("row").performMouseInput {
            moveTo(center)
            scroll(1f, ScrollWheel.Horizontal)
        }
        waitForIdle()
        assertTrue(scroll.value > 0, "a notch to the right scrolls the row to the right")
        val after = scroll.value
        onNodeWithTag("row").performMouseInput {
            moveTo(center)
            scroll(-1f, ScrollWheel.Horizontal)
        }
        waitForIdle()
        assertTrue(scroll.value < after, "a notch to the left scrolls it back")
    }

    @Test
    fun shiftWithTheVerticalWheelMovesTheRowToo() = runComposeUiTest {
        row()
        onNodeWithTag("row").performKeyInput { keyDown(Key.ShiftLeft) }
        onNodeWithTag("row").performMouseInput {
            moveTo(center)
            scroll(1f, ScrollWheel.Vertical)
        }
        onNodeWithTag("row").performKeyInput { keyUp(Key.ShiftLeft) }
        waitForIdle()
        assertTrue(scroll.value > 0, "shift + vertical wheel is the horizontal wheel on desktop")
    }

    @Test
    fun theVerticalWheelAloneLeavesTheRowWhereItIs() = runComposeUiTest {
        row()
        onNodeWithTag("row").performMouseInput {
            moveTo(center)
            scroll(1f, ScrollWheel.Vertical)
        }
        waitForIdle()
        assertEquals(0, scroll.value)
    }

    private fun ComposeUiTest.column() {
        setContent {
            scroll = rememberScrollState()
            Column(Modifier.height(100.dp).keyScroll(scroll).verticalScroll(scroll)) {
                repeat(10) { Box(Modifier.size(60.dp).testTag("button$it").clickable {}) }
            }
        }
    }

    @Test
    fun downScrollsTheColumnInsteadOfFocusingAButton() = runComposeUiTest {
        column()
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        waitForIdle()
        assertTrue(scroll.value > 0, "an arrow key scrolls like a wheel notch")
        repeat(10) { onNodeWithTag("button$it").assertIsNotFocused() }
    }

    @Test
    fun downOnAFocusedButtonScrollsAndKeepsFocusWhereItWas() = runComposeUiTest {
        column()
        onNodeWithTag("button0").requestFocus()
        onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        waitForIdle()
        assertTrue(scroll.value > 0)
        onNodeWithTag("button0").assertIsFocused()
        onNodeWithTag("button1").assertIsNotFocused()
    }

    @Test
    fun endAndHomeJumpToTheEdges() = runComposeUiTest {
        column()
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.MoveEnd) }
        waitForIdle()
        assertEquals(scroll.maxValue, scroll.value)
        onRoot().performKeyInput { pressKey(Key.PageUp) }
        waitForIdle()
        assertTrue(scroll.value < scroll.maxValue, "Page Up goes back by a screen")
        onRoot().performKeyInput { pressKey(Key.MoveHome) }
        waitForIdle()
        assertEquals(0, scroll.value)
    }
}
