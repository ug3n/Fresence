package app.fresence.ui.input

import androidx.compose.ui.input.pointer.PointerButtons
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SideButtonsTest {
    @Test
    fun backGoesToThePreviousPageAndForwardToTheNext() {
        assertEquals(-1, PointerButtons(isBackPressed = true).sideStep())
        assertEquals(1, PointerButtons(isForwardPressed = true).sideStep())
    }

    @Test
    fun otherMouseButtonsAreNotSideButtons() {
        assertNull(PointerButtons(isPrimaryPressed = true).sideStep())
        assertNull(PointerButtons(isSecondaryPressed = true).sideStep())
        assertNull(PointerButtons(isTertiaryPressed = true).sideStep())
        assertNull(PointerButtons().sideStep())
    }
}
