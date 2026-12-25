package app.fresence.desktop.linux

import app.fresence.desktop.ScriptShell
import app.fresence.ui.platform.CommandShell
import java.io.File
import java.nio.charset.Charset

internal object PosixShell : ScriptShell {
    override val kind = CommandShell.SH
    override val legacyCharset: Charset? = null
    override val nullDevice = File("/dev/null")

    override fun command(script: String): List<String> = listOf("sh", "-c", script)
}
