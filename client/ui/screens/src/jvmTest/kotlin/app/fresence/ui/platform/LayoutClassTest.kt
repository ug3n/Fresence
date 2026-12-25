package app.fresence.ui.platform

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class LayoutClassTest {
    @Test
    fun aComputerWindowNarrowerThan840dpUsesThePhoneLayout() {
        assertEquals(LayoutClass.PHONE, layoutClass(computer = true, windowWidth = 839.dp))
    }

    @Test
    fun aComputerWindowOf840dpOrMoreIsDesktop() {
        assertEquals(LayoutClass.DESKTOP, layoutClass(computer = true, windowWidth = 840.dp))
        assertEquals(LayoutClass.DESKTOP, layoutClass(computer = true, windowWidth = 3440.dp))
    }

    @Test
    fun aWideTabletStaysPhone() {
        assertEquals(LayoutClass.PHONE, layoutClass(computer = false, windowWidth = 1280.dp))
    }
}
