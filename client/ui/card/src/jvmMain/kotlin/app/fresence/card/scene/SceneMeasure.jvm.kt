package app.fresence.card.scene

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.fresence.uikit.resources.Res
import app.fresence.uikit.theme.flexFamilyOutsideComposition

private val Weights = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

private suspend fun bundledFamily(file: String): FontFamily {
    val bytes = Res.readBytes("font/$file")
    return FontFamily(Weights.map { Font("scene-$file-${it.weight}", bytes, it) })
}

/** The returned measure is safe to call from any thread. */
suspend fun sceneMeasure(): (text: String, face: String) -> Float {
    val faces = FlexFaces.mapValues { (_, face) -> flexFamilyOutsideComposition(face.width, face.weight, face.round) } + mapOf(
        "mono" to bundledFamily("google_sans_code.ttf"),
        "icon" to bundledFamily("material_symbols_rounded.ttf"),
    )
    val measurer = TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr, 0)
    val texts = SceneTexts(measurer, faces, bundledFamily("google_sans.ttf"))
    return { text, face -> synchronized(texts) { texts.widthOf(text, face) } }
}
