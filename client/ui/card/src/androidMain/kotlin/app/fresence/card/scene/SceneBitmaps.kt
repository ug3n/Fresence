package app.fresence.card.scene

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.fresence.uikit.theme.assetFamily
import app.fresence.uikit.theme.assetFlexFamily
import fresence.content.v1.Scene as WireScene

class SceneBitmaps(context: Context) {
    private val texts = SceneTexts(
        TextMeasurer(createFontFamilyResolver(context), Density(1f), LayoutDirection.Ltr, cacheSize = 0),
        FlexFaces.mapValues { (_, face) -> assetFlexFamily(context, face.width, face.weight, face.round) } + mapOf(
            "mono" to assetFamily(context, "google_sans_code"),
            "icon" to assetFamily(context, "material_symbols_rounded", listOf(FontWeight.Normal)),
        ),
        cyrillic = assetFamily(context, "google_sans"),
    )

    @Synchronized
    fun draw(wire: WireScene, colors: ColorScheme, width: Int, height: Int, corner: Float, wallMs: Long): Bitmap? {
        val scene = sceneOf(wire) ?: return null
        val player = ScenePlayer(texts)
        player.show(scene, colors, wallMs, animate = false)
        player.step(0f, awake = true, wallMs = wallMs)
        return player.drawCell(width, height, corner).asAndroidBitmap()
    }
}
