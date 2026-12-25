package app.fresence.desktop.linux

import app.fresence.desktop.ProcessLog
import app.fresence.desktop.WindowSource
import app.fresence.desktop.os.OwnWindows
import app.fresence.desktop.os.ScreenGeometry
import app.fresence.desktop.os.WindowWatch
import kotlinx.coroutines.CoroutineScope
import org.jetbrains.compose.resources.StringResource
import java.io.IOException
import java.nio.file.Path

// What the app asks of the desktop beyond X11 and D-Bus. A null property is a capability the compositor does not have.
internal interface Compositor {
    val windows: WindowConnection?

    val windowWatch: WindowWatch?

    // A null reply says the compositor cannot tell and ends the polling; a throw is a failed read that is retried.
    val screenLock: (() -> Boolean?)?

    val ownWindows: OwnWindows?

    val screenGeometry: ScreenGeometry?

    val unscaledXwaylandScale: (() -> Float?)?

    val dropsWork: Boolean

    // Called at start and on every change of the XDG entry. A desktop that skips such entries follows it here,
    // or answers what the user has to add by hand.
    fun arrangeAutostart(entry: Path, launcher: String, argument: String, enabled: Boolean): AutostartHint?
}

// The source keeps its connection in `scope`, which is cancelled once the source has failed. Its window() returns only
// after the compositor has delivered data, null meaning no window has focus; it throws when the connection failed,
// and WindowsNotOffered when the compositor has no such protocol: then it is not asked again.
internal fun interface WindowConnection {
    fun open(scope: CoroutineScope): WindowSource
}

internal class WindowsNotOffered(message: String) : IOException(message)

internal data class AutostartHint(val line: String, val summary: StringResource, val hint: StringResource)

internal object UnknownCompositor : Compositor {
    override val windows: WindowConnection? = null

    override val windowWatch: WindowWatch? = null

    override val screenLock: (() -> Boolean?)? = null

    override val ownWindows: OwnWindows? = null

    override val screenGeometry: ScreenGeometry? = null

    override val unscaledXwaylandScale: (() -> Float?)? = null

    override val dropsWork = true

    override fun arrangeAutostart(entry: Path, launcher: String, argument: String, enabled: Boolean): AutostartHint? = null
}

// Ordered: a compositor's own protocol stands before one that many compositors speak.
internal val compositorDetectors: List<((String) -> String?) -> Compositor?> = listOf(Hyprland::detect, WlrForeignToplevel::detect)

internal fun detectCompositors(env: (String) -> String?): List<Compositor> = compositorDetectors.mapNotNull { it(env) }

private val detected: List<Compositor> by lazy { detectCompositors(System::getenv) }

internal val compositor: Compositor get() = detected.firstOrNull() ?: UnknownCompositor

internal fun sessionWindows(scope: CoroutineScope): WindowSource? = compositorWindows(detected, scope, ProcessLog)
