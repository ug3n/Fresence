package app.fresence.desktop.tileagent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.card.scene.SceneStill
import app.fresence.card.scene.sceneOf
import app.fresence.card.scene.sceneSpan
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.RoundedTileRadius
import app.fresence.card.tile.providesWithMedia
import app.fresence.client.tiles.TileGuide
import app.fresence.client.tiles.TileInput
import app.fresence.client.tiles.TileResult
import app.fresence.client.tiles.TileRunner
import app.fresence.media.StillDrawing
import fresence.content.v1.TileArt
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.util.Base64
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.fail
import kotlin.time.Duration.Companion.seconds

private const val NOW = 1_766_400_000_000L
private const val PACKS = "app/fresence/client/tiles/styles"
private const val REPORT = "TEST-app.fresence.desktop.tileagent.StyleSamplesTest.xml"
private const val SHEET_WIDE = 640
private const val SHEET_TALL = 488
private const val SCALE = 1.5f
private const val QUALITY = 70
private val qualityUnderPackCap = mapOf("manga@1" to 45)
private const val ROWS = 3
private const val ROW_TOP = 8
private const val ROW_STEP = 160
private const val BLOCK = 8
private const val BLOCK_TOLERANCE = 6f / 255

private class Place(val x: Int, val y: Int, val cols: Int, val rows: Int)

private val places = listOf(Place(4, 0, 4, 2), Place(324, 0, 2, 2), Place(484, 0, 2, 1), Place(484, 80, 1, 1))

private fun resourceText(path: String): String? = StyleSamplesTest::class.java.getResource("/$path")?.readText()

private suspend fun tiles(style: String, samples: String, sheet: String): List<Pair<Place, TileArt>> {
    val helpers = checkNotNull(resourceText("$PACKS/$style/kit.js")).substringBeforeLast("return {")
    return (0 until ROWS).flatMap { row ->
        val code = "tile({ name: 'T', style: '$style', look: 'own', sample: {}, render: t => {\n" +
            "$helpers\n$samples\nreturn $sheet[$row](t); } });"
        val runner = TileRunner("a", code, runBudget = 30.seconds)
        places.map { place ->
            val drawn = runner.draw(TileInput(place.cols, place.rows, NOW))
            val art = assertIs<TileResult.Ok<TileArt>>(drawn, "$style $sheet $row: $drawn").value
            Place(place.x, ROW_TOP + row * ROW_STEP + place.y, place.cols, place.rows) to art
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private suspend fun webp(tiles: List<Pair<Place, TileArt>>, quality: Int): ByteArray {
    val still = StillDrawing()
    val scene = ImageComposeScene((SHEET_WIDE * SCALE).toInt(), (SHEET_TALL * SCALE).toInt(), Density(SCALE)) {
        val ambient = remember { CardAmbient(still = still) }
        CompositionLocalProvider(*LocalCardAmbient providesWithMedia ambient) {
            MaterialTheme(colorScheme = tileSchemes.getValue("light")) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                    for ((place, art) in tiles) {
                        val drawing = checkNotNull(sceneOf(art.sizes.single().scene!!, art.outlines, art.glyphs))
                        val at = Modifier.offset(place.x.dp, place.y.dp)
                            .size(sceneSpan(place.cols).dp, sceneSpan(place.rows).dp)
                        SceneStill(drawing, at.clip(RoundedCornerShape(RoundedTileRadius)))
                    }
                }
            }
        }
    }
    val png = try {
        scene.settledPng(still)
    } finally {
        scene.close()
    }
    return Image.makeFromEncoded(png).use { checkNotNull(it.encodeToData(EncodedImageFormat.WEBP, quality)).bytes }
}

private fun pixels(encoded: ByteArray): PixelMap = Image.makeFromEncoded(encoded).use { it.toComposeImageBitmap().toPixelMap() }

private fun looksTheSame(one: PixelMap, other: PixelMap): Boolean {
    if (one.width != other.width || one.height != other.height) return false
    return (0 until one.height step BLOCK).all { top ->
        (0 until one.width step BLOCK).all { left ->
            var red = 0f
            var green = 0f
            var blue = 0f
            var count = 0
            for (y in top until minOf(top + BLOCK, one.height)) {
                for (x in left until minOf(left + BLOCK, one.width)) {
                    val a = one[x, y]
                    val b = other[x, y]
                    red += a.red - b.red
                    green += a.green - b.green
                    blue += a.blue - b.blue
                    count++
                }
            }
            maxOf(abs(red), abs(green), abs(blue)) / count <= BLOCK_TOLERANCE
        }
    }
}

class StyleSamplesTest {
    @Test
    fun theSamplePicturesOfAPackAreWhatItsKitDraws() = runBlocking {
        val stale = TileGuide.styles.flatMap { style ->
            val samples = resourceText("styles/$style/samples.js") ?: return@flatMap emptyList()
            val stored = TileGuide.samples(style).associateBy { it.sheet.name.lowercase() }
            listOf("looks", "subjects").mapNotNull { sheet ->
                val drawn = webp(tiles(style, samples, sheet), qualityUnderPackCap[style] ?: QUALITY)
                val kept = stored[sheet]?.webp
                if (kept != null && looksTheSame(pixels(kept), pixels(drawn))) return@mapNotNull null
                // A build on another host brings back only the reports of its tests.
                println("SAMPLE $style $sheet ${Base64.getEncoder().encodeToString(drawn)}")
                "rg -o 'SAMPLE $style $sheet [A-Za-z0-9+/=]+' $REPORT | cut -d' ' -f4 | base64 -d > " +
                    "$PACKS/$style/samples/$sheet.webp, under the resources of :core"
            }
        }
        if (stale.isNotEmpty()) fail("the kit draws differently from its samples, take the new ones from the report:\n${stale.joinToString("\n")}")
    }
}
