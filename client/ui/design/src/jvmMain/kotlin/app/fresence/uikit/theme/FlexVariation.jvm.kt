package app.fresence.uikit.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Typeface
import app.fresence.uikit.resources.Res
import org.jetbrains.skia.Data
import org.jetbrains.skia.FontMgr
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import org.jetbrains.skia.FontVariation as SkiaVariation
import org.jetbrains.skia.Typeface as SkiaTypeface

// The resources library keeps the whole 4 MB file on the heap and again in native memory for every axis setting;
// Skia's clones share the bytes of the typeface they come from.
private val FlexTypeface: SkiaTypeface by lazy {
    val bytes = URI(Res.getUri("font/google_sans_flex.ttf")).toURL().openStream().use { it.readBytes() }
    checkNotNull(FontMgr.default.makeFromData(Data.makeFromBytes(bytes))) { "bundled_font_unreadable" }
}

private val Families = ConcurrentHashMap<FontVariation.Settings, FontFamily>()

@Composable
internal actual fun flexVariation(weight: FontWeight, settings: FontVariation.Settings): FontFamily = flexClone(settings)

fun flexFamilyOutsideComposition(width: Float, weight: Int, round: Float = 0f): FontFamily = flexClone(flexSettings(width, weight, round))

private fun flexClone(settings: FontVariation.Settings): FontFamily = Families.computeIfAbsent(settings) {
    val variations = settings.settings.map { SkiaVariation(it.axisName, it.toVariationValue(null)) }
    FontFamily(Typeface(FlexTypeface.makeClone(variations.toTypedArray()), alias = "google_sans_flex $variations"))
}
