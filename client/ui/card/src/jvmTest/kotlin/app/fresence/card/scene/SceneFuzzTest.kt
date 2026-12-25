package app.fresence.card.scene

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import fresence.content.v1.Ease
import fresence.content.v1.Loop
import fresence.content.v1.Num
import fresence.content.v1.SceneGoo
import fresence.content.v1.SceneGroup
import fresence.content.v1.SceneLine
import fresence.content.v1.SceneLiquid
import fresence.content.v1.SceneNode
import fresence.content.v1.ScenePath
import fresence.content.v1.SceneShape
import fresence.content.v1.SceneText
import fresence.content.v1.Span
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString.Companion.decodeBase64
import org.junit.Test
import java.io.File
import kotlin.random.Random
import kotlin.test.assertEquals
import fresence.content.v1.Scene as WireScene

private const val SEED = 20261222
private const val RANDOM_SCENES = 600
private const val MUTANTS_PER_CASE = 150
private const val STALL_MS = 120_000L
private const val WALL = 1_800_000_000_000L
private const val FRAME_S = 1f / 60f

class SceneFuzzTest {
    private val measurer = TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr)
    private val texts = SceneTexts(measurer, mapOf("strong" to FontFamily.Default, "icon" to FontFamily.Default, "mono" to FontFamily.Monospace))
    private val bitmap = ImageBitmap(160, 80)
    private val canvas = Canvas(bitmap)
    private val colors = lightColorScheme()

    @Test(timeout = STALL_MS)
    fun noSceneAViewerAcceptsCrashesOrStallsIt() {
        val random = Random(SEED)
        val cases = File("../../../protocol/tests/cases/scene").listFiles { file -> file.extension == "json" }.orEmpty().sorted().map { file ->
            Json.parseToJsonElement(file.readText()).jsonObject.getValue("wire").jsonPrimitive.content.decodeBase64()!!.toByteArray()
        }
        cases.forEach { draw(WireScene.ADAPTER.decode(it)) }
        val failures = mutableListOf<String>()

        fun check(name: String, scene: WireScene) {
            runCatching { draw(scene) }.onFailure { failures += "$name: ${it::class.simpleName} ${it.message} ${scene.toString().take(300)}" }
        }

        for ((index, bytes) in cases.withIndex()) {
            repeat(MUTANTS_PER_CASE) { turn ->
                val mutant = bytes.copyOf()
                repeat(1 + random.nextInt(6)) { if (mutant.isNotEmpty()) mutant[random.nextInt(mutant.size)] = random.nextInt(256).toByte() }
                val scene = runCatching { WireScene.ADAPTER.decode(mutant) }.getOrNull() ?: return@repeat
                check("case $index mutant $turn", scene)
            }
        }
        repeat(RANDOM_SCENES) { turn ->
            val nodes = List(1 + random.nextInt(if (turn % 10 == 0) 60 else 6)) { random.node(0) }
            val scene = WireScene(version = 1, width = random.side(), height = random.side(), plate = random.colour(), nodes = nodes)
            check("random $turn", scene)
        }
        hostile().forEach { (name, nodes) -> check(name, WireScene(version = 1, nodes = nodes)) }

        assertEquals(emptyList(), failures.take(12), "${failures.size} failures")
    }

    private fun draw(wire: WireScene) {
        val scene = sceneOf(wire) ?: return
        val player = ScenePlayer(texts)
        player.show(scene, colors, WALL)
        player.tickMs()?.let { check(it > 0) { "tick $it" } }
        repeat(2) { player.step(FRAME_S, true, WALL + it * 16) }
        paint(player)
        val next = sceneOf(wire.copy(plate = "primary", nodes = wire.nodes.map { it.reworded() })) ?: scene
        player.show(next, colors, WALL + 32)
        player.step(0.1f, true, WALL + 40)
        paint(player)
    }

    private fun SceneNode.reworded(): SceneNode = copy(
        text = text?.let { it.copy(text = it.text.reversed()) },
        group = group?.let { SceneGroup(it.children.map { child -> child.reworded() }) },
    )

    private fun paint(player: ScenePlayer) {
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, canvas, Size(160f, 80f)) { player.draw(this) }
    }

    private fun hostile(): List<Pair<String, List<SceneNode>>> {
        fun text(text: String, size: Num? = null, maxW: Num? = null) = SceneNode(fill = "primary", text = SceneText(text = text, size = size, max_w = maxW))
        fun shape(shape: String) = SceneNode(fill = "primary", shape = SceneShape(shape = shape, w = num(40f), h = num(40f)))
        var deep = text("deep")
        repeat(150) { deep = SceneNode(group = SceneGroup(listOf(deep))) }
        return listOf(
            "overflowing until" to listOf(text("{until:99999999999999999999:ms}")),
            "far until" to listOf(text("{until:9223372036854775807:ms} {since:9223372036854775807:hm}")),
            "long text" to listOf(text("щ".repeat(3500))),
            "many texts" to List(190) { text("Wide text $it") },
            "texts at the bound" to List(125) { text("Text $it".padEnd(8, 'w')) },
            "huge text" to listOf(text("A", size = num(1e30f))),
            "negative text" to listOf(text("A", size = num(-5f), maxW = num(-1f))),
            "lobes" to listOf(shape("lobes:999999:9"), shape("lobes:5:NaN")),
            "round" to listOf(shape("round:-1:1"), shape("round:NaN:NaN"), shape("round:1:-4")),
            "broken paths" to listOf(shape("M1e999,0 L"), shape("M0 0 A"), SceneNode(fill = "primary", path = ScenePath(d = "M 1 1 Q"))),
            "huge trim" to listOf(SceneNode(shape = SceneShape(w = num(40f), trim = listOf(num(0f), num(1e30f))), fill = "primary")),
            "endless delay" to listOf(SceneNode(delay = 1e30f, x = num(1f), text = SceneText("late"))),
            "deep colour" to listOf(SceneNode(fill = "a" + "@1".repeat(3900), shape = SceneShape())),
            "deep mix" to listOf(SceneNode(fill = "mix(".repeat(1900), shape = SceneShape())),
            "deep groups" to listOf(deep),
            "zero liquid" to listOf(SceneNode(fill = "primary", liquid = SceneLiquid(length = num(0f), level = num(1e38f), amp = num(1e38f)))),
            "many goo" to List(150) { SceneNode(fill = "primary", goo = SceneGoo(blobs = List(36) { num(40f) }, floor = num(20f))) },
            "zero loop and span" to listOf(
                SceneNode(x = Num(loop = Loop(keys = listOf(1f, 2f))), y = Num(span = Span(0f, 1f, Long.MAX_VALUE, Long.MIN_VALUE)), text = SceneText("t")),
            ),
        )
    }

    private fun num(value: Float) = Num(value_ = value)

    private fun <T> Random.pick(vararg of: T): T = of[nextInt(of.size)]

    private fun Random.float(): Float = pick(
        0f, 1f, -1f, 40f, 312f, -4000f, 1e9f, 1e38f, -1e38f, 1e-40f, Float.NaN, Float.POSITIVE_INFINITY, nextFloat() * 400 - 100,
    )

    private fun Random.side(): Float = pick(0f, 152f, 312f, 1e-40f, 1f, -5f, Float.NaN, nextFloat() * 312)

    private fun Random.long(): Long = pick(0L, WALL, WALL + 90_000, Long.MAX_VALUE, Long.MIN_VALUE, nextLong())

    private fun Random.num(): Num? = when (nextInt(6)) {
        0 -> null
        1 -> Num(loop = Loop(List(nextInt(6)) { float() }, float(), float(), pick(Ease.EASE_UNSPECIFIED, Ease.EASE_LINEAR, Ease.EASE_STEP)))
        2 -> Num(span = Span(float(), float(), long(), long()))
        else -> Num(value_ = float())
    }

    private fun Random.colour(): String = pick(
        "", "primary", "nothing", "#fff", "#-1", "#ffffffffffffffff", "primary@NaN", "mix(primary,error,NaN)", "apart(primary,surface,NaN)",
        "apart(#000000,#ffffff,1e38)", "mix(,,)", "@", "primary@-1e38",
    )

    private fun Random.outline(): String = pick(
        "", "circle", "heart", "lobes:999999:9", "lobes:-1:-1", "round:0:0", "round:1e38:1e38", "M0 0 L1 1", "M1e38 0 L0 1e38 Z", "M0", "M.", "M0 0 C",
        "lobes:" + nextInt(),
    )

    private fun Random.words(): String = pick(
        "", "a", "34%", "{", "{until:0:ms}", "{since:" + long() + ":hm}", "{until:99999999999999999999:d}", "\uD800", "a\nb",
        "long ".repeat(nextInt(300)),
    )

    private fun Random.node(depth: Int): SceneNode {
        val base = SceneNode(
            id = pick("", "a", "b"),
            x = num(),
            y = num(),
            alpha = num(),
            rotate = num(),
            scale = num(),
            fill = colour(),
            fill2 = colour(),
            delay = pick(0f, 0f, float()),
            out_ = nextBoolean(),
            clip = if (depth < 2 && nextInt(8) == 0) node(depth + 1) else null,
        )
        return when (nextInt(8)) {
            0 -> base.copy(group = SceneGroup(if (depth < 4) List(nextInt(4)) { node(depth + 1) } else emptyList()))
            1 -> base.copy(
                shape = SceneShape(outline(), num(), num(), num(), colour(), List(nextInt(3)) { num() ?: num(0f) }, pick("", "radial"), num()),
            )
            2 -> base.copy(path = ScenePath(outline()))
            3 -> base.copy(line = SceneLine(List(nextInt(40)) { float() }, num(), num(), num(), nextBoolean()))
            4 -> base.copy(goo = SceneGoo(List(nextInt(36)) { num() ?: num(0f) }, num(), num(), num(), num(), num()))
            5 -> base.copy(liquid = SceneLiquid(num(), num(), num(), num()))
            6 -> base.copy(text = SceneText(words(), pick("", "hero", "icon", "zzz"), num(), num(), pick("", "center", "end"), pick("", "top", "mid")))
            else -> base.copy(icon = SceneText(words(), pick("", "icon"), num(), num()))
        }
    }
}
