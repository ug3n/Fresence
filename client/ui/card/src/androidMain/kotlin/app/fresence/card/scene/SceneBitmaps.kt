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

class SceneCell(val bitmap: Bitmap, val taps: List<CellTap>, val spoken: String, val whole: Boolean)

/** [leastTap] is the smallest side of a tap area in pixels. */
class CellRequest(val scene: Scene, val colors: ColorScheme, val width: Int, val height: Int, val corner: Float, val leastTap: Float, val wallMs: Long)

class SceneBitmaps(private val context: Context) {
    private val texts = SceneTexts(
        TextMeasurer(createFontFamilyResolver(context), Density(1f), LayoutDirection.Ltr, cacheSize = 0),
        FlexFaces.mapValues { (_, face) -> assetFlexFamily(context, face.width, face.weight, face.round) } + mapOf(
            "mono" to assetFamily(context, "google_sans_code"),
            "icon" to assetFamily(context, "material_symbols_rounded", listOf(FontWeight.Normal)),
        ),
        cyrillic = assetFamily(context, "google_sans"),
    )

    @Synchronized
    fun widthOf(text: String, face: String): Float = texts.widthOf(text, face)

    /** What there is at once: a canvas with no picture in memory is left empty and the cell is not [SceneCell.whole]. */
    @Synchronized
    fun draw(request: CellRequest): SceneCell = Opened(request).use { it.cell() }

    /** [draw] once every canvas is replayed. */
    suspend fun replayed(request: CellRequest): SceneCell {
        val opened = synchronized(this) { Opened(request) }
        return opened.use { it.canvases.replayed { synchronized(this) { it.cell() } } }
    }

    private inner class Opened(private val request: CellRequest) : AutoCloseable {
        private val player = ScenePlayer(texts).apply {
            show(request.scene, request.colors, request.wallMs, animate = false)
            step(0f, awake = true, wallMs = request.wallMs)
        }
        val canvases = CellCanvases(player, request.scene, request.colors) { processHost(context) }

        fun cell(): SceneCell = with(request) {
            val drawn = player.drawCell(width, height, corner)
            val taps = drawn.taps(scene, texts::widthOf, wallMs, leastTap)
            SceneCell(drawn.image.asAndroidBitmap(), taps, scene.spoken(wallMs), canvases.whole)
        }

        override fun close() = canvases.close()
    }
}
