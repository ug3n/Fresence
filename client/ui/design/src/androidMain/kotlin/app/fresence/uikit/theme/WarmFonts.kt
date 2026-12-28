package app.fresence.uikit.theme

import android.content.Context
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val LETTERS = "Fresence 0:00"
private const val SYMBOL = "check"

// Compose keeps loaded typefaces per process, by the asset path and the variation, so the first frame finds these.
suspend fun warmFonts(context: Context) = withContext(Dispatchers.Default) {
    val resolver = createFontFamilyResolver(context)
    val measurer = TextMeasurer(resolver, Density(context), LayoutDirection.Ltr)
    val sans = assetFamily(context, "google_sans")
    val symbols = assetFamily(context, "material_symbols_rounded", listOf(FontWeight.Normal))
    resolver.preload(sans)
    resolver.preload(symbols)
    BundledWeights.forEach { measurer.measure(LETTERS, TextStyle(fontFamily = sans, fontWeight = it)) }
    measurer.measure(SYMBOL, TextStyle(fontFamily = symbols))
}
