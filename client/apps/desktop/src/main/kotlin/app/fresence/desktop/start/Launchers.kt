package app.fresence.desktop.start

import java.nio.file.Files
import java.nio.file.Path

private const val TRAY_SUFFIX = "Tray"
private const val EXE = ".exe"

// A jpackage launcher takes its JVM options only from the cfg of its own name, so other options need another launcher file.
internal class Launchers(val running: Path) {
    private val extension = if (running.fileName.toString().endsWith(EXE)) EXE else ""
    private val name = running.fileName.toString().removeSuffix(extension).removeSuffix(TRAY_SUFFIX)

    val window: Path = running.resolveSibling("$name$extension")
    val trayFile: Path = running.resolveSibling("$name$TRAY_SUFFIX$extension")
    val tray: Path get() = if (Files.isExecutable(trayFile)) trayFile else window
    val other: Path = if (running == window) trayFile else window

    companion object {
        fun running(): Launchers? = System.getProperty("jpackage.app-path")?.takeIf { it.isNotBlank() }?.let { Launchers(Path.of(it)) }
    }
}
