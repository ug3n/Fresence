package app.fresence.card.scene

import app.fresence.model.canvas.canvasCost
import fresence.content.v1.CanvasFill
import fresence.content.v1.CanvasOp
import fresence.content.v1.CanvasPaint
import fresence.content.v1.Glyph
import fresence.content.v1.GlyphSet
import fresence.content.v1.Num
import fresence.content.v1.Outline
import fresence.content.v1.SceneCanvas
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import fresence.content.v1.Scene as WireScene

private const val SIDE = 100f

class SceneGlyphTest {
    private val square = Outline(verbs = "MLLLZ", steps = listOf(0, 0, 100, 0, 0, 100, -100, 0))
    private val fill = CanvasOp(fill = CanvasFill(outline = 0, paint = CanvasPaint(color = "#000000")))

    private fun glyph(char: Char, commands: Int) = Glyph(char = char.toString(), advance = 6f, ops = List(commands) { fill })

    private val digits = "0123456789:".map { glyph(it, if (it == '0') 200 else 1) }
    private val hand = GlyphSet(name = "hand", height = 10f, glyphs = digits)

    private val canvas = SceneNode(canvas = SceneCanvas(w = SIDE, h = SIDE, ops = listOf(fill)))

    private fun text(text: String, glyphs: String = "hand", size: Num? = Num(value_ = 20f)) =
        SceneNode(text = SceneText(text = text, size = size, glyphs = glyphs))

    private fun scene(vararg nodes: SceneNode, sets: List<GlyphSet> = listOf(hand)) =
        sceneOf(WireScene(width = SIDE, height = SIDE, nodes = nodes.toList()), listOf(square), sets)

    private val Scene.glyphNames get() = nodes.map { it.words["glyphs"] }

    @Test
    fun `a scene holds the glyph sets of the drawing and a text the name of its own`() {
        val drawn = assertNotNull(scene(canvas, text("12:05")))

        assertEquals(listOf(hand), drawn.glyphs)
        assertEquals(listOf(null, "hand"), drawn.glyphNames)
        assertNull(assertNotNull(drawn.canvasesCost).refusal)
    }

    @Test
    fun `glyphs over the bound refuse the canvases of the list and nothing is drawn in them`() {
        val drawn = assertNotNull(scene(canvas, text("0".repeat(8))))

        assertContains(assertNotNull(drawn.canvasesCost?.refusal), "commands")
        assertEquals(emptyList(), drawn.glyphs)
    }

    @Test
    fun `a list of glyph texts alone over the bound is not drawn`() {
        assertNull(scene(text("0".repeat(8))))
        assertNotNull(scene(text("1".repeat(8))))
    }

    @Test
    fun `a text in glyphs with no size is counted at the size it is drawn in`() {
        assertNull(scene(text("0".repeat(8), size = null)))
        assertNull(scene(text("0".repeat(8), size = Num(value_ = 0f))))
    }

    @Test
    fun `a drawing without glyphs is as it was`() {
        val drawn = assertNotNull(scene(canvas, text("0".repeat(8), glyphs = ""), sets = emptyList()))

        assertEquals(emptyList(), drawn.glyphs)
        assertEquals(listOf(null, null), drawn.glyphNames)
        assertNull(drawn.canvasesCost?.refusal)
    }

    @Test
    fun `a set with a broken glyph draws nothing, as none of it is counted`() {
        val broken = hand.copy(glyphs = digits.map { if (it.char == "9") it.copy(advance = -1f) else it })

        assertNull(glyphLine("0", "0", broken, listOf(square), size = 20f))
    }

    @Test
    fun `of two glyphs of one character the counted one is drawn`() {
        val twice = hand.copy(glyphs = listOf(glyph('0', 200)) + digits.drop(1) + glyph('0', 1))
        val line = assertNotNull(glyphLine("0".repeat(8), "0".repeat(8), twice, listOf(square), size = 20f))

        assertTrue(canvasCost(line.canvas, line.outlines).refusal == null)
        assertNotNull(scene(text("0".repeat(8)), sets = listOf(twice)))
    }
}
