package app.fresence.desktop.doctor

import app.fresence.desktop.os.HostOs
import java.io.File

private val OS_RELEASE = listOf(File("/etc/os-release"), File("/usr/lib/os-release"))
private val DISTRIBUTION_ID = Regex("[a-z0-9._-]+")

internal fun systemName(os: String = HostOs.reportedName, releases: List<File> = OS_RELEASE): String {
    val release = releases.firstOrNull { it.canRead() } ?: return os
    val id = release.readLines().firstOrNull { it.startsWith("ID=") }?.removePrefix("ID=")?.trim('"', '\'', ' ')
    return if (id != null && DISTRIBUTION_ID.matches(id)) "$os ($id)" else os
}
