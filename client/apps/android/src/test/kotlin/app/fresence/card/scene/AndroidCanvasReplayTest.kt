package app.fresence.card.scene

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.asAndroidBitmap
import fresence.content.v1.CanvasBackdrop
import fresence.content.v1.CanvasClip
import fresence.content.v1.CanvasDrop
import fresence.content.v1.CanvasEffects
import fresence.content.v1.CanvasFill
import fresence.content.v1.CanvasGradient
import fresence.content.v1.CanvasGroup
import fresence.content.v1.CanvasLayer
import fresence.content.v1.CanvasLens
import fresence.content.v1.CanvasMask
import fresence.content.v1.CanvasNoise
import fresence.content.v1.CanvasOp
import fresence.content.v1.CanvasPaint
import fresence.content.v1.CanvasPattern
import fresence.content.v1.CanvasRadial
import fresence.content.v1.CanvasStop
import fresence.content.v1.CanvasText
import fresence.content.v1.Glyph
import fresence.content.v1.GlyphSet
import fresence.content.v1.Outline
import fresence.content.v1.SceneCanvas
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val SIDE = 40f
private const val WHOLE = 0
private const val LEFT_HALF = 1

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35])
class AndroidCanvasReplayTest {
    private val replayer = AndroidCanvasReplayer(RuntimeEnvironment.getApplication().assets)
    private val outlines = listOf(
        Outline(verbs = "MLLLZ", steps = listOf(0, 0, 400, 0, 0, 400, -400, 0)),
        Outline(verbs = "MLLLZ", steps = listOf(0, 0, 200, 0, 0, 400, -200, 0)),
    )
    private val red = CanvasPaint(color = "#ff0000")
    private val blue = CanvasPaint(color = "#0000ff")

    private fun fill(paint: CanvasPaint, outline: Int = WHOLE, effects: CanvasEffects? = null) =
        CanvasOp(fill = CanvasFill(outline = outline, paint = paint, effects = effects))

    private fun layer(vararg ops: CanvasOp, effects: CanvasEffects? = null, backdrop: CanvasBackdrop? = null) =
        CanvasOp(layer = CanvasLayer(ops = ops.toList(), effects = effects, backdrop = backdrop))

    private fun drawn(vararg ops: CanvasOp): Bitmap = runBlocking {
        val picture = replayer.picture(SceneCanvas(w = SIDE, h = SIDE, ops = ops.toList()), outlines, lightColorScheme(), scale = 1f)
        assertIs<CanvasPicture.Drawn>(picture, (picture as? CanvasPicture.Refused)?.reason).image.asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
    }

    private fun Bitmap.inked() = (0 until width).any { x -> (0 until height).any { y -> Color.alpha(getPixel(x, y)) > 50 } }

    @Test
    fun `a line of glyphs is drawn digit by digit`() {
        val digit = CanvasOp(group = CanvasGroup(dy = -40f, ops = listOf(fill(red))))
        val set = GlyphSet(height = 40f, glyphs = "0123456789:".map { Glyph(char = it.toString(), advance = 60f, ops = listOf(digit)) })

        val line = assertNotNull(glyphLine("12", "12", set, outlines, size = 20f))
        val picture = runBlocking { replayer.picture(line.canvas, line.outlines, lightColorScheme(), scale = 1f) }
        val pixels = assertIs<CanvasPicture.Drawn>(picture, (picture as? CanvasPicture.Refused)?.reason)
            .image.asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)

        assertEquals(listOf(Color.RED, Color.TRANSPARENT, Color.RED), listOf(15, 30, 45).map { pixels.getPixel(it, 15) })
    }

    @Test
    fun `a group moves its children and its clip`() {
        val pixels = drawn(CanvasOp(group = CanvasGroup(dx = 20f, clip = CanvasClip(outline = LEFT_HALF), ops = listOf(fill(red)))))
        assertEquals(Color.TRANSPARENT, pixels.getPixel(10, 20))
        assertEquals(Color.RED, pixels.getPixel(30, 20))
    }

    @Test
    fun `a backdrop inside a softened layer stays where its layer is`() {
        val glass = layer(backdrop = CanvasBackdrop(saturate = 0.99f))
        val pixels = drawn(layer(fill(red, LEFT_HALF), glass, effects = CanvasEffects(shadow = CanvasDrop(dx = 6f, dy = 6f, blur = 4f, color = "#00000000"))))
        assertTrue(Color.red(pixels.getPixel(17, 20)) > 200, "the left half is there up to its edge")
        assertTrue(Color.alpha(pixels.getPixel(23, 20)) < 20, "nothing moved over the right half")
    }

    @Test
    fun `a backdrop inside a group sees what the list has drawn before the group`() {
        val glass = layer(backdrop = CanvasBackdrop(brightness = 0f))
        val pixels = drawn(fill(red), CanvasOp(group = CanvasGroup(clip = CanvasClip(outline = LEFT_HALF), ops = listOf(glass))))
        assertEquals(Color.BLACK, pixels.getPixel(10, 20))
        assertEquals(Color.RED, pixels.getPixel(30, 20))
    }

    @Test
    fun `a shadow of a layer falls beside it`() {
        val clipped = CanvasOp(group = CanvasGroup(scale_x = 0.25f, scale_y = 0.25f, ops = listOf(fill(red))))
        val pixels = drawn(layer(clipped, effects = CanvasEffects(shadow = CanvasDrop(dx = 20f, dy = 20f, color = "#0000ff"))))
        assertEquals(Color.RED, pixels.getPixel(5, 5))
        assertEquals(Color.BLUE, pixels.getPixel(25, 25))
        assertEquals(Color.TRANSPARENT, pixels.getPixel(15, 15))
    }

    @Test
    fun `a lens bends what lies behind near its edge only`() {
        val lens = CanvasLens(x = 14f, w = 26f, h = SIDE, radius = 4f, depth = 12f, bend = -16f, dispersion = 0.5f)
        val stripe = fill(blue, LEFT_HALF, CanvasEffects(blur = 4f))
        val plain = drawn(fill(red), stripe)
        val bent = drawn(fill(red), stripe, layer(backdrop = CanvasBackdrop(lens = lens)))
        assertNotEquals(plain.getPixel(15, 20), bent.getPixel(15, 20))
        assertEquals(plain.getPixel(27, 20), bent.getPixel(27, 20))
    }

    @Test
    fun `a gradient without a radius a tiny blur and a flat group are drawn`() {
        val stops = listOf(CanvasStop(0f, "#ff0000"), CanvasStop(1f, "#0000ff"))
        val point = CanvasPaint(gradient = CanvasGradient(radial = CanvasRadial(cx = 20f, cy = 20f), stops = stops))
        assertEquals(Color.BLUE, drawn(fill(point)).getPixel(5, 5))
        assertEquals(Color.RED, drawn(fill(red, effects = CanvasEffects(blur = 1e-30f))).getPixel(20, 20))
        val flat = CanvasGroup(scale_x = 0f, ops = listOf(fill(red), layer(fill(red), backdrop = CanvasBackdrop(blur = 4f))))
        assertEquals(Color.BLUE, drawn(fill(blue), CanvasOp(group = flat)).getPixel(0, 20))
    }

    @Test
    fun `text noise patterns and masks leave ink`() {
        val shadow = CanvasEffects(shadow = CanvasDrop(dx = 2f, dy = 2f, blur = 4f, color = "#80000000"))
        val half = CanvasGroup(scale_x = 0.1f, scale_y = 0.1f, ops = listOf(fill(red, LEFT_HALF)))
        val noise = CanvasPaint(noise = CanvasNoise(size = 2f, octaves = 2, seed = 3, color = "#000000", gain = 2f))
        val pattern = CanvasPaint(pattern = CanvasPattern(w = 4f, h = 4f, ops = listOf(CanvasOp(group = half))))
        val ops = listOf(
            CanvasOp(text = CanvasText(text = "Mi", x = 4f, y = 30f, size = 24f, weight = 700, paint = red, effects = shadow, rim = "#ffffff", rim_width = 1f)),
            fill(noise, effects = shadow),
            fill(pattern),
            CanvasOp(mask = CanvasMask(content = listOf(fill(red)), mask = listOf(fill(blue, LEFT_HALF)))),
        )
        for (op in ops) assertTrue(drawn(op).inked(), op.toString())
    }
}
