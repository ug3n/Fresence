package app.fresence.desktop.linux

import app.fresence.client.runtime.Logger
import app.fresence.desktop.ProcessLog
import app.fresence.desktop.WM_CLASS
import app.fresence.desktop.ensureSchemeHandler
import app.fresence.desktop.os.DisplayProblem
import app.fresence.desktop.os.LauncherEntry
import app.fresence.desktop.os.WindowStartup
import java.awt.Toolkit

internal object LinuxWindowStartup : WindowStartup {
    override fun displayProblem(): DisplayProblem? = linuxDisplayProblem(System.getenv("DISPLAY"), DISPLAY_ANSWER_LIMIT, ::loadWindowNatives)

    override fun beforeFirstWindow() {
        claimWmClass()
        chooseRenderApi()
    }
}

internal object LinuxLauncherEntry : LauncherEntry {
    override suspend fun register(log: Logger) = ensureSchemeHandler()
}

// Without it XToolkit names the window after the thread that opened it (java-lang-Thread), and docks cannot match it to fresence.desktop.
private fun claimWmClass() {
    val toolkit = Toolkit.getDefaultToolkit()
    if (toolkit.javaClass.name != "sun.awt.X11.XToolkit") return
    try {
        toolkit.javaClass.getDeclaredField("awtAppClassName").apply { isAccessible = true }.set(null, WM_CLASS)
    } catch (e: Exception) {
        ProcessLog.warn("desktop_wm_class_failed", cause = e)
    }
}

// A window Xwayland is not presenting (another workspace, minimized) gets one vblank a second, and
// skiko swaps with vsync on the AWT thread, so every frame of it stalls the whole app for up to a second.
// Where the compositor reports a hidden workspace the main window stops updating on it, so it keeps the GPU;
// elsewhere software skia has no vsync but costs about 15 ms a 1440p frame.
private fun chooseRenderApi() {
    if (System.getProperty("skiko.renderApi") == null && compositor.windowWatch == null) System.setProperty("skiko.renderApi", "SOFTWARE")
}
