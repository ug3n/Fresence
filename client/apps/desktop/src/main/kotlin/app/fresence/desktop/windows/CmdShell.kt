package app.fresence.desktop.windows

import app.fresence.desktop.ScriptShell
import app.fresence.ui.platform.CommandShell
import java.io.File
import java.lang.foreign.ValueLayout
import java.nio.charset.Charset

internal object CmdShell : ScriptShell {
    override val kind = CommandShell.CMD
    override val nullDevice = File("NUL")

    // cmd and Windows PowerShell 5.1 write to a file in the OEM code page (cp866 on Russian Windows),
    // while PowerShell 7 and most scripts write UTF-8.
    override val legacyCharset: Charset? by lazy { runCatching { Charset.forName("cp${oemCodePage()}") }.getOrNull() }

    // cmd.exe does not parse its command line by the MSVCRT rules, so the script goes in one
    // quoted argument the JDK passes through as is: /s strips exactly the outer quotes, /d skips AutoRun.
    override fun command(script: String): List<String> = listOf("cmd.exe", "/d", "/s", "/c", "\"$script\"")

    private fun oemCodePage(): Int = Win32.function("kernel32", "GetOEMCP", ValueLayout.JAVA_INT).invoke() as Int
}
