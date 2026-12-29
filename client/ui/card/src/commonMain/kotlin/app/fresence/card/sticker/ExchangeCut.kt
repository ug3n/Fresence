package app.fresence.card.sticker

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.graphics.shapes.RoundedPolygon
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal val ExchangeSenderPane = Rect(0.03f, 0.03f, 0.57f, 0.57f)
internal val ExchangeFriendPane = Rect(0.43f, 0.43f, 0.97f, 0.97f)
internal val ExchangeAskCentre = Offset(0.215f, 0.765f)
internal const val EXCHANGE_ASK_RADIUS = 0.2f

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun exchangeSenderCut(): RoundedPolygon = MaterialShapes.Cookie9Sided

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun exchangeFriendCut(): RoundedPolygon = MaterialShapes.Cookie4Sided

// The die cut around the two panes and the question's round lobe, each grown by a rim and fused with a soft neck.
internal fun exchangeOutline(): List<Offset> {
    val sender = placed(exchangeSenderCut(), ExchangeSenderPane)
    val friend = placed(exchangeFriendCut(), ExchangeFriendPane)
    fun field(p: Offset) = fused(
        fused(signedDistance(p, sender) - RIM, signedDistance(p, friend) - RIM),
        (p - ExchangeAskCentre).getDistance() - EXCHANGE_ASK_RADIUS,
    )
    return List(RAYS) { i ->
        val angle = i * 2 * PI.toFloat() / RAYS
        val way = Offset(cos(angle), sin(angle))
        var reach = FAR
        // The field never falls faster than the distance walked, so a step of its own value cannot pass the edge.
        for (step in 0 until STEPS) {
            val gap = field(Origin + way * reach)
            if (gap < TOUCH) break
            reach -= gap
        }
        Origin + way * reach
    }
}

private fun placed(cut: RoundedPolygon, pane: Rect): List<Offset> =
    cut.rim(PANE_SAMPLES).map { Offset(pane.left + it.x * pane.width, pane.top + it.y * pane.height) }

private fun signedDistance(p: Offset, outline: List<Offset>): Float {
    var best = Float.MAX_VALUE
    var inside = false
    var a = outline.last()
    for (b in outline) {
        val edge = b - a
        val to = p - a
        val t = ((to.x * edge.x + to.y * edge.y) / (edge.x * edge.x + edge.y * edge.y).coerceAtLeast(MIN_EDGE)).coerceIn(0f, 1f)
        best = minOf(best, (to - edge * t).getDistanceSquared())
        if ((a.y > p.y) != (b.y > p.y) && p.x < a.x + edge.x * (p.y - a.y) / edge.y) inside = !inside
        a = b
    }
    return if (inside) -sqrt(best) else sqrt(best)
}

private fun fused(a: Float, b: Float): Float {
    val near = (NECK - abs(a - b)).coerceAtLeast(0f) / NECK
    return minOf(a, b) - near * near * NECK / 4f
}

private val Origin = Offset(0.46f, 0.54f)
private const val RIM = 0.03f
private const val NECK = 0.09f
private const val RAYS = 360
private const val FAR = 0.8f
private const val STEPS = 48
private const val TOUCH = 0.0005f
private const val MIN_EDGE = 1e-12f
private const val PANE_SAMPLES = 8
