package app.fresence.desktop.windows

import app.fresence.desktop.start.Launchers
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

private const val ICONS = "Control Panel\\NotifyIconSettings"
private const val EXE_PATH = "ExecutablePath"
private const val SHOWN = "IsPromoted"
private const val ENTRY_TRIES = 40
private val ENTRY_PAUSE = 250.milliseconds

internal interface TrayIconSettings {
    fun known(exe: String): Boolean

    // Null while the user never chose.
    fun shown(exe: String): Boolean?

    fun show(exe: String, shown: Boolean)
}

// Windows 11 keeps "show this icon on the taskbar" per exe path, and the app shows one icon from two launchers.
internal class TrayPin(private val own: String, private val other: String, private val settings: TrayIconSettings) {
    // Explorer writes the entry of an exe some time after its first icon was added.
    suspend fun take() {
        repeat(ENTRY_TRIES) {
            if (settings.known(own)) {
                if (settings.shown(own) == null) settings.shown(other)?.let { settings.show(own, it) }
                return
            }
            delay(ENTRY_PAUSE)
        }
    }

    fun give() {
        settings.shown(own)?.let { settings.show(other, it) }
    }

    companion object {
        fun ofRunning(): TrayPin? = Launchers.running()?.let { TrayPin(it.running.toString(), it.other.toString(), ExplorerTrayIcons) }
    }
}

private object ExplorerTrayIcons : TrayIconSettings {
    override fun known(exe: String) = entry(exe) != null

    override fun shown(exe: String) = entry(exe)?.let { currentUserDword(it, SHOWN) }?.let { it != 0 }

    override fun show(exe: String, shown: Boolean) {
        entry(exe)?.let { setCurrentUserDword(it, SHOWN, if (shown) 1 else 0) }
    }

    private fun entry(exe: String): String? = currentUserSubkeys(ICONS).map { "$ICONS\\$it" }
        .firstOrNull { currentUserString(it, EXE_PATH).equals(exe, ignoreCase = true) }
}
