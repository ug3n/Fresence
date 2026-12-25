package app.fresence.desktop

import androidx.compose.ui.input.key.Key
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowZoomTest {
    @Test
    fun `plus and minus walk the zoom steps and zero resets it`() {
        assertEquals(1.1f, zoomAfter(Key.Equals, DEFAULT_ZOOM))
        assertEquals(1.1f, zoomAfter(Key.NumPadAdd, DEFAULT_ZOOM))
        assertEquals(0.9f, zoomAfter(Key.Minus, DEFAULT_ZOOM))
        assertEquals(0.9f, zoomAfter(Key.NumPadSubtract, DEFAULT_ZOOM))
        assertEquals(DEFAULT_ZOOM, zoomAfter(Key.Zero, 1.5f))
    }

    @Test
    fun `zoom stops at its limits`() {
        assertEquals(2f, zoomAfter(Key.Equals, 2f))
        assertEquals(0.67f, zoomAfter(Key.Minus, 0.67f))
        assertEquals(2f, 5f.asZoom())
    }

    @Test
    fun `a zoom off the steps moves to the nearest step in that direction`() {
        assertEquals(1.25f, zoomAfter(Key.Equals, 1.2f))
        assertEquals(1.1f, zoomAfter(Key.Minus, 1.2f))
    }

    @Test
    fun `other keys leave zoom alone`() {
        assertNull(zoomAfter(Key.V, DEFAULT_ZOOM))
    }

    @Test
    fun `W closes the window only with ctrl or cmd held`() {
        assertTrue(closesWindow(Key.W, commandHeld = true))
        assertFalse(closesWindow(Key.W, commandHeld = false))
        assertFalse(closesWindow(Key.Q, commandHeld = true))
    }
}
