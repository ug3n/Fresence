package app.fresence.card.sticker

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

class ExchangeCutTest {
    private val outline = stickerRim(mechanic = StickerMechanic.EXCHANGE)

    private fun holds(p: Offset): Boolean {
        var inside = false
        var a = outline.last()
        for (b in outline) {
            if ((a.y > p.y) != (b.y > p.y) && p.x < a.x + (b.x - a.x) * (p.y - a.y) / (b.y - a.y)) inside = !inside
            a = b
        }
        return inside
    }

    @Test
    fun bothPanesAndTheQuestionLobeLieOnThePaper() {
        fun inPane(pane: Rect, p: Offset) = Offset(pane.left + p.x * pane.width, pane.top + p.y * pane.height)
        val sender = exchangeSenderCut().rim(4).map { inPane(ExchangeSenderPane, it) }
        val friend = exchangeFriendCut().rim(4).map { inPane(ExchangeFriendPane, it) }
        val lobe = (0 until 90).map {
            val angle = it * 2 * PI.toFloat() / 90
            ExchangeAskCentre + Offset(cos(angle), sin(angle)) * (EXCHANGE_ASK_RADIUS - 0.005f)
        }
        val out = (sender + friend + lobe).filterNot(::holds)
        assertTrue(out.isEmpty(), "off the paper: ${out.take(5)}")
    }

    @Test
    fun everyCutIsRebuiltFromItsReachSoThePaperCanTurnBetweenThem() {
        for (look in StickerLooks) {
            val rim = stickerRim(look.shape, perCubic = 24, mechanic = look.mechanic)
            val rebuilt = stickerReach(look.shape, look.mechanic).mapIndexed { ray, reach -> CutOrigin + rayWay(ray) * reach }
            val off = rebuilt.maxOf { p -> rim.indices.minOf { distance(p, rim[it], rim[(it + 1) % rim.size]) } }
            assertTrue(off < 0.001f, "$look is off its cut by $off")
            val missed = rim.maxOf { p -> rebuilt.indices.minOf { distance(p, rebuilt[it], rebuilt[(it + 1) % rebuilt.size]) } }
            assertTrue(missed < 0.005f, "$look loses $missed of its cut")
        }
    }

    private fun distance(p: Offset, a: Offset, b: Offset): Float {
        val edge = b - a
        val to = p - a
        val along = ((to.x * edge.x + to.y * edge.y) / edge.getDistanceSquared().coerceAtLeast(1e-12f)).coerceIn(0f, 1f)
        return (to - edge * along).getDistance()
    }

    @Test
    fun thePaperStaysInsideItsSquare() {
        val shape = stickerShape(mechanic = StickerMechanic.EXCHANGE)
        val bounds = (shape.createOutline(Size(1000f, 1000f), LayoutDirection.Ltr, Density(1f)) as Outline.Generic).path.getBounds()
        assertTrue(bounds.left >= -1f && bounds.top >= -1f && bounds.right <= 1001f && bounds.bottom <= 1001f, "$bounds")
        assertTrue(bounds.width > 900f && bounds.height > 900f, "$bounds")
    }
}
