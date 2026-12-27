package app.fresence.desktop

import androidx.compose.ui.window.WindowState
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppWindowStateTest {
    @Test
    fun aTrayStartHasNoWindowUntilTheFirstOpenAndKeepsItAfterwards() {
        val app = AppWindowState(opensWindow = false, WindowState(), zoom = 1f)
        assertFalse(app.everShown)
        app.open()
        app.hide()
        assertTrue(app.everShown)
        assertTrue(AppWindowState(opensWindow = true, WindowState(), zoom = 1f).everShown)
    }
}
