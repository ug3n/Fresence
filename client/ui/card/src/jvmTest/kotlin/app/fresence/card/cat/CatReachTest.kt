package app.fresence.card.cat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.test.Test
import kotlin.test.assertEquals

private const val WIDE = 300
private const val TALL = 140
private const val MIDDLE = WIDE / 2f
private const val FRAME = 16
private const val SOLID = 0.5f
private val BlackCat = CatInk(Color.Black, Color.Black, Color.Black, Color.Black)

class CatReachTest {
    private val tapped = listOf(emptySet<Int>()) + listOf(1_000, 2_500, 5_000).map { from -> List(10) { from + it * 400 }.toSet() }

    private fun CatScene.drawnTo(): Float {
        val everyFrame = ImageBitmap(WIDE, TALL)
        val above = Path().apply { addRect(Rect(-MIDDLE, -TALL.toFloat(), MIDDLE, 0f)) }
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(everyFrame), Size(WIDE.toFloat(), TALL.toFloat())) {
            for (taps in tapped) {
                val visit = CatVisit(this@drawnTo, Seats(2))
                var ms = 0
                while (!visit.over) {
                    if (taps.any { it in ms until ms + FRAME }) visit.tapped(null)
                    visit.advance(FRAME)
                    ms += FRAME
                    val shot = visit.shot
                    inCat(Offset(MIDDLE, TALL.toFloat()), shot.stance.scale) {
                        if (shot.stance.sits) sittingCat(shot, BlackCat, above) else peekingCat(shot.pose, BlackCat, above)
                    }
                }
            }
        }
        val pixels = everyFrame.toPixelMap()
        val columns = (0 until WIDE).filter { x -> (0 until TALL).any { y -> pixels[x, y].alpha > SOLID } }
        return maxOf(MIDDLE - columns.first(), columns.last() + 1 - MIDDLE)
    }

    @Test
    fun noSceneReachesPastThePlaceItKeepsClear() {
        val past = CatAct.entries.map { Triple(it.name, it.scene.drawnTo(), it.scene.clear) }.filter { (_, drawn, clear) -> drawn > clear }
        assertEquals(emptyList(), past, "scenes drawn further than the header is kept from them")
    }
}
