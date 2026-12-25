package app.fresence.card.scene

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.materialkolor.hct.Hct
import kotlin.math.abs

private val named = mapOf(
    "red" to 25,
    "orange" to 58,
    "yellow" to 98,
    "green" to 145,
    "teal" to 188,
    "blue" to 255,
    "indigo" to 282,
    "purple" to 312,
    "pink" to 355,
)

private const val DEGREES = "hue"
private const val CHROMA = 64.0
private const val YELLOW = 98f
private const val OLIVE_REACH = 45f
private const val OLIVE_TURN = 20f

/** The hue of the darker tones: a dark yellow is olive, so the hues around it lean to orange. */
private fun deep(hue: Int): Double = hue - OLIVE_TURN * (1f - abs(hue - YELLOW) / OLIVE_REACH).coerceAtLeast(0f).toDouble()

private fun vivid(hue: Double, tone: Double) = Color(Hct.from(hue, CHROMA, tone).toInt())

private class HueColors(val main: Color, val onMain: Color, val container: Color, val onContainer: Color)

private fun light(hue: Int) =
    HueColors(vivid(deep(hue), tone = 48.0), vivid(deep(hue), tone = 99.0), vivid(hue.toDouble(), tone = 90.0), vivid(deep(hue), tone = 20.0))

private fun dark(hue: Int) =
    HueColors(vivid(hue.toDouble(), tone = 80.0), vivid(deep(hue), tone = 15.0), vivid(deep(hue), tone = 28.0), vivid(hue.toDouble(), tone = 93.0))

private val lightHues = arrayOfNulls<HueColors>(360)
private val darkHues = arrayOfNulls<HueColors>(360)

private fun degreesOf(name: String): Int? = named[name] ?: name.takeIf { it.startsWith(DEGREES) }?.drop(DEGREES.length)?.toIntOrNull()?.takeIf { it in 0..359 }

/** `yellow`, `onYellow`, `yellowContainer` and `onYellowContainer` like the four of a theme role, `hue98` for any other hue; the same in every theme of one lightness. */
internal fun hueRole(name: String, colors: ColorScheme): Color? {
    val contained = name.endsWith("Container")
    val base = name.removeSuffix("Container")
    val on = base.startsWith("on") && base.getOrNull(2)?.isUpperCase() == true
    val degrees = degreesOf(if (on) base.drop(2).replaceFirstChar(Char::lowercaseChar) else base) ?: return null
    val night = colors.surface.luminance() < 0.5f
    val known = if (night) darkHues else lightHues
    val hue = known[degrees] ?: (if (night) dark(degrees) else light(degrees)).also { known[degrees] = it }
    return when {
        on && contained -> hue.onContainer
        on -> hue.onMain
        contained -> hue.container
        else -> hue.main
    }
}
