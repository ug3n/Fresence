package app.fresence.desktop.steam

import app.fresence.desktop.windows.currentUserDword
import app.fresence.desktop.windows.currentUserString
import app.fresence.desktop.windows.processImage
import java.nio.file.Path
import kotlin.time.Clock

private const val STEAM_KEY = """Software\Valve\Steam"""
private const val ACTIVE_PROCESS_KEY = """$STEAM_KEY\ActiveProcess"""
private const val STEAM_EXE = "steam.exe"

internal class WindowsSteam(
    private val dword: (key: String, name: String) -> Int? = ::currentUserDword,
    private val string: (key: String, name: String) -> String? = ::currentUserString,
    private val processImage: (pid: Int) -> String? = ::processImage,
    private val clock: Clock = Clock.System,
) : SteamPlatform {
    private val running = FirstSeen()

    override fun roots(): List<Path> = listOfNotNull(string(STEAM_KEY, "SteamPath")?.takeIf { it.isNotEmpty() }?.let { Path.of(it).normalize() })

    override fun session(): SteamSession? = running.observe(if (steamRunning()) runningAppId() else 0, clock.now())

    // A crashed client leaves RunningAppID and ActiveProcess\pid behind, so the pid is checked.
    // Anything this cannot answer reads as running: a missing key is an install we do not recognise.
    internal fun steamRunning(): Boolean {
        val pid = dword(ACTIVE_PROCESS_KEY, "pid") ?: return true
        if (pid == 0) return false
        return processImage(pid)?.substringAfterLast('\\')?.substringAfterLast('/').equals(STEAM_EXE, ignoreCase = true)
    }

    private fun runningAppId(): Int = dword(STEAM_KEY, "RunningAppID")?.takeIf { it > 0 } ?: 0
}
