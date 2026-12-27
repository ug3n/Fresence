package app.fresence.uikit.theme

import android.content.Context
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.fresence.uikit.resources.Res
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val ASSETS = "file:///android_asset/"
private const val LETTERS = "Fresence 0:00"
private const val SYMBOL = "check"

// Compose keeps loaded typefaces per process, by the asset path and the variation, so the first frame finds these.
suspend fun warmFonts(context: Context) = withContext(Dispatchers.Default) {
    val resolver = createFontFamilyResolver(context)
    val measurer = TextMeasurer(resolver, Density(context), LayoutDirection.Ltr)
    val sans = FontFamily(BundledWeights.map { assetFont(context, "google_sans", it) })
    val symbols = FontFamily(assetFont(context, "material_symbols_rounded", FontWeight.Normal))
    resolver.preload(sans)
    resolver.preload(symbols)
    BundledWeights.forEach { measurer.measure(LETTERS, TextStyle(fontFamily = sans, fontWeight = it)) }
    measurer.measure(SYMBOL, TextStyle(fontFamily = symbols))
}

private fun assetFont(context: Context, name: String, weight: FontWeight) = Font(
    Res.getUri("font/$name.ttf").removePrefix(ASSETS),
    context.assets,
    weight,
    variationSettings = FontVariation.Settings(weight, FontStyle.Normal),
)
