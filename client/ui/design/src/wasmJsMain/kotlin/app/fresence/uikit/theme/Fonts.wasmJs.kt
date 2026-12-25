package app.fresence.uikit.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.FontFamily
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.google_sans
import app.fresence.uikit.resources.google_sans_code
import app.fresence.uikit.resources.material_symbols_rounded
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.preloadFont

@OptIn(ExperimentalResourceApi::class)
@Composable
fun bundledFontsLoaded(): Boolean {
    val families = listOf(Res.font.google_sans, Res.font.google_sans_code).flatMap { font -> BundledWeights.map { preloadFont(font, it) } }
    val symbols = preloadFont(Res.font.material_symbols_rounded)
    return (families + symbols).all { it.value != null } && FlexTypeface.loaded
}

@OptIn(ExperimentalResourceApi::class)
@Composable
fun preloadedSymbols(): FontFamily? {
    val font by preloadFont(Res.font.material_symbols_rounded)
    return remember(font) { font?.let { FontFamily(it) } }
}
