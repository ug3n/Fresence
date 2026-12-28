package app.fresence.uikit.theme

import android.content.Context
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import app.fresence.uikit.resources.Res

private const val ASSETS = "file:///android_asset/"

fun assetFamily(context: Context, name: String, weights: List<FontWeight> = BundledWeights): FontFamily =
    FontFamily(weights.map { assetFont(context, name, it, FontVariation.Settings(it, FontStyle.Normal)) })

fun assetFlexFamily(context: Context, width: Float, weight: Int, round: Float): FontFamily =
    FontFamily(assetFont(context, "google_sans_flex", FontWeight(weight), flexSettings(width, weight, round)))

private fun assetFont(context: Context, name: String, weight: FontWeight, settings: FontVariation.Settings) =
    Font(Res.getUri("font/$name.ttf").removePrefix(ASSETS), context.assets, weight, variationSettings = settings)
