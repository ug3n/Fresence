package app.fresence.card.scene

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import fresence.content.v1.CanvasBackdrop
import fresence.content.v1.CanvasBitmap
import fresence.content.v1.CanvasCap
import fresence.content.v1.CanvasClip
import fresence.content.v1.CanvasDrop
import fresence.content.v1.CanvasEffects
import fresence.content.v1.CanvasFill
import fresence.content.v1.CanvasGradient
import fresence.content.v1.CanvasGroup
import fresence.content.v1.CanvasLayer
import fresence.content.v1.CanvasLens
import fresence.content.v1.CanvasLinear
import fresence.content.v1.CanvasMask
import fresence.content.v1.CanvasNoise
import fresence.content.v1.CanvasOp
import fresence.content.v1.CanvasPaint
import fresence.content.v1.CanvasPattern
import fresence.content.v1.CanvasRibbon
import fresence.content.v1.CanvasShade
import fresence.content.v1.CanvasStop
import fresence.content.v1.CanvasText
import fresence.content.v1.CanvasTextPath
import fresence.content.v1.Glyph
import fresence.content.v1.GlyphSet
import fresence.content.v1.Outline
import fresence.content.v1.SceneCanvas
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SIDE = 40f
private const val WHOLE = 0
private const val LEFT_HALF = 1
private const val MIDDLE_LINE = 2

class CanvasReplayTest {
    private val outlines = listOf(
        Outline(verbs = "MLLLZ", steps = listOf(0, 0, 400, 0, 0, 400, -400, 0)),
        Outline(verbs = "MLLLZ", steps = listOf(0, 0, 200, 0, 0, 400, -200, 0)),
        Outline(verbs = "ML", steps = listOf(50, 200, 300, 0)),
    )
    private val red = CanvasPaint(color = "#ff0000")
    private val blue = CanvasPaint(color = "#0000ff")

    private fun fill(paint: CanvasPaint, outline: Int = WHOLE, effects: CanvasEffects? = null) =
        CanvasOp(fill = CanvasFill(outline = outline, paint = paint, effects = effects))

    private fun replayed(vararg ops: CanvasOp): CanvasPicture = runBlocking {
        SkiaCanvasReplayer.picture(SceneCanvas(w = SIDE, h = SIDE, ops = ops.toList()), outlines, lightColorScheme(), scale = 1f)
    }

    private fun drawn(vararg ops: CanvasOp): PixelMap {
        val picture = replayed(*ops)
        return assertIs<CanvasPicture.Drawn>(picture, (picture as? CanvasPicture.Refused)?.reason).image.toPixelMap()
    }

    @Test
    fun `a line of glyphs is drawn digit by digit and only as far as it was counted`() {
        val digit = CanvasOp(group = CanvasGroup(dy = -40f, ops = listOf(fill(red))))
        val set = GlyphSet(height = 40f, glyphs = "0123456789:".map { Glyph(char = it.toString(), advance = 60f, ops = listOf(digit)) })

        val line = assertNotNull(glyphLine("12", "12", set, outlines, size = 20f))
        val picture = runBlocking { SkiaCanvasReplayer.picture(line.canvas, line.outlines, lightColorScheme(), scale = 1f) }
        val pixels = assertIs<CanvasPicture.Drawn>(picture, (picture as? CanvasPicture.Refused)?.reason).image.toPixelMap()

        assertEquals(Triple(60f, 20f, 5f), Triple(line.width, line.ascent, line.margin))
        assertEquals(listOf(Color.Red, Color.Transparent, Color.Red), listOf(15, 30, 45).map { pixels[it, 15] })
        assertNull(glyphLine("1 h", "1 h", set, outlines, size = 20f))
        assertNull(glyphLine("100000000", "{until:0:d}", set, outlines, size = 20f))
    }

    @Test
    fun `a group moves its children and its clip`() {
        val pixels = drawn(CanvasOp(group = CanvasGroup(dx = 20f, clip = CanvasClip(outline = LEFT_HALF), ops = listOf(fill(red)))))
        assertEquals(Color.Transparent, pixels[10, 20])
        assertEquals(Color.Red, pixels[30, 20])
    }

    @Test
    fun `a ribbon is as wide as its widths say`() {
        val pixels = drawn(CanvasOp(ribbon = CanvasRibbon(outline = MIDDLE_LINE, paint = red, widths = listOf(2f, 20f), cap = CanvasCap.CANVAS_CAP_BUTT)))
        assertEquals(Color.Transparent, pixels[7, 26])
        assertEquals(Color.Red, pixels[33, 26])
    }

    @Test
    fun `a pattern repeats and a gradient runs`() {
        val half = CanvasGroup(scale_x = 0.1f, scale_y = 0.1f, ops = listOf(fill(red, LEFT_HALF)))
        val pattern = drawn(fill(CanvasPaint(pattern = CanvasPattern(w = 4f, h = 4f, ops = listOf(CanvasOp(group = half))))))
        assertTrue(pattern[0, 0].alpha > 0.9f && pattern[20, 20].alpha > 0.9f && pattern[22, 20].alpha < 0.1f)
        val stops = listOf(CanvasStop(0f, "#ff0000"), CanvasStop(1f, "#0000ff"))
        val gradient = drawn(fill(CanvasPaint(gradient = CanvasGradient(linear = CanvasLinear(x1 = SIDE), stops = stops))))
        assertTrue(gradient[1, 20].red > 0.9f && gradient[38, 20].blue > 0.9f)
    }

    @Test
    fun `a mask cuts and a bitmap leaves cell zero clear`() {
        val masked = drawn(CanvasOp(mask = CanvasMask(content = listOf(fill(red)), mask = listOf(fill(blue, LEFT_HALF)))))
        assertEquals(Color.Red, masked[10, 20])
        assertEquals(Color.Transparent, masked[30, 20])
        val cells = byteArrayOf(1, 0).toByteString()
        val bitmap = drawn(CanvasOp(bitmap = CanvasBitmap(cell = 20f, cols = 2, cells = cells, palette = listOf("#ff0000"))))
        assertEquals(Color.Red, bitmap[10, 10])
        assertEquals(Color.Transparent, bitmap[30, 10])
    }

    @Test
    fun `a lens bends what lies behind near its edge only`() {
        val lens = CanvasLens(w = SIDE, h = SIDE, radius = 4f, depth = 12f, bend = 16f, dispersion = 0.5f)
        val stripe = fill(blue, LEFT_HALF, CanvasEffects(blur = 4f))
        val plain = drawn(fill(red), stripe)
        val bent = drawn(fill(red), stripe, CanvasOp(layer = CanvasLayer(backdrop = CanvasBackdrop(lens = lens))))
        assertEquals(plain[20, 20], bent[20, 20])
        val small = lens.copy(x = 14f, w = 26f, bend = -16f)
        val shifted = drawn(fill(red), stripe, CanvasOp(layer = CanvasLayer(backdrop = CanvasBackdrop(lens = small))))
        assertNotEquals(plain[15, 20], shifted[15, 20])
    }

    @Test
    fun `text shadows noise and shades leave ink`() {
        val shadow = CanvasEffects(alpha = 0.8f, blur = 1f, shadow = CanvasDrop(dx = 2f, dy = 2f, blur = 4f, color = "#80000000"))
        val text = CanvasText(text = "Mi", x = 4f, y = 30f, size = 24f, paint = red, effects = shadow, rim = "#ffffff", rim_width = 1f)
        val along = text.copy(path = CanvasTextPath(outline = MIDDLE_LINE), rim = "")
        val noise = CanvasPaint(noise = CanvasNoise(size = 2f, octaves = 2, seed = 3, color = "#000000", gain = 2f))
        val shade = CanvasShade(outline = WHOLE, drop = CanvasDrop(blur = 8f, color = "#ff000000"), inner_ = true)
        for (op in listOf(CanvasOp(text = text), CanvasOp(text = along), fill(noise), CanvasOp(shade = shade))) {
            val pixels = drawn(op)
            assertTrue((0 until 40).any { x -> (0 until 40).any { y -> pixels[x, y].alpha > 0.2f } }, op.toString())
        }
    }

    @Test
    fun `tracked text is drawn as wide as measured and still fits its max`() {
        fun right(text: CanvasText): Int {
            val pixels = drawn(CanvasOp(text = text))
            return (0 until 40).last { x -> (0 until 40).any { y -> pixels[x, y].alpha > 0.2f } }
        }
        val plain = CanvasText(text = "lll", x = 2f, y = 30f, size = 12f, paint = red)

        assertEquals(10f, (right(plain.copy(letter_spacing = 5f)) - right(plain)).toFloat(), 1f)
        assertTrue(right(plain.copy(letter_spacing = 40f, max = 30f)) in 28..32)
    }

    @Test
    fun `a list past the bounds or without its font is refused`() {
        assertContains(assertIs<CanvasPicture.Refused>(replayed(*Array(1501) { fill(red) })).reason, "commands")
        assertContains(assertIs<CanvasPicture.Refused>(replayed(fill(red, effects = CanvasEffects(alpha = Float.NaN)))).reason, "finite")
        assertContains(assertIs<CanvasPicture.Refused>(replayed(fill(CanvasPaint(color = "a@1".repeat(200))))).reason, "colour")
        val unknown = CanvasOp(text = CanvasText(text = "a", size = 9f, font = "../secret", paint = red))
        assertContains(assertIs<CanvasPicture.Refused>(replayed(unknown)).reason, "no font")
    }
}
