package app.fresence.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import java.awt.Rectangle
import java.nio.file.Files
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowBoundsTest {
    private val screen = listOf(Rectangle(0, 0, 2560, 1440))

    @Test
    fun `a saved window opens where it was left`() {
        val state = windowStateOf(WindowBounds(6, 51, 2548, 1383), screen)

        assertEquals(WindowPlacement.Floating, state.placement)
        assertEquals(WindowPosition(6.dp, 51.dp), state.position)
        assertEquals(DpSize(2548.dp, 1383.dp), state.size)
    }

    @Test
    fun `a window left on a monitor that is gone keeps its size but lets the system place it`() {
        val state = windowStateOf(WindowBounds(3000, 100, 900, 700), screen)

        assertEquals(WindowPosition.PlatformDefault, state.position)
        assertEquals(DpSize(900.dp, 700.dp), state.size)
    }

    @Test
    fun `a maximized window opens maximized`() {
        assertEquals(WindowPlacement.Maximized, windowStateOf(WindowBounds(10, 10, 900, 700, maximized = true), screen).placement)
    }

    @Test
    fun `the first launch opens with the platform defaults`() {
        val state = windowStateOf(null, screen, workArea = { Rectangle(0, 0, 2560, 1392) })

        assertEquals(WindowState().size, state.size)
        assertEquals(WindowPosition.PlatformDefault, state.position)
    }

    @Test
    fun `the first launch on a small screen fits the window above the taskbar`() {
        val laptopAt125 = Rectangle(0, 0, 1088, 566)

        val state = windowStateOf(null, screen, workArea = { laptopAt125 })

        val bottom = state.position.y + state.size.height
        assertEquals(WindowState().size.width, state.size.width)
        assertTrue(bottom <= laptopAt125.height.dp, "window bottom $bottom is past the work area")
        assertTrue(state.position.x >= 0.dp && state.position.y >= 0.dp, "window at ${state.position}")
    }

    @Test
    fun `moving or resizing a window records its new bounds`() {
        val state = WindowState(position = WindowPosition(20.dp, 30.dp), size = DpSize(1000.dp, 800.dp))

        assertEquals(WindowBounds(20, 30, 1000, 800), WindowBounds(0, 0, 800, 600).next(state))
    }

    @Test
    fun `maximizing keeps the bounds to restore to`() {
        val state = WindowState(placement = WindowPlacement.Maximized, position = WindowPosition(0.dp, 0.dp), size = DpSize(2560.dp, 1440.dp))

        assertEquals(WindowBounds(20, 30, 1000, 800, maximized = true), WindowBounds(20, 30, 1000, 800).next(state))
        assertEquals(WindowBounds(0, 0, 2560, 1440, maximized = true), null.next(state))
    }

    @Test
    fun `a minimized or fullscreen window or one not placed yet keeps the last bounds`() {
        val last = WindowBounds(20, 30, 1000, 800)

        assertEquals(last, last.next(WindowState(isMinimized = true, position = WindowPosition((-32000).dp, (-32000).dp))))
        assertEquals(last, last.next(WindowState(placement = WindowPlacement.Fullscreen, position = WindowPosition(0.dp, 0.dp))))
        assertEquals(last, last.next(WindowState()))
    }

    @Test
    fun `zoom is kept through moves and recorded when it changes`() {
        val moved = WindowState(position = WindowPosition(20.dp, 30.dp), size = DpSize(1000.dp, 800.dp))
        val last = WindowBounds(0, 0, 800, 600, zoom = 1.25f)

        assertEquals(WindowBounds(20, 30, 1000, 800, zoom = 1.25f), last.next(moved))
        assertEquals(last.copy(zoom = 1.5f), last.next(WindowState(isMinimized = true), zoom = 1.5f))
    }

    @Test
    fun `a file from before zoom opens at the default zoom`() {
        val file = tempDir("window").resolve("window.json")
        file.writeText("{\"x\":20,\"y\":30,\"width\":1000,\"height\":800}")

        assertEquals(WindowBounds(20, 30, 1000, 800, zoom = DEFAULT_ZOOM), WindowBoundsFile(file).read())
    }

    @Test
    fun `bounds survive a restart and a broken file reads as none`() {
        val file = tempDir("window").resolve("state/window.json")
        val bounds = WindowBounds(20, 30, 1000, 800, maximized = true, zoom = 1.1f)

        WindowBoundsFile(file).write(bounds)
        assertEquals(bounds, WindowBoundsFile(file).read())

        file.writeText("{\"x\":")
        assertNull(WindowBoundsFile(file).read())
    }

    @Test
    fun `the file keeps the plain JSON shape older versions read`() {
        val file = tempDir("window").resolve("window.json")

        WindowBoundsFile(file).write(WindowBounds(20, 30, 1000, 800, maximized = true, zoom = 1.5f))

        assertEquals("{\"x\":20,\"y\":30,\"width\":1000,\"height\":800,\"maximized\":true,\"zoom\":1.5}", file.readText())
        assertEquals(listOf("window.json"), Files.list(file.parent).use { it.map { path -> path.fileName.toString() }.toList() })
    }
}
