package app.fresence.desktop.linux

import app.fresence.desktop.LAUNCHER_PROPERTY
import app.fresence.desktop.ProcessLog
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

private const val CLI_NAME = "fresence"
private const val LAUNCHER_LINK_NAME = "fresence-desktop"

// For installs older than the command: self-update swaps the app directory only, so install.sh never linked it.
internal fun ensureCliLink(
    binDir: Path = Path.of(System.getProperty("user.home"), ".local", "bin"),
    launcher: Path? = System.getProperty(LAUNCHER_PROPERTY)?.takeIf { it.isNotBlank() }?.let(Path::of),
    resources: Path? = System.getProperty("compose.application.resources.dir")?.let(Path::of),
): Boolean {
    val cli = resources?.resolve(CLI_NAME)?.takeIf(Files::isExecutable) ?: return false
    val link = binDir.resolve(CLI_NAME)
    return try {
        when {
            Files.exists(link, NOFOLLOW_LINKS) -> Files.isSymbolicLink(link) && Files.readSymbolicLink(link) == cli
            launcher == null || !isLinkTo(binDir.resolve(LAUNCHER_LINK_NAME), launcher) -> false
            else -> {
                Files.createSymbolicLink(link, cli)
                true
            }
        }
    } catch (e: IOException) {
        ProcessLog.warn("desktop_cli_link_failed", cause = e)
        false
    }
}

private fun isLinkTo(link: Path, target: Path): Boolean = Files.isSymbolicLink(link) && Files.exists(link) && Files.isSameFile(link, target)
