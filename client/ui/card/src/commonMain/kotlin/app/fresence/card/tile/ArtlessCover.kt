package app.fresence.card.tile

import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.graphics.shapes.RoundedPolygon
import com.materialkolor.material3.dynamicColorScheme
import kotlin.random.Random

private const val STICKER_GAP = 0.035f
private const val CHECKER_COLUMNS = 4
private const val CHECKER_SHAPE = 0.72f
private const val CHECKER_HERO = 2.3f
private const val CHECKER_HERO_TURN = 15f
private const val CHECKER_SLIVER = 0.6f
private const val MOSAIC_COLUMNS = 3
private const val MOSAIC_SHAPE = 0.92f
private const val TURN_STEPS = 8

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val CoverShapes: List<Lazy<Path>> = listOf<() -> RoundedPolygon>(
    { MaterialShapes.Cookie9Sided },
    { MaterialShapes.Clover4Leaf },
    { MaterialShapes.Sunny },
    { MaterialShapes.SoftBurst },
    { MaterialShapes.Flower },
    { MaterialShapes.Clover8Leaf },
    { MaterialShapes.Gem },
    { MaterialShapes.Puffy },
    { MaterialShapes.Cookie6Sided },
    { MaterialShapes.Ghostish },
    { MaterialShapes.Heart },
    { MaterialShapes.Boom },
).map { shape -> lazy { shape().normalized().unitPath() } }

private fun threeShapes(random: Random): List<Path> = CoverShapes.shuffled(random).take(3).map { it.value }

private enum class CoverStyle { COLLAGE, CHECKER, MOSAIC }

private class CoverTones(val back: Color, val main: Color, val second: Color, val dot: Color)

private class Spot(val x: Float, val y: Float, val side: Float)

private val Collages = listOf(
    listOf(Spot(0.78f, 0.2f, 1.05f), Spot(0.22f, 0.62f, 0.62f), Spot(0.5f, 0.36f, 0.3f)),
    listOf(Spot(0.2f, 0.18f, 0.95f), Spot(0.82f, 0.55f, 0.7f), Spot(0.62f, 0.2f, 0.28f)),
    listOf(Spot(0.55f, 0.08f, 0.85f), Spot(0.12f, 0.6f, 0.5f), Spot(0.86f, 0.62f, 0.42f)),
)

private class Sticker(val shape: Path, val x: Float, val y: Float, val side: Float, val turn: Float, val color: Color, val gap: Boolean = false)

private class CoverPlan(val back: Color, val stickers: List<Sticker>)

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
fun ArtlessCover(artist: String?, title: String, modifier: Modifier, colorFilter: ColorFilter? = null) {
    val key = artlessKey(artist, title)
    val plan = remember(key) { coverPlan(key) }
    Spacer(
        modifier.drawWithCache {
            val side = size.minDimension
            val gap = Stroke(side * STICKER_GAP)
            val placed = plan.stickers.map { it to it.shape.placed(Offset(size.width * it.x, size.height * it.y), side * it.side, it.turn) }
            onDrawBehind {
                drawRect(plan.back, colorFilter = colorFilter)
                placed.forEach { (sticker, path) ->
                    if (sticker.gap) drawPath(path, plan.back, style = gap, colorFilter = colorFilter)
                    drawPath(path, sticker.color, colorFilter = colorFilter)
                }
            }
        },
    )
}

private fun coverPlan(key: String): CoverPlan {
    val scheme = dynamicColorScheme(seedColor = artlessSeed(key), isDark = false)
    val tones = CoverTones(scheme.primaryFixedDim, scheme.primary, scheme.tertiary, scheme.onPrimaryContainer)
    val random = Random(key.hashCode())
    val stickers = when (CoverStyle.entries[random.nextInt(CoverStyle.entries.size)]) {
        CoverStyle.COLLAGE -> collage(random, tones)
        CoverStyle.CHECKER -> checker(random, tones)
        CoverStyle.MOSAIC -> mosaic(random, tones)
    }
    return CoverPlan(tones.back, stickers)
}

private fun collage(random: Random, tones: CoverTones): List<Sticker> {
    val shapes = threeShapes(random)
    val colors = listOf(tones.main, tones.second, tones.dot)
    return Collages[random.nextInt(Collages.size)].mapIndexed { i, spot ->
        Sticker(shapes[i], spot.x, spot.y, spot.side, random.nextInt(TURN_STEPS) * 45f, colors[i], gap = i > 0)
    }
}

private fun checker(random: Random, tones: CoverTones): List<Sticker> {
    val (first, second, hero) = threeShapes(random)
    val step = 1f / CHECKER_COLUMNS
    val heroCenter = Offset(step * (random.nextInt(2) * 2 + 1f), step)
    val hidden = step * (CHECKER_HERO + CHECKER_SHAPE * CHECKER_SLIVER) / 2

    @Suppress("ktlint:standard:max-line-length")
    val grid = (0 until CHECKER_COLUMNS * CHECKER_COLUMNS).mapNotNull { i ->
        val row = i / CHECKER_COLUMNS
        val col = i % CHECKER_COLUMNS
        val center = Offset(step * (col + 0.5f), step * (row + 0.5f))
        val odd = (row + col) % 2 == 1
        Sticker(if (odd) second else first, center.x, center.y, step * CHECKER_SHAPE, if (odd) 45f else 0f, tones.main).takeIf {
            (center - heroCenter).getDistance() >
                hidden
        }
    }
    return grid + Sticker(hero, heroCenter.x, heroCenter.y, step * CHECKER_HERO, CHECKER_HERO_TURN, tones.second, gap = true)
}

private fun mosaic(random: Random, tones: CoverTones): List<Sticker> {
    val shapes = threeShapes(random)
    val colors = listOf(tones.main, tones.second, tones.dot)
    val step = 1f / MOSAIC_COLUMNS
    return (0 until MOSAIC_COLUMNS * MOSAIC_COLUMNS).map { i ->
        val row = i / MOSAIC_COLUMNS
        val col = i % MOSAIC_COLUMNS
        val n = (row * 2 + col) % shapes.size
        Sticker(shapes[n], step * (col + 0.5f), step * (row + 0.5f), step * MOSAIC_SHAPE, (row + col) * 30f, colors[(n + row) % colors.size])
    }
}

internal fun RoundedPolygon.unitPath(): Path = Path().apply {
    cubics.firstOrNull()?.let { moveTo(it.anchor0X, it.anchor0Y) }
    cubics.forEach { cubicTo(it.control0X, it.control0Y, it.control1X, it.control1Y, it.anchor1X, it.anchor1Y) }
    close()
}

internal fun Path.placed(center: Offset, side: Float, turn: Float): Path = Path().also { path ->
    path.addPath(this)
    path.transform(
        Matrix().apply {
            translate(center.x, center.y)
            rotateZ(turn)
            scale(side, side)
            translate(-0.5f, -0.5f)
        },
    )
}
