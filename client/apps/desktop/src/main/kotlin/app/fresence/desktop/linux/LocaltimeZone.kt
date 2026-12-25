package app.fresence.desktop.linux

import app.fresence.desktop.ZoneSource
import kotlinx.datetime.TimeZone
import java.nio.file.Files
import java.nio.file.Path

private const val ZONEINFO_DIR = "zoneinfo/"
private val LocaltimeLink = Path.of("/etc/localtime")

internal object LocaltimeZone : ZoneSource {
    override fun current(): TimeZone? {
        if (System.getenv("TZ") != null) return null
        return zoneIdOfLocaltimeLink(Files.readSymbolicLink(LocaltimeLink).toString())?.let(TimeZone::of)
    }
}

internal fun zoneIdOfLocaltimeLink(target: String): String? = target.substringAfter(ZONEINFO_DIR, "").ifEmpty { null }
