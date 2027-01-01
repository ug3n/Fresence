package app.fresence.card.scene

import app.fresence.model.canvas.CANVAS_FONTS
import app.fresence.model.canvas.canvasCost
import fresence.content.v1.CanvasBackdrop
import fresence.content.v1.CanvasBitmap
import fresence.content.v1.CanvasEffects
import fresence.content.v1.CanvasFill
import fresence.content.v1.CanvasGradient
import fresence.content.v1.CanvasGroup
import fresence.content.v1.CanvasImage
import fresence.content.v1.CanvasLayer
import fresence.content.v1.CanvasLinear
import fresence.content.v1.CanvasNoise
import fresence.content.v1.CanvasOp
import fresence.content.v1.CanvasPaint
import fresence.content.v1.CanvasPattern
import fresence.content.v1.CanvasRibbon
import fresence.content.v1.CanvasStop
import fresence.content.v1.CanvasStroke
import fresence.content.v1.CanvasText
import fresence.content.v1.Glyph
import fresence.content.v1.GlyphSet
import fresence.content.v1.Num
import fresence.content.v1.Outline
import fresence.content.v1.SceneCanvas
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneText
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import fresence.content.v1.Scene as WireScene

private const val SIDE = 152f

class CanvasCostTest {
    private val square = Outline(verbs = "MLLLZ", steps = listOf(0, 0, 1520, 0, 0, 1520, -1520, 0))
    private val red = CanvasPaint(color = "#ff0000")
    private val fill = fill(red)

    private fun fill(paint: CanvasPaint, effects: CanvasEffects? = null) = CanvasOp(fill = CanvasFill(paint = paint, effects = effects))

    @Test
    fun theCheckKnowsEveryFontTheCardHas() = assertEquals(CANVAS_FONTS, FlexFaces.keys + CanvasFiles.keys)

    private fun noise(octaves: Int) = fill(CanvasPaint(noise = CanvasNoise(size = 1.5f, octaves = octaves, color = "#000000", gain = 2f)))

    private fun pattern(side: Float, vararg ops: CanvasOp) = fill(CanvasPaint(pattern = CanvasPattern(w = side, h = side, ops = ops.toList())))

    private fun refusal(ops: List<CanvasOp>, outlines: List<Outline> = listOf(square)): String? =
        canvasCost(SceneCanvas(w = SIDE, h = SIDE, ops = ops), outlines).refusal

    private fun allowed(vararg ops: CanvasOp) = assertNull(refusal(ops.toList()))

    private fun refused(reason: String, vararg ops: CanvasOp) = assertContains(assertNotNull(refusal(ops.toList())), reason)

    private fun times(count: Int, op: CanvasOp) = Array(count) { op }

    private fun counted(text: String, glyphs: String = "hand"): String? {
        val set = GlyphSet(
            name = "hand",
            height = 10f,
            glyphs = "0123456789:".map { Glyph(char = it.toString(), advance = 6f, ops = List(if (it == '0') 200 else 1) { fill }) },
        )
        val node = SceneNode(text = SceneText(text = text, size = Num(value_ = 20f), glyphs = glyphs))
        return canvasCost(WireScene(width = SIDE, height = SIDE, nodes = listOf(node)), listOf(square), glyphs = listOf(set)).refusal
    }

    @Test
    fun `a text in glyphs counts a glyph for each character`() {
        assertNull(counted("0".repeat(7)))
        assertContains(assertNotNull(counted("0".repeat(8))), "commands")
        assertNull(counted("1".repeat(8)))
    }

    @Test
    fun `a running text counts the dearest glyph in every place it may fill`() {
        assertContains(assertNotNull(counted("{until:0:ms}")), "commands")
    }

    @Test
    fun `a text drawn in its face counts no glyphs`() {
        assertNull(counted("0".repeat(8) + " h"))
        assertNull(counted("0".repeat(8), glyphs = "brush"))
        assertNull(counted("0".repeat(8), glyphs = ""))
    }

    @Test
    fun `a list may reach each bound and not pass it`() {
        allowed(*times(1500, fill))
        refused("commands", *times(1501, fill))
        val blurred = fill(red, CanvasEffects(blur = 40f))
        allowed(*times(64, blurred))
        refused("blurs", *times(65, blurred))
        refused("a blur over", fill(red, CanvasEffects(blur = 41f)))
        val layer = CanvasOp(layer = CanvasLayer(ops = listOf(fill)))
        allowed(*times(48, layer))
        refused("layers", *times(49, layer))
        allowed(*times(12, noise(octaves = 4)))
        refused("noise", *times(13, noise(octaves = 4)))
        refused("octaves", noise(octaves = 5))
        allowed(CanvasOp(text = CanvasText(text = "a".repeat(1000), size = 9f, paint = red)))
        refused("characters", CanvasOp(text = CanvasText(text = "a".repeat(1001), size = 9f, paint = red)))
        allowed(pattern(side = 2f, fill))
        refused("cells of a pattern", pattern(side = 1f, fill))
    }

    @Test
    fun `an outline counts each time it is drawn`() {
        val long = listOf(Outline(verbs = "M" + "L".repeat(5999), steps = List(12_000) { it % 2 }))
        assertNull(refusal(listOf(fill, fill), long))
        assertContains(assertNotNull(refusal(listOf(fill, fill, fill), long)), "segments")
    }

    @Test
    fun `an enlarged group counts what its children cover`() {
        fun enlarged(op: CanvasOp) = CanvasOp(group = CanvasGroup(scale_x = 3f, scale_y = 3f, ops = listOf(op)))
        refused("a blur over", enlarged(fill(red, CanvasEffects(blur = 20f))))
        fun small(op: CanvasOp) = CanvasOp(group = CanvasGroup(scale_x = 0.5f, scale_y = 0.5f, ops = listOf(op)))
        allowed(*times(48, small(noise(octaves = 4))))
    }

    @Test
    fun `nesting ends at sixteen`() {
        fun nested(depth: Int): CanvasOp = if (depth == 0) fill else CanvasOp(group = CanvasGroup(ops = listOf(nested(depth - 1))))
        allowed(nested(16))
        refused("nested", nested(17))
        refused("a pattern inside", pattern(side = 20f, pattern(side = 5f, fill)))
    }

    @Test
    fun `a number that is not finite is refused wherever it stands`() {
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            val linear = CanvasGradient(linear = CanvasLinear(x1 = bad), stops = listOf(CanvasStop(0f, "#000000"), CanvasStop(1f, "#ffffff")))
            refused("finite", CanvasOp(group = CanvasGroup(turn = bad)))
            refused("finite", fill(red, CanvasEffects(alpha = bad)))
            refused("finite", fill(CanvasPaint(gradient = linear)))
            refused("finite", CanvasOp(layer = CanvasLayer(backdrop = CanvasBackdrop(saturate = bad))))
            refused("finite", CanvasOp(stroke = CanvasStroke(paint = red, width = bad)))
        }
    }

    @Test
    fun `an index or a row with nothing behind it is refused`() {
        refused("no outline", CanvasOp(fill = CanvasFill(outline = 1, paint = red)))
        refused("no picture", CanvasOp(image = CanvasImage(picture = 0, w = 9f, h = 9f)))
        refused("no font", CanvasOp(text = CanvasText(text = "a", font = "comic", size = 9f, paint = red)))
        refused("newer version", CanvasOp())
        val black = listOf("#000000")
        fun bitmap(vararg cells: Byte) = CanvasOp(bitmap = CanvasBitmap(cell = 1f, cols = 2, cells = cells.toByteString(), palette = black))
        allowed(bitmap(0, 1, 1, 0))
        refused("whole rows", bitmap(0, 1, 1))
        refused("no colour", bitmap(0, 2))
        val short = listOf(Outline(verbs = "MLC", steps = listOf(0, 0, 1, 1)))
        assertContains(assertNotNull(refusal(listOf(fill), short)), "do not fit")
    }

    @Test
    fun `dashes are counted along the closed outline`() {
        fun dashed(dash: Float) = CanvasOp(stroke = CanvasStroke(paint = red, width = 1f, dash = listOf(dash, dash)))
        allowed(dashed(dash = 0.16f))
        refused("dashes", dashed(dash = 0.15f))
        refused("pairs", dashed(dash = 0f))
    }

    @Test
    fun `dashes of all strokes are counted together`() {
        val dashed = CanvasOp(stroke = CanvasStroke(paint = red, width = 1f, dash = listOf(0.16f, 0.16f)))
        refused("dashes", dashed, dashed)
    }

    private fun sizeCost(outline: Outline, vararg canvases: SceneCanvas) =
        canvasCost(WireScene(width = SIDE, height = SIDE, nodes = canvases.map { SceneNode(canvas = it) }), listOf(outline))

    private fun size(vararg canvases: SceneCanvas): String? = sizeCost(square, *canvases).refusal

    @Test
    fun `long ribbons of two canvases are not refused and share one budget of points`() {
        val zigzag = Outline(verbs = "M" + "L".repeat(9), steps = listOf(0, 0) + List(9) { listOf(if (it % 2 == 0) 10_000 else -10_000, 0) }.flatten())
        val long = SceneCanvas(w = SIDE, h = SIDE, ops = listOf(CanvasOp(ribbon = CanvasRibbon(widths = listOf(1f), paint = red))))
        val cost = sizeCost(zigzag, long, long)
        assertNull(cost.refusal)
        assertEquals(18_000f, cost.ribbons)
    }

    @Test
    fun `the pictures of many canvases count as layers of the size`() {
        val empty = SceneCanvas(w = SIDE, h = SIDE)
        assertNull(size(*Array(49) { empty }))
        assertContains(assertNotNull(size(*Array(50) { empty })), "layers")
    }

    @Test
    fun `a canvas larger than its size is counted in areas of the size`() {
        val layer = CanvasOp(layer = CanvasLayer(ops = listOf(fill)))
        val doubled = SceneCanvas(w = 2 * SIDE, h = 2 * SIDE, ops = List(13) { layer })
        assertNull(canvasCost(doubled, listOf(square)).refusal)
        assertContains(assertNotNull(size(doubled)), "layers")
    }
}
