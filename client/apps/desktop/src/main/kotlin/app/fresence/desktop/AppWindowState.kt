package app.fresence.desktop

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.WindowState

@Stable
internal class AppWindowState(opensWindow: Boolean, val frame: WindowState, zoom: Float) {
    var visible by mutableStateOf(opensWindow)
        private set
    var everShown by mutableStateOf(opensWindow)
        private set
    var opened by mutableIntStateOf(0)
        private set
    var tray by mutableStateOf(TrayPresence.MISSING)
    var flyoutOpen by mutableStateOf(false)
    var zoom by mutableFloatStateOf(zoom)
        private set
    var zoomPresses by mutableIntStateOf(0)
        private set

    val onScreen: Boolean get() = visible && !frame.isMinimized

    fun open() {
        visible = true
        everShown = true
        opened++
    }

    fun hide() {
        visible = false
    }

    fun zoomTo(next: Float) {
        zoom = next
        zoomPresses++
    }
}
