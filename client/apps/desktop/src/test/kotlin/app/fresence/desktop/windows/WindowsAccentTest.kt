package app.fresence.desktop.windows

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals

class WindowsAccentTest {
    @Test
    fun accentComesFromTheAbgrDword() {
        assertEquals(Color(0x00, 0x78, 0xD7), accentOf(0xffd77800.toInt()))
    }
}
