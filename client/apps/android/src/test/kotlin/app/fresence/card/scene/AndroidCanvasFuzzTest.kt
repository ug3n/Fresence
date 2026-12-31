package app.fresence.card.scene

import android.app.Application
import androidx.compose.material3.lightColorScheme
import fresence.content.v1.CanvasAlign
import fresence.content.v1.CanvasBackdrop
import fresence.content.v1.CanvasBase
import fresence.content.v1.CanvasBitmap
import fresence.content.v1.CanvasBlend
import fresence.content.v1.CanvasCap
import fresence.content.v1.CanvasClip
import fresence.content.v1.CanvasDrop
import fresence.content.v1.CanvasEffects
import fresence.content.v1.CanvasFill
import fresence.content.v1.CanvasGradient
import fresence.content.v1.CanvasGroup
import fresence.content.v1.CanvasImage
import fresence.content.v1.CanvasJoin
import fresence.content.v1.CanvasLayer
import fresence.content.v1.CanvasLens
import fresence.content.v1.CanvasLinear
import fresence.content.v1.CanvasMask
import fresence.content.v1.CanvasNoise
import fresence.content.v1.CanvasOp
import fresence.content.v1.CanvasPaint
import fresence.content.v1.CanvasPattern
import fresence.content.v1.CanvasRadial
import fresence.content.v1.CanvasRibbon
import fresence.content.v1.CanvasShade
import fresence.content.v1.CanvasStop
import fresence.content.v1.CanvasStroke
import fresence.content.v1.CanvasSweep
import fresence.content.v1.CanvasText
import fresence.content.v1.CanvasTextPath
import fresence.content.v1.Outline
import fresence.content.v1.SceneCanvas
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.toByteString
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SEED = 20270101
private const val LISTS = 600
private const val STALL_MS = 60_000L
private const val SIDE = 40f
private const val LONG = 100_000

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35])
class AndroidCanvasFuzzTest {
    private val replayer = AndroidCanvasReplayer(RuntimeEnvironment.getApplication().assets)
    private val colors = lightColorScheme()
    private val failures = mutableListOf<String>()
    private var drawn = 0

    @Test(timeout = STALL_MS)
    fun `no list throws or stalls the Android replay`() {
        val random = Random(SEED)
        hostile().forEach { (name, ops) -> replay(name, SceneCanvas(w = SIDE, h = SIDE, ops = ops), OUTLINES, scale = 2f) }
        drawn = 0
        repeat(LISTS) { turn ->
            val lists = Lists(random, hostility = if (turn % 2 == 0) 0f else 0.02f)
            val canvas = SceneCanvas(w = lists.side(), h = lists.side(), ops = List(1 + random.nextInt(5)) { lists.op(0) })
            replay("list $turn", canvas, lists.outlines, scale = if (turn % 3 == 0) 2f else 1f)
        }
        assertEquals(emptyList(), failures.take(12), "${failures.size} failures")
        assertTrue(drawn > LISTS / 5, "only $drawn lists got as far as the replay")
    }

    private fun replay(name: String, canvas: SceneCanvas, outlines: List<Outline>, scale: Float) {
        runCatching { runBlocking { replayer.picture(canvas, outlines, colors, scale) } }
            .onSuccess { picture ->
                when {
                    picture !is CanvasPicture.Refused -> drawn++
                    picture.reason.startsWith("not drawn") -> failures += "$name: ${picture.reason} ${canvas.toString().take(400)}"
                }
            }
            .onFailure { failures += "$name: ${it::class.simpleName} ${it.message} ${canvas.toString().take(400)}" }
    }

    private fun hostile(): List<Pair<String, List<CanvasOp>>> {
        val red = CanvasPaint(color = "#ff0000")
        fun fill(paint: CanvasPaint = red, effects: CanvasEffects? = null) = CanvasOp(fill = CanvasFill(paint = paint, effects = effects))
        fun group(group: CanvasGroup) = CanvasOp(group = group)
        fun text(font: String = "", size: Float = 9f) = CanvasOp(text = CanvasText(text = "Mi", font = font, size = size, paint = red))
        var deep = fill()
        repeat(150) { deep = group(CanvasGroup(ops = listOf(deep))) }
        val noise = CanvasPaint(noise = CanvasNoise(size = 1e-40f, octaves = 4, color = "#000000", gain = 1e5f))
        val grainy = CanvasOp(text = CanvasText(text = "Mi", size = 9f, paint = noise))
        fun thin(y: Float, turn: Float = 0f, x: Float = 100_000f) = group(
            CanvasGroup(turn = turn, scale_x = x, scale_y = y, ops = listOf(fill(noise), grainy)),
        )
        val stops = List(LONG) { CanvasStop(it / LONG.toFloat(), if (it % 2 == 0) "#ff0000" else "#000000ff") }
        val line = CanvasLinear(0f, 0f, SIDE, SIDE)
        fun dashed(dash: List<Float>) = CanvasOp(stroke = CanvasStroke(paint = red, width = 1f, dash = dash, phase = -100_000f))
        val speck = CanvasPaint(pattern = CanvasPattern(w = 1e-45f, h = 1e-45f, ops = listOf(fill())))
        val nowhere = CanvasClip(outline = DOT)
        return listOf(
            "unknown font" to listOf(text(font = "comic")),
            "huge text" to listOf(text(size = 100_000f)),
            "tiny text" to listOf(text(size = 1e-45f)),
            "deep groups" to listOf(deep),
            "noise in a thin group" to listOf(thin(1e-45f)),
            "noise in a thinner than float group" to listOf(thin(1e-38f), thin(1e-42f, turn = 45f)),
            "noise in a barely flat group" to listOf(thin(1e-12f), thin(1e-16f), thin(1e-20f), thin(1e-30f, turn = 45f)),
            "noise in a speck of a group" to listOf(1e-3f, 1e-5f, 1e-6f, 1e-12f, 1e-19f, 1e-24f, 1e-37f).map { thin(it, x = it) },
            "noise in a turned speck" to listOf(1e-6f, 1e-19f, 1e-24f).map { thin(it, turn = 45f, x = it) },
            "long dash" to listOf(dashed(List(LONG) { 1f }), dashed(List(LONG) { 100_000f }), dashed(List(LONG) { if (it == 0) 40f else 1e-45f })),
            "long gradient" to listOf(fill(CanvasPaint(gradient = CanvasGradient(linear = line, stops = stops)))),
            "long sweep" to listOf(fill(CanvasPaint(gradient = CanvasGradient(sweep = CanvasSweep(20f, 20f, -1e5f, 1e5f), stops = stops)))),
            "speck of a pattern" to listOf(group(CanvasGroup(clip = nowhere, ops = listOf(fill(speck))))),
            "endless dash" to listOf(CanvasOp(stroke = CanvasStroke(paint = red, width = 1f, dash = listOf(1e-45f, 1e-45f)))),
        )
    }
}

private const val SQUARE = 0
private const val DOT = 4
private val POINTS = mapOf('Q' to 2, 'C' to 3, 'Z' to 0)

private val OUTLINES = listOf(
    Outline(verbs = "MLLLZ", steps = listOf(0, 0, 400, 0, 0, 400, -400, 0)),
    Outline(verbs = "ML", steps = listOf(50, 200, 300, 0)),
    Outline(verbs = "MQCZLZ", steps = listOf(0, 0, 100, 300, 100, -300, 50, 50, -50, 100, 100, -100, 10, 10)),
    Outline(verbs = "MLMLMM", steps = listOf(0, 0, 100, 100, 100, 0, 0, 0, 50, 50, 10, 10)),
    Outline(verbs = "M", steps = listOf(0, 0)),
    Outline(verbs = "MLL", steps = listOf(0, 0, 100_000, 0, -200_000, 100_000), per_unit = 1),
    Outline(verbs = "MLLZ", steps = listOf(0, 0, 400, 0, 0, 400), per_unit = -1),
)

private class Lists(private val random: Random, private val hostility: Float) {
    val outlines: List<Outline> = OUTLINES + List(random.nextInt(3)) { outline() }

    private fun <T> pick(vararg of: T): T = of[random.nextInt(of.size)]

    private fun rare(of: Int = 4) = random.nextInt(of) == 0

    fun number(): Float = if (random.nextFloat() < hostility) {
        pick(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 1e38f, -1e38f, 1e9f, 100_001f)
    } else {
        pick(0f, 1e-45f, 1e-20f, 0.01f, 1f, 4f, 20f, 40f, 640f, 100_000f, -100_000f, -4f, -1e-45f, random.nextFloat() * 80 - 20)
    }

    private fun size(): Float = number().let { if (random.nextFloat() < hostility) it else abs(it).coerceAtLeast(1e-45f) }

    fun side(): Float = pick(SIDE, SIDE, SIDE, 1f, 1e-45f, 152f, size())

    private fun count(): Int = if (random.nextFloat() < hostility) pick(-1, Int.MIN_VALUE, Int.MAX_VALUE) else 1 + random.nextInt(4)

    private fun outline(): Outline {
        val verbs = "M" + List(random.nextInt(5)) { pick('M', 'L', 'Q', 'C', 'Z', 'L', 'C') }.joinToString("")
        val points = verbs.sumOf { POINTS[it] ?: 1 }
        val steps = List(points * 2 + if (random.nextFloat() < hostility) pick(-1, 1) else 0) {
            pick(0, 1, -1, 100, -400, 400, 999_999, if (random.nextFloat() < hostility) Int.MAX_VALUE else 10)
        }
        return Outline(verbs = verbs, steps = steps, per_unit = pick(0, 0, 0, 1, 1000, -1))
    }

    private fun index(): Int = if (random.nextFloat() < hostility) pick(-1, outlines.size, Int.MAX_VALUE) else random.nextInt(outlines.size)

    private fun clip(): CanvasClip? = if (rare()) CanvasClip(outline = index(), even_odd = random.nextBoolean(), out_ = random.nextBoolean()) else null

    private fun color(): String = pick(
        "#ff0000", "#80000000", "#00000000", "primary", "", "nothing", "#", "#-1", "#ffffffffffffffff", "mix(,,)", "@", "primary@NaN",
        "mix(primary,error,NaN)", "apart(primary,surface,1e38)", "mix(".repeat(70), "a".repeat(400).takeIf { hostility > 0f } ?: "#123",
    )

    private fun drop() = CanvasDrop(dx = number(), dy = number(), blur = pick(0f, 1f, 4f, 1e-45f, size()), color = color())

    private fun effects(): CanvasEffects? = if (rare()) {
        null
    } else {
        CanvasEffects(
            alpha = pick(null, 0f, 1f, 0.5f, number()),
            blur = pick(0f, 0f, 1f, 1e-45f, size()),
            blend = pick(*CanvasBlend.entries.toTypedArray()),
            shadow = if (rare()) drop() else null,
        )
    }

    private fun stops() = List(if (random.nextFloat() < hostility) random.nextInt(2) else 2 + random.nextInt(4)) { CanvasStop(number(), color()) }

    private fun paint(depth: Int): CanvasPaint? = when (random.nextInt(9)) {
        0 -> CanvasPaint(gradient = CanvasGradient(linear = CanvasLinear(number(), number(), number(), number()), stops = stops()))
        1 -> CanvasPaint(gradient = CanvasGradient(radial = CanvasRadial(number(), number(), size()), stops = stops()))
        2 -> {
            val from = number()
            CanvasPaint(gradient = CanvasGradient(sweep = CanvasSweep(number(), number(), from, from + size()), stops = stops()))
        }
        3 -> CanvasPaint(noise = CanvasNoise(size = size(), octaves = count(), seed = random.nextInt(), color = color(), gain = number()))
        4 -> if (depth < 3) {
            CanvasPaint(
                pattern = CanvasPattern(
                    x = number(),
                    y = number(),
                    w = size(),
                    h = size(),
                    scale = pick(null, 1f, size()),
                    turn = number(),
                    ops = List(random.nextInt(3)) { op(depth + 1) },
                ),
            )
        } else {
            CanvasPaint(color = color())
        }
        else -> if (random.nextFloat() < hostility) pick(null, CanvasPaint()) else CanvasPaint(color = color())
    }

    private fun group(depth: Int) = CanvasGroup(
        dx = number(),
        dy = number(),
        turn = number(),
        scale_x = pick(null, null, 1f, -1f, 0f, 1e-45f, number()),
        scale_y = pick(null, null, 1f, -1f, 0f, 1e-45f, number()),
        clip = clip(),
        ops = children(depth),
    )

    private fun children(depth: Int): List<CanvasOp> = if (depth < 4) List(random.nextInt(4)) { op(depth + 1) } else emptyList()

    private fun backdrop() = CanvasBackdrop(
        blur = pick(0f, 4f, 1e-45f, size()),
        saturate = pick(null, 0f, 1f, size()),
        brightness = pick(null, 0f, 1f, size()),
        lens = if (rare(2)) {
            CanvasLens(number(), number(), size(), size(), size(), size(), number(), pick(0f, 0.5f, 1f, size()))
        } else {
            null
        },
    )

    private fun text() = CanvasText(
        text = pick("", "a", "Mi", "Привет", "\uD800", "a\nb", "👨‍👩‍👧", "w".repeat(random.nextInt(60))),
        x = number(),
        y = number(),
        size = size(),
        max = pick(0f, size()),
        font = pick("", "mono", "icon", "google_sans_flex", "google_sans_code", "material_symbols_rounded", if (hostility > 0f) "zzz" else ""),
        weight = pick(0, 400, 700, -1, Int.MAX_VALUE),
        align = pick(*CanvasAlign.entries.toTypedArray()),
        base = pick(*CanvasBase.entries.toTypedArray()),
        rim = pick("", "", color()),
        rim_width = size(),
        path = if (rare()) CanvasTextPath(outline = index(), offset = number(), dy = number()) else null,
        paint = paint(1),
        effects = effects(),
    )

    private fun bitmap(): CanvasBitmap {
        val cols = if (random.nextFloat() < hostility) pick(0, -1, 3) else 1 + random.nextInt(4)
        val palette = List(random.nextInt(3)) { color() }
        val cells = ByteArray(random.nextInt(4) * maxOf(cols, 0)) { random.nextInt(palette.size + 1 + if (hostility > 0f) 1 else 0).toByte() }
        return CanvasBitmap(x = number(), y = number(), cell = size(), cols = cols, cells = cells.toByteString(), palette = palette)
    }

    fun op(depth: Int): CanvasOp = when (random.nextInt(11)) {
        0 -> CanvasOp(group = group(depth))
        1 -> CanvasOp(
            layer = CanvasLayer(clip = clip(), effects = effects(), backdrop = if (rare(3)) backdrop() else null, ops = children(depth)),
        )
        2 -> CanvasOp(
            mask = CanvasMask(content = children(depth), mask = children(depth), invert = random.nextBoolean(), luma = random.nextBoolean()),
        )
        3 -> CanvasOp(
            stroke = CanvasStroke(
                outline = index(),
                paint = paint(depth),
                effects = effects(),
                width = size(),
                cap = pick(*CanvasCap.entries.toTypedArray()),
                join = pick(*CanvasJoin.entries.toTypedArray()),
                dash = if (rare()) List(if (random.nextFloat() < hostility) 3 else 2 * random.nextInt(1, 3)) { size() } else emptyList(),
                phase = number(),
            ),
        )
        4 -> CanvasOp(
            ribbon = CanvasRibbon(
                outline = index(),
                paint = paint(depth),
                effects = effects(),
                widths = List(if (random.nextFloat() < hostility) 0 else 1 + random.nextInt(4)) { pick(0f, 1f, 8f, size()) },
                cap = pick(*CanvasCap.entries.toTypedArray()),
            ),
        )
        5 -> CanvasOp(shade = CanvasShade(outline = index(), drop = drop(), inner_ = random.nextBoolean()))
        6 -> CanvasOp(text = text())
        7 -> CanvasOp(bitmap = bitmap())
        8 -> if (random.nextFloat() < hostility) {
            pick(CanvasOp(), CanvasOp(image = CanvasImage(picture = 0, w = 9f, h = 9f)))
        } else {
            CanvasOp(group = group(depth))
        }
        else -> CanvasOp(
            fill = CanvasFill(
                outline = pick(SQUARE, index()),
                paint = paint(depth),
                effects = effects(),
                even_odd = random.nextBoolean(),
            ),
        )
    }
}
