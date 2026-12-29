package app.fresence.card.sticker

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import fresence.content.v1.Paper
import fresence.content.v1.StickerShape
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

class ExchangeCutTest {
    private val outline = stickerRim(Paper.PAPER_YELLOW, mechanic = StickerMechanic.EXCHANGE)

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
    fun thePaperStaysInsideItsSquare() {
        val shape = stickerShape(Paper.PAPER_YELLOW, StickerShape.STICKER_SHAPE_UNSPECIFIED, StickerMechanic.EXCHANGE)
        val bounds = (shape.createOutline(Size(1000f, 1000f), LayoutDirection.Ltr, Density(1f)) as Outline.Generic).path.getBounds()
        assertTrue(bounds.left >= -1f && bounds.top >= -1f && bounds.right <= 1001f && bounds.bottom <= 1001f, "$bounds")
        assertTrue(bounds.width > 900f && bounds.height > 900f, "$bounds")
    }
}
