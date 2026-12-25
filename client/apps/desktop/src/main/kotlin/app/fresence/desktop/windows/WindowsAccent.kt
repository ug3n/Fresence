package app.fresence.desktop.windows

import androidx.compose.ui.graphics.Color
import app.fresence.desktop.AccentSource

private const val DWM_KEY = """Software\Microsoft\Windows\DWM"""

internal object WindowsAccent : AccentSource {
    override fun current(): Color? = currentUserDword(DWM_KEY, "AccentColor")?.let(::accentOf)
}

// DWM stores the accent as 0xAABBGGRR.
internal fun accentOf(abgr: Int): Color = Color(red = abgr and 0xFF, green = abgr shr 8 and 0xFF, blue = abgr shr 16 and 0xFF)
