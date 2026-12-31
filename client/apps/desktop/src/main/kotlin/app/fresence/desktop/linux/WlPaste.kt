package app.fresence.desktop.linux

import app.fresence.desktop.killTree
import java.io.File
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

private val PASTE_TIMEOUT = 5.seconds

/** What the Wayland clipboard holds as `type`; null off Wayland or without wl-clipboard. */
internal fun wlPaste(type: String): ByteArray? {
    if (System.getenv("WAYLAND_DISPLAY") == null) return null
    val output = File.createTempFile("fresence-wl-", "")
    return try {
        val process = ProcessBuilder("wl-paste", "--type", type)
            .redirectOutput(output)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        if (process.waitFor(PASTE_TIMEOUT.toJavaDuration())) {
            output.readBytes().takeIf { process.exitValue() == 0 }
        } else {
            killTree(process)
            null
        }
    } catch (_: IOException) {
        null
    } finally {
        output.delete()
    }
}
