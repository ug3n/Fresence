package app.fresence.desktop.linux

import app.fresence.desktop.os.DisplayProblem
import app.fresence.desktop.start.runWithin
import org.jetbrains.skiko.Library
import java.awt.Toolkit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val INSTALL_LIBRARIES = "Install the X11, OpenGL and fontconfig libraries, then start Fresence again."
private val MISSING_LIBRARY = Regex("""([^\s/:]+\.so[^\s:]*): cannot open shared object file""")
internal val DISPLAY_ANSWER_LIMIT = 15.seconds

internal fun loadWindowNatives() {
    Toolkit.getDefaultToolkit()
    Library.load()
}

internal fun linuxDisplayProblem(display: String?, within: Duration, open: () -> Unit): DisplayProblem? {
    if (display.isNullOrEmpty()) {
        return DisplayProblem("There is no X display (DISPLAY is not set). Turn on XWayland in your compositor, then start Fresence from the desktop.")
    }
    val opened = runWithin(within, "fresence-display", open)
        ?: return DisplayProblem(
            "The X display $display did not answer in ${within.inWholeSeconds} seconds. " +
                "Restart XWayland or log in again, then start Fresence again.",
        )
    val failure = opened.exceptionOrNull() ?: return null
    val causes = generateSequence(failure) { it.cause }
    val library = causes.firstNotNullOfOrNull { MISSING_LIBRARY.find(it.message.orEmpty())?.groupValues?.get(1) }
    val message = when {
        library != null -> "The system library $library is missing. $INSTALL_LIBRARIES"
        causes.any { it is UnsatisfiedLinkError } -> "A system library did not load. $INSTALL_LIBRARIES"
        else -> "The X display $display cannot be opened. Check that XWayland is running, then start Fresence again."
    }
    return DisplayProblem(message, failure)
}
