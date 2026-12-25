package app.fresence.card.sky

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.util.lerp

private const val COLD_HUE = 216f
private const val HOT_HUE = 25.2f
private const val TONE_SATURATION = 0.85f
private const val MAX_TONE_LIGHTNESS = 0.62f
private const val DARK_MAX_TONE_LIGHTNESS = 0.4f
private const val TONE_WASH_ALPHA = 0.48f
private const val LIGHT_THEME_NIGHT_FADE = 0.85f
private const val RAINBOW_ALPHA = 0.2f
private const val LIGHT_THEME_RAINBOW_ALPHA = 0.13f
private const val RAINBOW_INNER_GLOW_ALPHA = 0.06f
private val RainbowHues = listOf(0f, 28f, 52f, 130f, 205f, 265f)
private const val FREEZING_HUE = 205f
private const val SLEET_HUE = 208f
private const val SLEET_TINT = 0.55f
private const val CLOUD_BASE_TONE = 0.45f
private const val NIGHT_BANK_LIT = 0.78f
private const val NIGHT_BANK_SHADE = 0.35f

private fun hslLightness(c: Color): Float = (maxOf(c.red, c.green, c.blue) + minOf(c.red, c.green, c.blue)) / 2

private fun Color.fade(by: Float): Color = copy(alpha = alpha * (1 - by))

internal class SkyColors(content: Color, primary: Color, inversePrimary: Color, scrim: Color, warmth: Float) {
    val darkTheme = content.luminance() > 0.5f
    private val pastelPrimary = if (darkTheme) primary else inversePrimary
    private val ink = if (darkTheme) content else Color.White
    private val toneLightness = minOf(hslLightness(pastelPrimary), if (darkTheme) DARK_MAX_TONE_LIGHTNESS else MAX_TONE_LIGHTNESS)
    val hotTone = Color.hsl(HOT_HUE, TONE_SATURATION, toneLightness)
    private val coldTone = Color.hsl(COLD_HUE, TONE_SATURATION, toneLightness)
    val toneWash = lerp(coldTone, hotTone, warmth).copy(alpha = TONE_WASH_ALPHA)
    val nightWash = scrim.fade(if (darkTheme) 0.45f else LIGHT_THEME_NIGHT_FADE)
    val sun = ink.fade(0.05f)
    val moon = ink.fade(0.1f)
    val earthshine = ink.fade(0.85f)
    val star = ink.fade(0.25f)
    val hail = ink.fade(0.05f)
    val snow = ink.fade(0.1f)
    val sleet = lerp(snow, Color.hsl(SLEET_HUE, 0.45f, if (darkTheme) 0.8f else 0.9f).copy(alpha = snow.alpha), SLEET_TINT)
    val fog = ink.fade(0.82f)
    val flash = ink
    val rainbow = RainbowHues.map { Color.hsl(it, 0.8f, if (darkTheme) 0.72f else 0.58f, if (darkTheme) RAINBOW_ALPHA else LIGHT_THEME_RAINBOW_ALPHA) }
    val rainbowInside = ink.fade(1 - RAINBOW_INNER_GLOW_ALPHA)
    private val toneSolid = lerp(coldTone, hotTone, warmth)
    private val cloudBase = if (darkTheme) lerp(scrim.copy(alpha = 1f), toneSolid, CLOUD_BASE_TONE) else Color.White
    private val cloudInk = if (darkTheme) ink else lerp(toneSolid, scrim.copy(alpha = 1f), CLOUD_BASE_TONE)

    private fun bankInk(near: Boolean, lit: Boolean, heavy: Float, night: Boolean): Float = if (darkTheme) {
        val day = when {
            near && lit -> 0.84f
            near -> 0.32f
            lit -> 0.62f
            else -> 0.28f
        } - heavy * if (lit) 0.3f else 0.14f
        day * if (night) (if (lit) NIGHT_BANK_LIT else NIGHT_BANK_SHADE) else 1f
    } else {
        when {
            near && lit -> 0f
            near -> 0.26f
            lit -> 0.06f
            else -> 0.22f
        } + heavy * 0.2f + if (night) (if (lit) 0.16f else 0.3f) else 0f
    }

    fun bankTone(near: Boolean, lit: Boolean, heavy: Float, night: Float): Color {
        val k = lerp(bankInk(near, lit, heavy, night = false), bankInk(near, lit, heavy, night = true), night)
        return lerp(cloudBase, cloudInk, k.coerceIn(0f, 1f))
    }

    val rain = if (darkTheme) ink.fade(0.3f) else cloudInk.fade(0.45f)
    val drizzle = if (darkTheme) ink.fade(0.45f) else cloudInk.fade(0.55f)
    val freezing = if (darkTheme) Color.hsl(FREEZING_HUE, 0.85f, 0.86f) else Color.hsl(FREEZING_HUE + 10f, 0.8f, 0.32f, 0.9f)
    val glint = if (darkTheme) Color.hsl(FREEZING_HUE, 0.9f, 0.93f, 0.9f) else Color.White.copy(alpha = 0.95f)
}
