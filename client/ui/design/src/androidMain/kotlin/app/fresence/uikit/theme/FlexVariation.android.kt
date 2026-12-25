package app.fresence.uikit.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.google_sans_flex
import org.jetbrains.compose.resources.Font

@Composable
internal actual fun flexVariation(weight: FontWeight, settings: FontVariation.Settings): FontFamily {
    val variation = Font(Res.font.google_sans_flex, weight, variationSettings = settings)
    return remember(variation) { FontFamily(variation) }
}
