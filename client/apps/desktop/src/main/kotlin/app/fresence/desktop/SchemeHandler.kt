package app.fresence.desktop

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

private const val ENTRY_NAME = "fresence.desktop"
private const val SCHEME_MIME = "x-scheme-handler/fresence"
internal const val WM_CLASS = "fresence"

// Keep in agreement with the desktop entry written by packaging/install.sh.
internal fun upgradeEntry(entry: String): String {
    val lines = entry.lines().toMutableList()
    val exec = lines.indexOfFirst { it.startsWith("Exec=") }
    if (exec >= 0 && !lines[exec].contains("%u")) lines[exec] = "${lines[exec]} %u"
    val mime = lines.indexOfFirst { it.startsWith("MimeType=") }
    when {
        mime < 0 -> lines.add(lines.indexOfLast { it.isNotBlank() } + 1, "MimeType=$SCHEME_MIME;")
        SCHEME_MIME !in lines[mime].removePrefix("MimeType=").split(';') ->
            lines[mime] = lines[mime].trimEnd(';') + ";$SCHEME_MIME;"
    }
    if (lines.none { it.startsWith("StartupWMClass=") }) lines.add(lines.indexOfLast { it.isNotBlank() } + 1, "StartupWMClass=$WM_CLASS")
    return lines.joinToString("\n")
}

internal fun applicationsDir(env: (String) -> String?, home: String): Path =
    Path.of(env("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: "$home/.local/share", "applications")

internal fun ensureSchemeHandler(dir: Path = applicationsDir(System::getenv, System.getProperty("user.home"))) {
    val entry = dir.resolve(ENTRY_NAME)
    if (!Files.isRegularFile(entry)) return
    try {
        val current = Files.readString(entry)
        val updated = upgradeEntry(current)
        val changed = updated != current
        if (changed) Files.writeString(entry, updated)
        if (changed || run("xdg-mime", "query", "default", SCHEME_MIME)?.trim() != ENTRY_NAME) {
            run("update-desktop-database", dir.toString())
            run("xdg-mime", "default", ENTRY_NAME, SCHEME_MIME)
        }
    } catch (e: IOException) {
        ProcessLog.warn("desktop_scheme_handler_failed", cause = e)
    }
}

private fun run(vararg command: String): String? {
    val result = runCommand(*command) ?: return null
    if (!result.succeeded) {
        ProcessLog.warn("desktop_scheme_handler_command_failed", "command" to command.first(), "exit" to result.exitCode)
        return null
    }
    return result.output
}
