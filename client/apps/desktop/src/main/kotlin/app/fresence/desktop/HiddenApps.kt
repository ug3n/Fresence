package app.fresence.desktop

import app.fresence.desktop.windows.playerName
import app.fresence.protocol.HelperApp
import java.io.File

private val PATH_SEPARATORS = charArrayOf('\\', '/')

internal class HiddenApps(chosen: List<String>, installed: List<HelperApp>) {
    private val ids = chosen.filter { it.isNotEmpty() }.map { it.lowercase() }.toSet()
    private val exes: Set<String>
    private val exeNames: Set<String>
    val players: Set<String>

    init {
        val hiddenExes = installed.filter { it.id.lowercase() in ids }.mapNotNull { app -> app.exe?.takeIf { it.isNotEmpty() } }
        exes = hiddenExes.map { it.lowercase() }.toSet()
        exeNames = hiddenExes.map(::exeName).toSet()
        players = (chosen.filter { it.isNotEmpty() } + hiddenExes).map(::playerName).filter { it.isNotEmpty() }.toSet()
    }

    fun hidesWindow(appId: String, exe: String): Boolean = appId.isNotEmpty() && appId.lowercase() in ids || exe.isNotEmpty() && exe.lowercase() in exes

    // SMTC reports a desktop app without its own AppUserModelID by its exe name, sometimes by its full path.
    fun hidesMedia(sourceAppId: String): Boolean {
        if (sourceAppId.isEmpty()) return false
        val lower = sourceAppId.lowercase()
        return lower in ids || lower in exes || exeName(sourceAppId) in exeNames
    }

    companion object {
        val NONE = HiddenApps(emptyList(), emptyList())
    }
}

internal fun exeName(path: String): String = path.substring(path.lastIndexOfAny(PATH_SEPARATORS) + 1).lowercase().removeSuffix(".exe")

internal fun installedAppsOf(apps: List<HelperApp>, installDir: String?): List<HelperApp> =
    apps.filter { it.id.isNotEmpty() && it.label.isNotEmpty() && !isOwn(it.exe, installDir) }
        .distinctBy { it.id }
        .sortedBy { it.label.lowercase() }

private fun isOwn(exe: String?, installDir: String?): Boolean {
    if (exe == null || installDir.isNullOrEmpty() || exe.length <= installDir.length) return false
    return exe.regionMatches(0, installDir, 0, installDir.length, ignoreCase = true) && exe[installDir.length] in PATH_SEPARATORS
}

internal fun ownInstallDir(): String? = System.getProperty(LAUNCHER_PROPERTY)?.takeIf { it.isNotBlank() }?.let { File(it).parent }
