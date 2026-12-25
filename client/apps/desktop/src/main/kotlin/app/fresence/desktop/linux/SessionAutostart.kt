package app.fresence.desktop.linux

import app.fresence.desktop.ProcessLog
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

// Hypridle's and waybar's recipe: the compositor may start the target before the display reaches systemd.
private val RETRY = """
    [Unit]
    StartLimitIntervalSec=60
    StartLimitBurst=3

    [Service]
    Restart=on-failure
    RestartSec=2
""".trimIndent() + "\n"

// A session that reaches graphical-session.target without xdg-desktop-autostart.target still has the unit
// systemd generates from the entry, so wanting that unit keeps the entry the only switch: Hidden=true
// generates none, and a desktop that runs the entry itself starts the same unit once.
internal fun followFromSession(entry: Path, enabled: Boolean): Boolean {
    val unit = "app-${entry.fileName.toString().removeSuffix(".desktop")}@autostart.service"
    val units = entry.parent.resolveSibling("systemd").resolve("user")
    val link = units.resolve("graphical-session.target.wants").resolve(unit)
    val retry = units.resolve("$unit.d").resolve("fresence.conf")
    return try {
        if (enabled) {
            Files.createDirectories(retry.parent)
            Files.writeString(retry, RETRY)
            Files.createDirectories(link.parent)
            if (!Files.exists(link, LinkOption.NOFOLLOW_LINKS)) Files.createSymbolicLink(link, Path.of("..", unit))
        } else {
            Files.deleteIfExists(link)
            Files.deleteIfExists(retry)
        }
        true
    } catch (e: IOException) {
        ProcessLog.warn("desktop_autostart_link_failed", cause = e)
        false
    }
}
