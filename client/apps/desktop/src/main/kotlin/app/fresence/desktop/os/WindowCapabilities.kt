package app.fresence.desktop.os

import androidx.compose.runtime.Composable
import app.fresence.client.runtime.Logger
import app.fresence.desktop.OwnWindow
import app.fresence.model.ModelSource
import app.fresence.ui.platform.Platform
import kotlinx.coroutines.flow.Flow
import java.awt.Point
import java.awt.Rectangle
import java.awt.Window

internal class DisplayProblem(val message: String, val cause: Throwable? = null)

internal interface WindowStartup {
    fun displayProblem(): DisplayProblem?

    fun beforeFirstWindow()
}

internal fun interface LauncherEntry {
    suspend fun register(log: Logger)
}

internal interface WindowDecoration {
    fun useBackdrop(window: Window)

    fun useDarkTitleBar(window: Window, dark: Boolean)
}

internal fun interface WindowWatch {
    fun shown(own: OwnWindow, onScreen: Flow<Boolean>): Flow<Boolean>
}

internal interface OwnWindows {
    fun floatOwnWindow(title: String)

    suspend fun focusOwnWindow(title: String)
}

internal interface ScreenGeometry {
    fun cursor(): Point?

    fun workArea(at: Point?): Rectangle?
}

internal interface WindowBadge {
    @Composable
    fun UnseenBadge(window: Window, agent: ModelSource, platform: Platform)
}
