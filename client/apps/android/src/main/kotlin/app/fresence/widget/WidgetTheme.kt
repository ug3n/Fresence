@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.widget

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.glance.LocalContext
import androidx.glance.color.ColorProvider
import androidx.glance.unit.ColorProvider
import app.fresence.app
import app.fresence.card.tile.MUTED_ALPHA
import app.fresence.card.tile.tileColors
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalNow
import app.fresence.uikit.minuteOf
import app.fresence.uikit.rememberMinute
import fresence.content.v1.Color as ColorRole

internal val White = ColorProvider(Color.White)

class Tone(
    private val palette: Palette,
    fillOf: (ColorScheme) -> Color,
    private val contentOf: (ColorScheme) -> Color,
    mutedOf: ((ColorScheme) -> Color)? = null,
) {
    val fill: ColorProvider = palette.of(pick = fillOf)
    val content: ColorProvider = palette.of(pick = contentOf)
    val muted: ColorProvider = mutedOf?.let { palette.of(pick = it) } ?: content(MUTED_ALPHA)

    fun content(alpha: Float): ColorProvider = palette.of(alpha, contentOf)
}

class Palette(private val light: ColorScheme, private val dark: ColorScheme) {
    fun of(alpha: Float = 1f, pick: (ColorScheme) -> Color): ColorProvider =
        ColorProvider(day = pick(light).copy(alpha = alpha), night = pick(dark).copy(alpha = alpha))

    fun scheme(night: Boolean): ColorScheme = if (night) dark else light

    fun tile(role: ColorRole?): Tone = Tone(this, { it.tileColors(role).first }, { it.tileColors(role).second })

    val card: Tone = Tone(this, { it.surfaceContainerLow }, { it.onSurface }, { it.outline })

    val onPicture: Tone = Tone(this, { Color.Transparent }, { Color.White })
}

fun palette(context: Context): Palette = Palette(dynamicLightColorScheme(context), dynamicDarkColorScheme(context))

val LocalPalette = staticCompositionLocalOf<Palette> { error("no Palette") }

// Glance composes a picker preview once and waits for every effect to finish, so a preview neither
// collects flows nor shows values that arrive later.
val LocalWidgetPreview = staticCompositionLocalOf { false }

// The shared text helpers read compose-resources, which takes the locale, night mode and density from
// the Compose UI locals, and the clock from LocalNow and LocalMinute; Glance provides none of them.
@Composable
fun WidgetScope(palette: Palette, preview: Boolean = false, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val clock = context.app.widgets.now
    val now = if (preview) remember { mutableStateOf(clock.value) } else clock.collectAsState()
    val minute = if (preview) remember { mutableStateOf(minuteOf(now.value)) } else rememberMinute(now)
    CompositionLocalProvider(
        LocalConfiguration provides context.resources.configuration,
        LocalDensity provides Density(context),
        LocalNow provides now,
        LocalMinute provides minute,
        LocalPalette provides palette,
        LocalWidgetPreview provides preview,
        content = content,
    )
}
