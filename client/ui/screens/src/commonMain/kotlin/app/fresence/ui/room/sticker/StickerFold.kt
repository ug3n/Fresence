package app.fresence.ui.room.sticker

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import app.fresence.card.sticker.StickerLooks
import app.fresence.card.sticker.StickerMechanic
import app.fresence.card.sticker.stickerLook
import app.fresence.card.sticker.stickerRim
import fresence.content.v1.Paper
import fresence.content.v1.StickerShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private const val FOLD_REST = 0.055f
private const val FOLD_MIN = 0.012f
private const val FOLD_WIDE = 0.028f
private const val CHORD_REST = 0.17f
private const val FOLD_SHADOW_ALPHA = 0.24f
private const val FOLD_EDGE_ALPHA = 0.16f
private const val QUADRANT_FROM = -1.05f
private const val QUADRANT_TO = -0.52f
private const val BISECTIONS = 24
private const val FLAT_PX = 0.5f
private const val SHADE_SPAN = 0.25f
private const val SHADE_REACH = 0.6f
private const val CREASE_ALPHA = 0.28f
private const val CREASE_FADE_AT = 0.35f
private const val CREASE_FADE_ALPHA = 0.06f
private const val FLAP_SHINE_ALPHA = 0.10f
private const val LIFTED_SHADOW = 0.02f
private const val LIFTED_SHADOW_STEPS = 3
private const val LIFTED_SHADOW_ALPHA = 0.08f
private val Centre = Offset(0.5f, 0.5f)

internal class StickerEdge(private val rim: List<Offset>) {
    val dir: Offset
    val reach: Float
    val fold: Float

    init {
        val quadrant = rim.filter { atan2(Centre.y - it.y, it.x - Centre.x) in QUADRANT_FROM..QUADRANT_TO }
        val tip = (quadrant.maxByOrNull { (it - Centre).getDistance() } ?: (Centre + Offset(0.35f, 0.35f))) - Centre
        dir = tip / tip.getDistance()
        reach = rim.maxOf { dot(it - Centre, dir) }
        var shallow = FOLD_MIN
        var deep = FOLD_REST
        if (chord(deep) <= CHORD_REST) {
            shallow = deep
        } else {
            repeat(BISECTIONS) {
                val mid = (shallow + deep) / 2f
                if (chord(mid) > CHORD_REST) deep = mid else shallow = mid
            }
        }
        fold = if (chord(FOLD_MIN) > CHORD_REST) FOLD_WIDE else shallow
    }

    fun chord(depth: Float): Float {
        val along = rim.map { dot(it - Centre, dir) }
        val tip = along.indices.maxBy { along[it] }
        val line = reach - depth
        fun cross(step: Int): Offset {
            var i = tip
            while (along[wrap(i + step)] > line) i = wrap(i + step)
            val j = wrap(i + step)
            return rim[i] + (rim[j] - rim[i]) * ((along[i] - line) / (along[i] - along[j]))
        }
        return (cross(1) - cross(-1)).getDistance()
    }

    private fun wrap(i: Int) = ((i % rim.size) + rim.size) % rim.size

    fun restTip(side: Float): Offset = dir * ((reach - 2f * fold) * side)
}

internal class StickerEdges(private val warmOn: CoroutineContext = Dispatchers.Default) {
    private val edges = StickerLooks.associateWith { lazy { StickerEdge(stickerRim(it.paper, it.shape, mechanic = it.mechanic)) } }

    fun of(paper: Paper, shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED, mechanic: StickerMechanic? = null): StickerEdge =
        edges.getValue(stickerLook(paper, shape, mechanic)).value

    fun built(paper: Paper, shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED, mechanic: StickerMechanic? = null): Boolean =
        edges.getValue(stickerLook(paper, shape, mechanic)).isInitialized()

    suspend fun warm(papers: List<Paper>) = withContext(warmOn) { papers.forEach { of(it) } }
}

internal val DefaultStickerEdges = StickerEdges()

internal fun stickerEdge(paper: Paper, shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED, mechanic: StickerMechanic? = null): StickerEdge =
    DefaultStickerEdges.of(paper, shape, mechanic)

internal class FoldLook(val back: Color, val scrim: Color)

private fun dot(a: Offset, b: Offset) = a.x * b.x + a.y * b.y

internal fun turned(v: Offset, degrees: Float): Offset {
    val a = degrees * PI / 180.0
    val c = cos(a).toFloat()
    val s = sin(a).toFloat()
    return Offset(v.x * c - v.y * s, v.x * s + v.y * c)
}

private fun halfPlane(centre: Offset, u: Offset, at: Float, big: Float, outward: Boolean): Path {
    val n = if (outward) u else -u
    val base = centre + n * (if (outward) at else -at)
    val v = Offset(-n.y, n.x)
    return Path().apply {
        moveTo((base - v * big).x, (base - v * big).y)
        lineTo((base + v * big).x, (base + v * big).y)
        lineTo((base + v * big + n * big).x, (base + v * big + n * big).y)
        lineTo((base - v * big + n * big).x, (base - v * big + n * big).y)
        close()
    }
}

private fun moved(path: Path, by: Offset) = Path().apply { addPath(path, by) }

// The paper comes with its shadow, so the fold cuts both and lays the flap over.
internal fun DrawScope.drawFold(outline: Path, edge: StickerEdge, look: FoldLook, pull: Offset, amount: Float = 1f, content: () -> Unit) {
    val side = size.width
    val shown = amount.coerceIn(0f, 1f)
    val centre = Offset(side / 2f, side / 2f)
    val tip0 = centre + edge.dir * (edge.reach * side)
    val inward = -edge.dir
    var tip = tip0 + (inward * (2f * edge.fold * side) + pull) * shown
    val depth = dot(tip - tip0, inward)
    val floor = 2f * FOLD_MIN * side * shown
    if (depth < floor) tip += inward * (floor - depth)
    if ((tip - tip0).getDistance() < FLAT_PX) return content()
    val gap = tip0 - tip
    val normal = gap / gap.getDistance()
    val mid = (tip0 + tip) / 2f
    val at = dot(mid - centre, normal)
    val keptHalf = halfPlane(centre, normal, at, side * 4f, false)
    val kept = Path.combine(PathOperation.Intersect, outline, keptHalf)
    val flap = Path.combine(PathOperation.Intersect, outline, halfPlane(centre, normal, at, side * 4f, true))
        .apply { transform(reflection(normal, mid)) }
    val shadow = Path.combine(PathOperation.Intersect, moved(flap, Offset(-1.2f * density, 2f * density)), kept)
    val shade = ((gap.getDistance() - 2f * edge.fold * side) / (SHADE_SPAN * side)).coerceIn(0f, 1f)
    clipPath(keptHalf) { content() }
    drawPath(shadow, look.scrim.copy(alpha = FOLD_SHADOW_ALPHA))
    if (shade > 0f) {
        val lifted = LIFTED_SHADOW * side
        for (i in 1..LIFTED_SHADOW_STEPS) {
            val step = lifted * i / LIFTED_SHADOW_STEPS
            val layer = Path.combine(PathOperation.Intersect, moved(flap, -normal * step + Offset(0f, step * 2f / 3f)), kept)
            drawPath(layer, look.scrim.copy(alpha = LIFTED_SHADOW_ALPHA * shade))
        }
    }
    drawPath(flap, look.back)
    if (shade > 0f) {
        val crease = Brush.linearGradient(
            0f to look.scrim.copy(alpha = CREASE_ALPHA * shade),
            CREASE_FADE_AT to look.scrim.copy(alpha = CREASE_FADE_ALPHA * shade),
            1f to Color.White.copy(alpha = FLAP_SHINE_ALPHA * shade),
            start = mid,
            end = mid - normal * (SHADE_REACH * side),
        )
        drawPath(flap, crease)
    }
    drawPath(flap, look.back, style = Stroke(1.5f))
    drawPath(flap, look.scrim.copy(alpha = FOLD_EDGE_ALPHA), style = Stroke(density))
}
