package app.fresence.desktop.api

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import app.fresence.card.scene.LiveDrawing
import app.fresence.card.scene.LiveText
import app.fresence.card.scene.NodeKind
import app.fresence.card.scene.ScenePlayer
import app.fresence.card.scene.SceneTime
import app.fresence.card.scene.TapTarget
import app.fresence.card.scene.filled
import app.fresence.card.scene.nextTickMs
import app.fresence.card.scene.outlinePoints
import app.fresence.card.scene.sceneColor
import app.fresence.card.scene.sceneOf
import app.fresence.card.scene.tapTargets
import app.fresence.client.tiles.JsScope
import app.fresence.client.tiles.TileGuide
import app.fresence.client.tiles.TileInput
import app.fresence.client.tiles.TileResult
import app.fresence.client.tiles.TileRunner
import app.fresence.desktop.tileagent.tileSchemes
import app.fresence.uikit.theme.fallbackColorScheme
import com.dokar.quickjs.QuickJs
import fresence.content.v1.Ease
import fresence.content.v1.Loop
import fresence.content.v1.Num
import fresence.content.v1.Scene
import fresence.content.v1.SceneBack
import fresence.content.v1.SceneGoo
import fresence.content.v1.SceneGroup
import fresence.content.v1.SceneLine
import fresence.content.v1.SceneLiquid
import fresence.content.v1.SceneNode
import fresence.content.v1.ScenePath
import fresence.content.v1.SceneShape
import fresence.content.v1.SceneText
import fresence.content.v1.Span
import fresence.content.v1.Tap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okio.ByteString.Companion.decodeBase64
import java.io.File
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import app.fresence.card.scene.Num as AppNum
import app.fresence.card.scene.Scene as AppScene
import app.fresence.card.scene.SceneNode as AppNode

private const val SCRIPT = "shell/scene.mjs"
private const val HUES = "shell/hues.mjs"
private const val OUTLINES = "shell/outlines.mjs"
private const val SHAPES = "shell/shapes.mjs"
private const val FONTS = "shell/fonts.mjs"

/** A module of the shell as a plain script: QuickJS evaluates them one after another in one scope. */
internal fun shellSource(path: String): String = File(path).readLines()
    .filterNot { it.startsWith("import ") || it.startsWith("export {") }
    .joinToString("\n") { it.removePrefix("export ") }

private fun sceneScripts(): List<String> = listOf(
    "var Hues = (function () { ${shellSource(HUES)}\nreturn { NAMED: NAMED, LIGHT: LIGHT, DARK: DARK }; })();",
    "var Shapes = (function () { ${shellSource(SHAPES)}\nreturn { POINTS: POINTS }; })();",
    "var Outlines = (function () { ${shellSource(OUTLINES)}\n" +
        "return { outlinePoints: outlinePoints, pathSteps: pathSteps, dataOf: dataOf, loopData: loopData, linePoints: linePoints }; })();",
    "var Fonts = (function () { ${shellSource(FONTS)}\nreturn { FONTS: FONTS }; })();",
    shellSource(SCRIPT),
)

internal fun JsScope.loadScene() = sceneScripts().forEach { evaluate<Any?>(it) }

private suspend fun QuickJs.loadScene() = sceneScripts().forEach { evaluate<Any?>(it) }
private const val CASES = "../../../protocol/tests/cases/scene"
private const val RECORD_PROPERTY = "fresence.recordShell"
private const val UNIT = 1.5f
private const val SAME_POINT = 0.0001
private val outlineKeys = setOf("outline", "cut", "d", "clip")
private const val FRAME_S = 1f / 60f
private val shellTexts by lazy { appTexts() }
private val shellFaces by lazy { shellTexts.part<Map<String, FontFamily>>("faces").keys }
private val shellCyrillic by lazy { shellTexts.part<FontFamily>("cyrillic") }
private const val DRAWN_AT = 1_794_312_000_000L
private const val CLOSE = 0.002
private const val RUN_CLOSE = 0.05
private const val LONGEST_CHANGE = 600
private val moments = setOf(1, 4, 10, 25, 60)
private val sizes = listOf(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2)

private fun appMap(file: String, field: String): Map<*, *> =
    Class.forName("app.fresence.card.scene.$file").getDeclaredField(field).apply { isAccessible = true }.get(null) as Map<*, *>

private val roleNames = appMap("SceneMotionKt", "roles").keys.map { it as String } + "primary"
private val hueNames = appMap("SceneHuesKt", "named").entries.associate { it.key as String to it.value as Int }

private fun Color.argb(): String = "#%08x".format(toArgb())

private fun variants(hue: String): List<String> {
    val title = hue.replaceFirstChar(Char::uppercaseChar)
    return listOf(hue, "on$title", "${hue}Container", "on${title}Container")
}

private fun hueTable(name: String, colors: ColorScheme) = (0..359).chunked(4).joinToString("\n", "export var $name = [\n", "\n];\n") { row ->
    "    " + row.joinToString(" ") { degrees -> "\"" + variants("hue$degrees").joinToString("") { sceneColor(it, colors).argb().drop(3) } + "\"," }
}

private fun hues(): String =
    """// Generated from SceneHues.kt, record with: tools/build/gradle :desktopApp:test --tests '*SceneScriptTwinTest' -P$RECORD_PROPERTY

export var NAMED = { ${hueNames.entries.joinToString { "${it.key}: ${it.value}" }} };

// Six hex digits each of main, onMain, container and onContainer, by degree.
""" + hueTable("LIGHT", fallbackColorScheme(false)) + hueTable("DARK", fallbackColorScheme(true))

private val shapeNames = appMap("SceneOutlineKt", "MaterialOutlines").keys.map { it as String }

private fun shapeTable(name: String): String {
    val rows = outlinePoints(name).map { "%08x".format(it.toRawBits()) }.chunked(16)
    return "    $name: [\n" + rows.joinToString("") { "        \"${it.joinToString("")}\",\n" } + "    ],\n"
}

private fun shapes(): String =
    """// Generated from SceneOutline.kt, record with: tools/build/gradle:desktopApp:test --tests '*SceneScriptTwinTest' -P$RECORD_PROPERTY

// The points of an outline, x and y of each in turn as the eight hex digits of a float.
export var POINTS = {
""" + shapeNames.joinToString("", transform = ::shapeTable) + "};\n"

private fun assertRecorded(path: String, drawn: String) {
    val written = File(path)
    if (System.getProperty(RECORD_PROPERTY).toBoolean()) written.writeText(drawn)
    assertEquals(drawn, written.takeIf(File::exists)?.readText(), "record $path with -P$RECORD_PROPERTY and commit it")
}

private fun drawer(name: String) = ScenePlayer::class.java.declaredMethods.single { it.name == name }.apply { isAccessible = true }

private val drawLine = drawer("drawLine")
private val drawGoo = drawer("drawGoo")
private val drawLiquid = drawer("drawLiquid")
private val drawPicture = drawer("drawPicture")
private val brushOf = ScenePlayer::class.java.declaredMethods.single { it.name.startsWith("brush") }.apply { isAccessible = true }

private class SeenPainter(private val file: String, private val seen: MutableList<JsonElement>) : Painter() {
    private var faded = 1f

    override val intrinsicSize = Size.Unspecified

    override fun applyAlpha(alpha: Float): Boolean {
        faded = alpha
        return true
    }

    override fun DrawScope.onDraw() {
        seen += buildJsonObject {
            put("file", file)
            put("alpha", faded)
            put("width", size.width)
            put("height", size.height)
        }
    }
}

private class DrawnPath(val outline: JsonArray, val color: String, val width: Float?)

private class Drawn(val paths: List<DrawnPath>, val discs: List<JsonElement>)

private fun ScenePlayer.drawn(draw: Method, node: ScenePlayer.LiveNode): Drawn {
    val paths = mutableListOf<DrawnPath>()
    val discs = mutableListOf<JsonElement>()
    val canvas = Proxy.newProxyInstance(Canvas::class.java.classLoader, arrayOf(Canvas::class.java)) { _, method, args ->
        when {
            method.name == "drawPath" -> {
                val paint = args[1] as Paint
                val width = paint.strokeWidth.takeIf { paint.style == PaintingStyle.Stroke }
                paths.add(DrawnPath(commands(args[0] as Path), paint.color.argb(), width))
            }

            method.name.startsWith("drawCircle") -> {
                val centre = args[0] as Long
                val disc = listOf(Float.fromBits((centre shr 32).toInt()), Float.fromBits(centre.toInt()), args[1] as Float)
                discs.add(JsonArray(disc.map(::JsonPrimitive)))
            }

            else -> check(!method.name.startsWith("draw")) { "${draw.name} draws with ${method.name}" }
        }
        null
    } as Canvas
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, canvas, Size(1f, 1f)) { draw.invoke(this@drawn, this, node, UNIT, 1f) }
    return Drawn(paths, discs)
}

private fun ScenePlayer.drawnLine(node: ScenePlayer.LiveNode): JsonElement {
    val drawn = drawn(drawLine, node)
    val path = drawn.paths.singleOrNull() ?: return JsonNull
    return buildJsonObject {
        put("outline", path.outline)
        put("width", path.width)
        put("discs", JsonArray(drawn.discs))
    }
}

private fun ScenePlayer.drawnLayers(draw: Method, node: ScenePlayer.LiveNode) = JsonArray(
    drawn(draw, node).paths.map { path ->
        buildJsonObject {
            put("outline", path.outline)
            put("color", path.color)
        }
    },
)

private fun commands(path: Path): JsonArray {
    val out = mutableListOf<JsonElement>()
    for (segment in path) {
        out += JsonPrimitive(segment.type.name)
        out += segment.points.map { JsonPrimitive(it) }
    }
    return JsonArray(out)
}

private fun differ(at: String, app: Any?, shell: Any?): Nothing = fail("$at: app $app, shell $shell")

private fun JsonPrimitive.number(): Double? = if (isString || this is JsonNull || booleanOrNull != null) null else content.toDouble()

private fun assertSameCommands(app: JsonArray, shell: JsonArray, at: String) {
    val same = app.size == shell.size && app.zip(shell).all { (a, b) ->
        val number = a.jsonPrimitive.doubleOrNull
        if (number == null) a == b else abs(number - b.jsonPrimitive.content.toDouble()) <= CLOSE
    }
    if (!same) differ(at, app, shell)
}

private val Command = Regex("([MLQCZ])([^MLQCZ]*)")

private fun pathOf(data: String): Path = Path().apply {
    for (command in Command.findAll(data)) {
        val at = command.groupValues[2].split(' ').filter(String::isNotEmpty).map(String::toFloat)
        when (command.groupValues[1]) {
            "M" -> moveTo(at[0], at[1])
            "L" -> lineTo(at[0], at[1])
            "Q" -> quadraticTo(at[0], at[1], at[2], at[3])
            "C" -> cubicTo(at[0], at[1], at[2], at[3], at[4], at[5])
            else -> close()
        }
    }
}

private fun assertSameColor(app: String, shell: String, at: String) {
    val apart = app.drop(1).chunked(2).zip(shell.drop(1).chunked(2)).maxOf { (a, b) -> abs(a.toInt(16) - b.toInt(16)) }
    if (app.length != shell.length || apart > 1) differ(at, app, shell)
}

private const val REACH = 300
private const val LIVING_MS = 32
private const val DUMP = """
function ownView(v) {
  var own = JSON.parse(JSON.stringify(Object.assign({}, v, { children: [] })));
  own.children = v.children;
  return own;
}
function viewed(v) {
  var shapes = v.shapes.map(function (s) {
    delete s.frame;
    var disc = /^M(\S+) (\S+)A(\S+) /.exec(s.d);
    if (disc) { s.disc = [Number(disc[1]) + Number(disc[3]), Number(disc[2]), Number(disc[3])]; delete s.d; }
    return s;
  });
  return { x: v.x, y: v.y, scale: v.scale, rotation: v.rotation, opacity: v.opacity, clip: v.clip, out: v.out, clipKind: v.clipKind,
    reach: v.reach, ink: v.ink, shapes: shapes };
}
function dumpNode(n, time, cutting) {
  var nums = {}, lists = {}, colors = {};
  Object.keys(n.colors).forEach(function (k) { colors[k] = colorNow(n, k); });
  Object.keys(n.nums).forEach(function (k) { nums[k] = n.nums[k].now(time); });
  Object.keys(n.lists).forEach(function (k) { lists[k] = n.lists[k].map(function (v) { return v.now(time); }); });
  var outline = n.kind === "shape" ? shapeData(n, 1.5, time) : n.kind === "path" ? drawingData(n, 1.5) : null;
  var cut = clipData(n, 1.5, time);
  var layers = cutting ? null : n.kind === "goo" ? gooData(p, n, 1.5) : n.kind === "liquid" ? liquidData(p, n, 1.5) : null;
  var said = function (words) { return words === null ? null : "'" + filled(words, time.wallMs); };
  var view = cutting ? null : ownView(viewData(p, n, 1.5, 300, null));
  var runs = view === null ? [] : view.runs;
  runs.forEach(function (run) { run.text = "'" + run.text; });
  var text = n.text === null ? null : { shown: said(n.text.text), before: said(n.text.before), face: n.text.face, progress: n.text.progress(), runs: runs };
  var hung = view === null ? null : view.picture;
  var picture = hung === null ? null : { saturation: hung.saturation, layers: hung.layers.filter(function (l) { return l.alpha > 0; })
    .map(function (l) { return { file: l.file, alpha: l.alpha, width: hung.width, height: hung.height }; }) };
  return { picture: picture, text: text,layers: layers, id: n.id, kind: n.kind, presence: presence(n), enter: enterScale(n), nums: nums, lists: lists, colors: colors,
    outline: outline, cut: cut, out: n.clip !== null && !!n.clip.words.out, line: n.kind === "line" && !cutting ? lineData(n, 1.5, time) : null,
    view: view === null ? null : viewed(view),
    clip: n.clip === null ? null : dumpNode(n.clip, time, true), children: (view === null ? n : view).children.map(function (c) { return dumpNode(c, time); }) };
}
function dump(p, awake) {
  return JSON.stringify({ due: p.due(awake), tick: p.tickMs(), width: p.width(), height: p.height(), seconds: p.time.seconds, loops: p.loops(), turns: p.clockTurns(), plate: p.plateColor(),
    roots: p.roots.map(function (n) { return dumpNode(n, p.time); }) });
}
var p;
"""

private class Twin(val js: QuickJs) {
    private val app = ScenePlayer(shellTexts)
    private var colors = fallbackColorScheme(false)
    private val api = ApiScenes()
    private var frame = 0
    private val drawnByShell = HashMap<String, JsonArray>()
    private val painted = mutableListOf<JsonElement>()
    private val painters = HashMap<String, Painter>()

    private val wall get() = DRAWN_AT + frame * 1000L / 60

    var mostLayers = 0
        private set

    var baselineClose = RUN_CLOSE

    var shellSettles = false
        private set
    private var awake = true
    val appSettles get() = app.settling
    val kinds = mutableSetOf<NodeKind>()

    suspend fun start() {
        js.evaluate<Any?>("p = createPlayer();")
    }

    suspend fun paint(dark: Boolean) {
        colors = fallbackColorScheme(dark)
        js.evaluate<Any?>("p.paint(null, $dark);")
    }

    suspend fun show(wire: Scene) {
        app.show(checkNotNull(sceneOf(wire)), colors, wall)
        val json = checkNotNull(api.of(wire, own = false)).json
        js.evaluate<Any?>("p.show($json, $wall);")
        shellSettles = js.evaluate<Boolean>("p.settling")
    }

    suspend fun step(awake: Boolean = true) {
        frame++
        this.awake = awake
        app.step(FRAME_S, awake, wall)
        shellSettles = js.evaluate<Boolean>("p.step(1 / 60, $awake, $wall); p.settling")
    }

    suspend fun showBuilt(scene: AppScene) {
        app.show(scene, colors, wall)
        js.evaluate<Any?>("p.show(${api.built(scene).json}, $wall);")
        shellSettles = js.evaluate<Boolean>("p.settling")
    }

    /** [loaded] maps a file to whether it can be drawn; one still loading is absent. */
    suspend fun hang(loaded: Map<String, Boolean>) {
        val images = loaded.mapValues { (file, drawn) -> if (drawn) painters.getOrPut(file) { SeenPainter(file, painted) } else null }
        app.hang(images, animate = true)
        val asked = JsonObject(loaded.mapValues { JsonPrimitive(it.value) })
        shellSettles = js.evaluate<Boolean>("p.hang($asked, true); p.settling")
    }

    suspend fun compareTaps(wire: Scene, turned: Boolean, where: String): Int {
        val scene = checkNotNull(sceneOf(wire))
        val face = if (turned) checkNotNull(scene.back) else scene
        return compareTaps(face, checkNotNull(api.of(wire, own = true)).json, turned, where)
    }

    suspend fun compareBuiltTaps(scene: AppScene, where: String): Int = compareTaps(scene, api.built(scene).json, turned = false, where)

    private suspend fun compareTaps(face: AppScene, json: JsonElement, turned: Boolean, where: String): Int {
        val targets = face.tapTargets(shellTexts::widthOf, wall)
        val asked = "JSON.stringify(tapTargets(sideOf($json, $turned), $wall))"
        same(JsonArray(targets.map(::tapState)), Json.parseToJsonElement(js.evaluate<String>(asked)), where, RUN_CLOSE)
        return targets.size
    }

    private fun tapState(target: TapTarget) = buildJsonObject {
        put("id", target.id)
        put(
            "tap",
            buildJsonObject {
                put("act", target.tap.act)
                target.tap.number?.let { put("number", it) }
                target.tap.text?.let { put("text", it) }
                if (target.tap.friends) put("friends", true)
            },
        )
        put(
            "box",
            buildJsonObject {
                put("left", target.box.left)
                put("top", target.box.top)
                put("right", target.box.right)
                put("bottom", target.box.bottom)
            },
        )
        put(
            "pivot",
            buildJsonObject {
                put("x", target.pivot.x)
                put("y", target.pivot.y)
            },
        )
    }

    suspend fun compare(where: String) {
        val shell = Json.parseToJsonElement(js.evaluate<String>("dump(p, $awake)"))
        same(appState(), shell, "$where, frame $frame")
    }

    private fun outline(node: ScenePlayer.LiveNode): JsonElement = when (node.kind) {
        NodeKind.SHAPE -> commands(node.shapePath(UNIT, app.time))
        NodeKind.PATH -> commands(node.drawing.path(UNIT))
        NodeKind.GROUP, NodeKind.LINE, NodeKind.GOO, NodeKind.LIQUID, NodeKind.TEXT, NodeKind.ICON, NodeKind.PICTURE -> JsonNull
    }

    private fun layers(node: ScenePlayer.LiveNode): JsonElement = when (node.kind) {
        NodeKind.GOO -> app.drawnLayers(drawGoo, node)
        NodeKind.LIQUID -> app.drawnLayers(drawLiquid, node)
        NodeKind.GROUP, NodeKind.SHAPE, NodeKind.PATH, NodeKind.LINE, NodeKind.TEXT, NodeKind.ICON, NodeKind.PICTURE -> JsonNull
    }

    private fun cut(node: ScenePlayer.LiveNode): JsonElement {
        val clip = node.clip ?: return JsonNull
        val at = Offset(clip.num("x", 0f, app.time) * UNIT, clip.num("y", 0f, app.time) * UNIT)
        return commands(Path().apply { addPath(clip.shapePath(UNIT, app.time), at) })
    }

    private fun appDue(): Number? = when {
        app.settling -> 0
        app.loops && (awake || app.clockTurns) -> LIVING_MS
        else -> app.tickMs()?.coerceAtLeast(1)
    }

    private fun colour(node: ScenePlayer.LiveNode, key: String) = node.color(key)?.argb() ?: "transparent"

    private fun view(node: ScenePlayer.LiveNode) = buildJsonObject {
        put("x", node.num("x", 0f, app.time) * UNIT)
        put("y", node.num("y", 0f, app.time) * UNIT)
        put("scale", node.num("scale", 1f, app.time) * node.enterScale)
        put("rotation", node.num("rotate", 0f, app.time))
        put("opacity", (node.num("alpha", 1f, app.time) * node.presence).coerceIn(0f, 1f))
        put("clip", cut(node))
        put("out", node.clip?.word("out") == "true")
        put("clipKind", node.clip?.kind?.name?.lowercase())
        put("reach", if (node.clip == null) 0 else REACH)
        put("ink", node.color("fill")?.argb() ?: "#ff000000")
        put("shapes", JsonArray(shapes(node)))
    }

    private fun shapes(node: ScenePlayer.LiveNode): List<JsonElement> = when (node.kind) {
        NodeKind.SHAPE -> listOf(
            buildJsonObject {
                put("d", commands(node.shapePath(UNIT, app.time)))
                put("fill", colour(node, "fill"))
                put("gradient", gradient(node))
                put("stroke", colour(node, "stroke"))
                put("width", if (node.color("stroke") == null) -1f else node.num("width", 2f, app.time) * UNIT)
            },
        )

        NodeKind.PATH -> listOf(
            buildJsonObject {
                put("d", commands(node.drawing.path(UNIT)))
                put("fill", colour(node, "fill"))
                put("kind", "path")
            },
        )

        NodeKind.GOO, NodeKind.LIQUID -> app.drawnLayers(if (node.kind == NodeKind.GOO) drawGoo else drawLiquid, node).map { layer ->
            buildJsonObject {
                put("d", (layer as JsonObject).getValue("outline"))
                put("fill", layer.getValue("color"))
            }
        }

        NodeKind.LINE -> lineShapes(node)

        NodeKind.GROUP, NodeKind.TEXT, NodeKind.ICON, NodeKind.PICTURE -> emptyList()
    }

    private fun gradient(node: ScenePlayer.LiveNode): JsonElement {
        if (node.color("fill2") == null) return JsonNull
        val fill = checkNotNull(node.color("fill")) { "${node.id} has fill2 and no fill" }
        val brush = brushOf.invoke(app, node, fill.value.toLong(), UNIT) as Brush
        fun field(name: String) = brush.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(brush)
        fun point(name: String) = (field(name) as Long).let { Float.fromBits((it shr 32).toInt()) to Float.fromBits(it.toInt()) }
        val colors = (field("colors") as List<*>).map { (it as Color).argb() }
        val radial = brush.javaClass.simpleName == "RadialGradient"
        val w = node.num("w", 40f, app.time) * UNIT / 2
        val h = node.num("h", node.num("w", 40f, app.time), app.time) * UNIT / 2
        val angle = node.num("angle", 90f, app.time) * PI.toFloat() / 180f
        // A radial brush has no ends and a linear one no radius: the shell sends both, so the other half is worked out here.
        val (start, end) = if (radial) {
            (-cos(angle) * w to -sin(angle) * h) to (cos(angle) * w to sin(angle) * h)
        } else {
            point("start") to point("end")
        }
        return buildJsonObject {
            put("radial", radial)
            put("radius", if (radial) field("radius") as Float else maxOf(w, h, 1f))
            put("x1", start.first)
            put("y1", start.second)
            put("x2", end.first)
            put("y2", end.second)
            put("from", colors[0])
            put("to", colors[1])
        }
    }

    private fun lineShapes(node: ScenePlayer.LiveNode): List<JsonElement> {
        val drawn = app.drawn(drawLine, node)
        val path = drawn.paths.singleOrNull() ?: return emptyList()
        val color = colour(node, "fill")
        fun disc(x: Float, y: Float, r: Float) = buildJsonObject {
            put("disc", JsonArray(listOf(x, y, r).map(::JsonPrimitive)))
            put("fill", color)
        }
        val points = checkNotNull(node.points).points
        val width = path.width
        if (width != null) {
            val still = points.indices.all { abs(points[it] - points[it % 2]) <= 0.001f }
            if (still) return listOf(disc(points[0] * UNIT, points[1] * UNIT, width / 2))
            return listOf(
                buildJsonObject {
                    put("d", path.outline)
                    put("stroke", color)
                    put("width", width)
                },
            )
        }
        val floor = node.nums["floor"]?.now(app.time)
        val area = buildJsonObject {
            put("d", path.outline)
            put("fill", color)
            put("gradient", if (floor == null || node.color("fill2") == null) JsonNull else fade(floor * UNIT, color, colour(node, "fill2")))
        }
        return listOf(area) + drawn.discs.map { at ->
            val (x, y, r) = (at as JsonArray).map { it.jsonPrimitive.content.toFloat() }
            disc(x, y, r)
        }
    }

    private fun fade(floor: Float, from: String, to: String) = buildJsonObject {
        put("radial", false)
        put("x1", 0f)
        put("y1", 0f)
        put("x2", 0f)
        put("y2", floor)
        put("from", from)
        put("to", to)
    }

    private fun appState() = buildJsonObject {
        put("due", appDue())
        put("width", app.extent.width)
        put("height", app.extent.height)
        put("seconds", app.time.seconds)
        put("loops", app.loops)
        put("turns", app.clockTurns)
        put("tick", app.tickMs())
        put("plate", app.plateColor().argb())
        put("roots", JsonArray(app.roots.map { dump(it) }))
    }

    private fun dump(node: ScenePlayer.LiveNode, cutting: Boolean = false): JsonElement = buildJsonObject {
        kinds += node.kind
        put("id", node.id)
        put("kind", node.kind.name.lowercase())
        put("presence", node.presence)
        put("enter", node.enterScale)
        put("nums", JsonObject(node.nums.mapValues { JsonPrimitive(it.value.now(app.time)) }))
        put("lists", JsonObject(node.lists.mapValues { list -> JsonArray(list.value.map { JsonPrimitive(it.now(app.time)) }) }))
        val colors = listOf("fill", "fill2", "stroke").mapNotNull { key -> node.color(key)?.let { key to JsonPrimitive(it.argb()) } }
        put("colors", JsonObject(colors.toMap()))
        put("outline", outline(node))
        put("cut", cut(node))
        put("out", node.clip?.word("out") == "true")
        put("line", if (node.kind == NodeKind.LINE && !cutting) app.drawnLine(node) else JsonNull)
        put("layers", if (cutting) JsonNull else layers(node))
        put("text", node.text?.let { said(node, it) } ?: JsonNull)
        put("picture", if (node.picture == null || cutting) JsonNull else picture(node))
        put("view", if (cutting) JsonNull else view(node))
        put("clip", node.clip?.let { dump(it, cutting = true) } ?: JsonNull)
        put("children", JsonArray(node.children.map { dump(it) }))
    }

    private fun picture(node: ScenePlayer.LiveNode): JsonElement {
        painted.clear()
        app.drawn(drawPicture, node)
        mostLayers = maxOf(mostLayers, painted.size)
        return buildJsonObject {
            put("saturation", node.num("saturation", 1f, app.time).coerceIn(0f, 1f))
            put("layers", JsonArray(painted.toList()))
        }
    }

    private fun said(node: ScenePlayer.LiveNode, live: LiveText) = buildJsonObject {
        put("shown", "'" + filled(live.text, app.time))
        put("before", live.before?.let { "'" + filled(it, app.time) })
        put("face", live.face)
        put("progress", live.progress)
        put("runs", runs(node, live))
    }

    private fun runs(node: ScenePlayer.LiveNode, live: LiveText): JsonArray {
        val face = live.face.takeIf { it in shellFaces } ?: "strong"
        val runs = mutableListOf<JsonElement>()
        shellTexts.place(live, node, UNIT, 1f, app.time) { layout, at, k, alpha ->
            val style = layout.layoutInput.style
            for (line in 0 until layout.lineCount) {
                val left = layout.getLineLeft(line)
                runs += buildJsonObject {
                    put("text", "'" + layout.shownLine(line))
                    val tabular = style.fontFeatureSettings == "tnum"
                    val font = if (style.fontFamily == shellCyrillic) "$face-cyrillic" else face
                    put("font", if (tabular && face != "mono") "$font-tabular" else font)
                    put("x", (at.x + left) * k)
                    put("y", (at.y + if (line == 0) layout.firstBaseline else layout.lastBaseline) * k)
                    put("size", style.fontSize.value * k)
                    val shown = layout.shownLine(line)
                    // A line's right edge leaves its ellipsis out.
                    val cut = shown.endsWith('\u2026')
                    val width = if (cut) shellTexts.widthOf(shown, face, tabular) * style.fontSize.value else layout.getLineRight(line) - left
                    put("width", width * k)
                    put("alpha", alpha)
                }
            }
        }
        return JsonArray(runs)
    }

    private fun same(app: JsonElement, shell: JsonElement?, at: String, close: Double = CLOSE) {
        when (app) {
            is JsonObject -> {
                if (shell !is JsonObject) differ(at, app, shell)
                if (app.keys != shell.keys) assertEquals(app.keys.sorted(), shell.keys.sorted(), at)
                app.forEach { (key, value) ->
                    val other = shell[key]
                    val drawn = key in outlineKeys && other is JsonPrimitive && other.isString
                    val loose = when (key) {
                        "runs" -> RUN_CLOSE
                        "alpha" -> CLOSE
                        "y" -> if (close == RUN_CLOSE) baselineClose else close
                        else -> close
                    }
                    same(value, if (drawn) drawnByShell.getOrPut(other.content) { commands(pathOf(other.content)) } else other, "$at.$key", loose)
                }
            }

            is JsonArray -> {
                if (shell !is JsonArray || shell.size != app.size) differ(at, app, shell)
                app.forEachIndexed { index, value -> same(value, shell[index], "$at[$index]", close) }
            }

            is JsonPrimitive -> {
                val number = app.number()
                if (app.isString && app.content.startsWith("#")) {
                    assertSameColor(app.content, (shell as JsonPrimitive).content, at)
                } else if (number == null) {
                    assertEquals(app, shell, at)
                } else {
                    val other = (shell as? JsonPrimitive)?.number()
                    val near = other != null && abs(number - other) <= close
                    if (!near) differ(at, number, shell)
                }
            }
        }
    }
}

private suspend fun withTwin(body: suspend (suspend () -> Twin) -> Unit) {
    val js = QuickJs.create(Dispatchers.Unconfined)
    try {
        js.loadScene()
        js.evaluate<Any?>(DUMP)
        body { Twin(js).also { it.start() } }
    } finally {
        js.close()
    }
}

private suspend fun Twin.change(to: Scene, where: String, frames: Int = LONGEST_CHANGE) {
    show(to)
    follow(where, frames)
}

private suspend fun Twin.follow(where: String, frames: Int = LONGEST_CHANGE) {
    compare("$where, taken")
    for (frame in 1..frames) {
        step()
        assertTrue(appSettles || !shellSettles, "$where: the shell still moves at frame $frame, the app rests")
        if (frame in moments) compare(where)
        if (!appSettles && frame > moments.max()) break
    }
    compare("$where, end")
}

private fun <T> TileResult<T>.value(): T = (this as? TileResult.Ok<T>)?.value ?: error("tile: $this")

private suspend fun drawnExamples(): Map<String, List<Scene>> = TileGuide.examples.flatMap { key ->
    val runner = TileRunner(key, checkNotNull(TileGuide.example(key)), TileGuide.exampleSource(key))
    val states = runner.states(DRAWN_AT).value()
    sizes.map { (cols, rows) ->
        "$key ${cols}x$rows" to (listOf(null) + states.values).map { runner.render(TileInput(cols, rows, DRAWN_AT, it)).value() }
    }
}.toMap()

private fun rest(value: Float) = Num(value_ = value)

private fun loop(ease: Ease, vararg keys: Float) = Num(loop = Loop(keys = keys.toList(), seconds = 0.7f, phase = 0.3f, ease = ease))

private fun span(from: Float, to: Float) = Num(span = Span(from = from, to = to, start_ms = DRAWN_AT - 1000, end_ms = DRAWN_AT + 4000))

private fun shape(id: String, x: Float, delay: Float = 0f, y: Num? = null, clip: SceneNode? = null, fill: String = "", stroke: String = "") =
    SceneNode(id = id, x = rest(x), y = y, delay = delay, clip = clip, fill = fill, shape = SceneShape("circle", w = rest(20f), stroke = stroke))

private fun outlined(id: String, name: String, x: Float, clip: SceneNode? = null, trim: List<Float> = emptyList()) =
    SceneNode(id = id, x = rest(x), clip = clip, shape = SceneShape(name, w = rest(48f), h = rest(32f), trim = trim.map(::rest)))

private fun drawing(id: String, d: String, clip: SceneNode? = null) = SceneNode(id = id, clip = clip, path = ScenePath(d = d))

private fun lined(
    id: String,
    points: List<Float>,
    straight: Boolean = false,
    width: Float = 3f,
    width2: Float? = null,
    floor: Float? = null,
    fill: String = "primary",
) = SceneNode(
    id = id,
    fill = fill,
    line = SceneLine(points = points, width = rest(width), width2 = width2?.let(::rest), floor = floor?.let(::rest), straight = straight),
)

private fun linesOnly(moved: Boolean): List<SceneNode> {
    val bent = if (moved) {
        listOf(0f, 50f, 30f, 8f, 30f, 8f, 55f, 40f, 90f, 12f, 70f, 30f)
    } else {
        listOf(4f, 30f, 20f, 10f, 44f, 10f, 60f, 44f, 100f, 20f)
    }
    val string = lined("string", listOf(-20f, -12f, 20f, -8f, -4f, if (moved) 6f else 14f), fill = "")
    return listOf(
        lined("curve", bent),
        lined("straight", bent, straight = true),
        lined("taper", bent, width = 8f, width2 = if (moved) 1f else 0.5f),
        lined("even", bent, width = 4f, width2 = 4.005f),
        lined("area", bent, floor = if (moved) 64f else 50f),
        lined("pair", listOf(8f, 8f, 90f, if (moved) 60f else 20f)),
        lined("short", if (moved) listOf(1f, 1f) else listOf(0f, 0f, 40f, 20f)),
        lined("unfilled", bent, fill = ""),
        outlined("strung", "square", 80f, clip = string),
    )
}

private fun outlinesOnly(moved: Boolean): Scene {
    fun pick(before: String, after: String) = if (moved) after else before
    val hole = SceneNode(id = "hole", x = rest(if (moved) 9f else 2f), y = rest(3f), shape = SceneShape(pick("circle", "cookie4"), w = rest(16f)))
    val rim = SceneNode(id = "rim", out_ = true, shape = SceneShape(pick("round:2:0.2", "lobes:6:0.3"), w = rest(if (moved) 30f else 20f)))
    val nodes = listOf(
        outlined("named", pick("circle", "cookie9"), 10f),
        outlined("lobes", pick("lobes:5:0.2", "lobes:8:0.35"), 20f),
        outlined("round", pick("round:2:0.2", "round:0.5:1"), 30f),
        outlined("svg", pick("M0 0H1V1Z", "M.5 0C1 0 1 1 .5 1S0 0 .5 0Z"), 40f),
        outlined("trim", "square", 50f, trim = if (moved) listOf(0.3f, 1.2f) else listOf(0.1f, 0.6f)),
        outlined("empty", "heart", 55f, trim = if (moved) listOf(0f, 1f) else listOf(0.4f, 0.4f)),
        outlined("sprung", "cookie9", 58f, trim = if (moved) listOf(0f, 0.5f) else listOf(0.6f, 0.9f)),
        outlined("cut", "pill", 60f, clip = hole),
        outlined("rimmed", "square", 70f, clip = rim),
        outlined("pathed", "square", 75f, clip = SceneNode(id = "window", x = rest(4f), y = rest(-3f), path = ScenePath(d = pick("M0 0H9V9Z", "M2 1H20V12Z")))),
        drawing("same", pick("M0 0L20 0Q30 10 20 20C10 30 5 30 0 20Z", "M5 5L40 2Q50 20 35 30C25 45 5 40 2 25Z")),
        drawing("other", pick("M0 0H10V10Z", "M0 0A10 12 20 0 1 20 20"), clip = hole),
        SceneNode(id = "group", group = SceneGroup(children = listOfNotNull(drawing("born", "m4 4h8v8z").takeIf { moved }))),
    )
    return Scene(width = 152f, height = 72f, nodes = nodes + linesOnly(moved))
}

private fun fluidsOnly(moved: Boolean): Scene {
    fun blobs(vararg values: Float) = values.map(::rest)
    val x = if (moved) 96f else 40f
    val bobbing = blobs(x, 30f, 11f, 60f) + loop(Ease.EASE_UNSPECIFIED, 20f, 52f) + rest(9f)
    val pool = SceneNode(
        id = "pool",
        fill = "primary",
        fill2 = if (moved) "tertiary" else "primaryContainer",
        goo = SceneGoo(blobs = bobbing, floor = rest(if (moved) 48f else 60f), wave = rest(3f), speed = rest(2f)),
    )
    // Without a floor, and on two diagonals of the grid, where a cell has only its opposite corners inside.
    val dots = blobs(20f, 20f, 1f, 24f, 24f, 1f, 40f, 24f, 1f, 44f, 20f, 1f, x, 50f, 9f, x + 14f, 50f, 7f, 80f, 12f, 0.2f)
    val drops = SceneNode(id = "drops", fill = "secondary@0.5", goo = SceneGoo(blobs = dots, blend = rest(if (moved) 20f else 0f)))
    val hollow = SceneNode(id = "hollow", fill2 = "error", goo = SceneGoo(blobs = blobs(30f, 30f, 8f)))
    val water = SceneNode(
        id = "water",
        fill = "primary",
        fill2 = "secondary",
        liquid = SceneLiquid(level = rest(if (moved) 20f else 50f), amp = rest(4f), length = rest(if (moved) 50f else 90f)),
    )
    val behind = SceneNode(id = "behind", fill2 = "error", liquid = SceneLiquid())
    return Scene(width = if (moved) 200f else 152f, height = 72f, nodes = listOf(pool, drops, hollow, water, behind))
}

private val tickingWords = listOf(
    "{until:${DRAWN_AT + 1100}:ms}",
    "{since:${DRAWN_AT - 59_500}:ms} ago",
    "{until:${DRAWN_AT + 3_600_500}:hm}",
    "{since:${DRAWN_AT + 700}:hm}",
    "{until:${DRAWN_AT + 90_000_000}:d} days",
    "{until:${DRAWN_AT - 5}:ms} and {since:${DRAWN_AT - 61_000}:hm}",
    "{soon} {until:x:ms} 100%",
)

private fun textsOnly(moved: Boolean): Scene {
    val lines = tickingWords.mapIndexed { index, words ->
        val shown = if (moved && index % 2 == 0) tickingWords[(index + 1) % tickingWords.size] else words
        SceneNode(id = "line$index", y = rest(index * 9f), text = SceneText(shown, face = if (moved && index == 2) "mono" else ""))
    }
    fun pick(before: String, after: String) = if (moved) after else before
    val set = listOf(
        SceneText(pick("Top 12", "Top 13"), face = "body", size = rest(if (moved) 21f else 14f), align = "center", base = "top"),
        SceneText(pick("AV To. LT 1 ", "AV Ty. LP 2 "), face = "hero", align = "end", base = "mid"),
        SceneText(pick("a long line that has to shrink", "another long line to shrink 27"), face = "wide", max_w = rest(60f)),
        SceneText(pick("\u041f\u0440\u0438\u0432\u0435\u0442, AV 5", "\u041f\u043e\u043a\u0430, AV 12"), face = "body", align = "center"),
        SceneText(pick("Rain 7", "\u0414\u043e\u0436\u0434\u044c 7"), face = "light", max_w = rest(200f), base = "top"),
        SceneText(pick("18:45", "19:00"), face = "tall", align = "center", base = "mid"),
        SceneText(pick("no such face", "nor this one"), face = "nope"),
    ).mapIndexed { index, text -> SceneNode(id = "set$index", text = text) }
    val icons = listOf(
        SceneText(pick("play_arrow", "pause"), face = "icon"),
        SceneText(pick("no_such_icon", "home "), face = "icon", size = rest(24f), align = "end"),
    ).mapIndexed { index, icon -> SceneNode(id = "icon$index", icon = icon) }
    return Scene(width = 152f, height = 72f, nodes = lines + set + icons)
}

private fun cases(): List<Pair<String, Scene>> = File(CASES).listFiles { file -> file.extension == "json" }.orEmpty().sorted().map { file ->
    val case = Json.parseToJsonElement(file.readText()).jsonObject
    fun bytes(of: JsonObject) = checkNotNull(of.getValue("wire").jsonPrimitive.content.decodeBase64()).toByteArray()
    val pad = case["pad"]?.jsonObject
    var wire = bytes(case)
    if (pad != null) repeat(pad.getValue("count").jsonPrimitive.content.toInt()) { wire += bytes(pad) }
    file.name to Scene.ADAPTER.decode(wire)
}

private fun tapsOnly(): Scene {
    fun SceneNode.takes(number: Double? = null, text: String? = null, friends: Boolean = false) =
        copy(tap = Tap(act = id, number = number, text = text, friends = friends))

    fun words(id: String, text: SceneText) = SceneNode(id = id, x = rest(70f), y = rest(30f), text = text).takes()
    val shapes = listOf(
        shape("number", 20f).takes(number = 3.0),
        outlined("wide", "round:2:0.2", 30f).takes(text = "next"),
        outlined("tall", "round:0.5:1", 60f).copy(rotate = rest(30f), scale = rest(1.5f)).takes(friends = true),
        SceneNode(id = "moving", x = loop(Ease.entries.first(), 12f, 90f), y = span(4f, 40f), shape = SceneShape("circle", w = rest(10f))).takes(),
    )
    val texts = listOf(
        words("plain", SceneText("Rain 7")),
        words("shrunk", SceneText("a long line that has to shrink", face = "wide", max_w = rest(60f), align = "center", base = "mid")),
        words("ended", SceneText("{until:${DRAWN_AT + 90_000}:ms}", face = "mono", align = "end", base = "top", size = rest(24f))),
        words("cyrillic", SceneText("\u0414\u043e\u0436\u0434\u044c 7", face = "light")),
        words("faceless", SceneText("no such face", face = "nope")),
        words("blank", SceneText("  ")),
        SceneNode(id = "symbol", x = rest(8f), icon = SceneText("home", face = "icon", size = rest(24f))).takes(),
    )
    val curves = listOf(
        drawing("path", "M0 0C10 -20 30 40 20 20Q40 0 30 30Z").copy(x = rest(5f), y = rest(6f)).takes(),
        drawing("arc", "M0 0A10 10 0 0 1 20 20").takes(),
        lined("bent", listOf(4f, 30f, 20f, 10f, 44f, 12f), width = 8f, width2 = 14f).takes(),
        lined("area", listOf(4f, 30f, 20f, 10f, 44f, 12f), floor = 60f).takes(),
        lined("dot", listOf(4f, 30f)).takes(),
    )
    val fluids = listOf(
        SceneNode(id = "goo", goo = SceneGoo(blobs = listOf(30f, 20f, 8f, 50f, 24f, 12f).map(::rest), floor = rest(60f))).takes(),
        SceneNode(id = "liquid", liquid = SceneLiquid(level = rest(50f))).takes(),
        SceneNode(id = "half", liquid = SceneLiquid()).takes(),
    )
    val inner = SceneNode(id = "inner", x = rest(10f), rotate = rest(45f), group = SceneGroup(listOf(shape("leaf", 12f).takes())))
    val group = SceneNode(
        id = "group",
        x = rest(80f),
        y = rest(20f),
        rotate = rest(90f),
        scale = rest(0.5f),
        group = SceneGroup(listOf(shape("first", -16f).takes(), inner)),
    ).takes()
    val empty = SceneNode(id = "empty", group = SceneGroup()).takes()
    val back = SceneBack(plate = "surface", nodes = listOf(shape("behind", 40f).takes(number = 1.0), words("told", SceneText("back"))))
    return Scene(width = 152f, height = 72f, nodes = shapes + texts + curves + fluids + group + empty, back = back)
}

private fun TextLayoutResult.shownLine(line: Int): String {
    if (layoutInput.style.lineHeight == TextUnit.Unspecified) return layoutInput.text.text
    val end = getLineEnd(line, visibleEnd = true)
    val shown = layoutInput.text.text.substring(getLineStart(line), end).trimEnd('\n')
    val cut = line == lineCount - 1 && end < layoutInput.text.text.trimEnd().length
    return if (cut) "$shown\u2026" else shown.trimEnd(' ')
}

private const val RUSSIAN_TITLE =
    "\u041f\u0435\u0441\u043d\u044f \u043e \u0442\u043e\u043c, \u043a\u0430\u043a \u0434\u043e\u043b\u0433\u043e \u0438\u0434\u0451\u0442 \u0434\u043e\u0436\u0434\u044c"

private fun limitedTexts(moved: Boolean): AppScene {
    fun pick(before: String, after: String) = if (moved) after else before
    fun text(id: String, words: String, lines: Int, room: Float?, face: String = "strong", align: String = "start", base: String = "mid") = AppNode(
        id,
        NodeKind.TEXT,
        mapOf("x" to AppNum.Rest(70f), "y" to AppNum.Rest(20f), "size" to AppNum.Rest(14f)) + listOfNotNull(room?.let { "maxW" to AppNum.Rest(it) }),
        mapOf("text" to words, "face" to face, "align" to align, "base" to base, "fill" to "onSurface"),
        emptyMap(),
        emptyList(),
        null,
        tap = Tap(act = id),
        lines = lines,
    )
    val nodes = listOf(
        text("wraps", pick("Everything In Its Right Place", "Paranoid Android Remastered"), 2, 110f),
        text("ends", "A very long title that two lines cannot hold however they are broken", 2, 90f, align = "center"),
        text("one", pick("Weird Fishes and Arpeggi", "Nude"), 1, 80f, align = "end", base = "top"),
        text("word", "Antidisestablishmentarianism", 2, 70f, base = "base"),
        text("short", pick("Reckoner", "Videotape"), 2, 120f, align = "center"),
        text("cyrillic", RUSSIAN_TITLE, 2, 80f),
        text("broken", "one\ntwo\nthree", 2, 90f, face = "body"),
        text("open", "no room given", 1, null, align = "center"),
        text("blank", "", 2, 90f),
    ) + listOf(40f, 44f, 48f, 52f).flatMap { room ->
        listOf("center", "end").map { align -> text("spaced $align $room", "i i i i i i i i i i i i i i i i i i i i", 1, room, align = align) }
    }
    return AppScene(152f, 72f, "surfaceContainerHighest", nodes)
}

private fun picturesOnly(cover: String?, width: Float = 40f, saturation: Float = 1f): AppScene {
    fun picture(id: String, x: Float, file: String?, sizes: Map<String, Float>) = AppNode(
        id,
        NodeKind.PICTURE,
        (mapOf("x" to x, "y" to 36f) + sizes).mapValues { AppNum.Rest(it.value) },
        emptyMap(),
        emptyMap(),
        emptyList(),
        null,
        file = file,
    )
    val inner = picture("face", 0f, "/face", mapOf("w" to 20f))
    val group = AppNode("set", NodeKind.GROUP, mapOf("x" to AppNum.Rest(100f)), emptyMap(), emptyMap(), listOf(inner), null)
    val art = picture("cover", 30f, cover, mapOf("w" to width, "h" to 30f, "saturation" to saturation))
    return AppScene(152f, 72f, "surfaceContainerHighest", listOf(art, group))
}

private fun numbersOnly(moved: Boolean): Scene {
    val x = if (moved) 90f else 20f
    val eases = Ease.entries.mapIndexed { index, ease ->
        shape("ease$index", x, y = loop(ease, 4f, 40f, if (moved) 20f else 10f), fill = if (moved) "redContainer" else "onSurface")
    }
    val group = SceneNode(
        id = "group",
        x = rest(x),
        rotate = rest(if (moved) 90f else 0f),
        alpha = rest(if (moved) 0.4f else 1f),
        group = SceneGroup(children = listOfNotNull(shape("child", x, delay = 100f), shape("born", 5f, delay = 50f, fill = "hue98").takeIf { moved })),
    )
    val goo = SceneNode(id = "goo", goo = SceneGoo(blobs = listOf(rest(x), rest(30f), rest(8f)), floor = rest(60f), speed = rest(if (moved) 0f else 1f)))
    val liquid = SceneNode(id = "liquid", liquid = SceneLiquid(level = rest(if (moved) 0.8f else 0.2f), amp = span(2f, x)))
    val outline = if (moved) "" else "apart(primary,surface,0.6)@0.8"
    val clipped = shape("clipped", x, clip = shape("hole", x / 2), fill = "mix(tertiary,${if (moved) "blue" else "error"},0.4)", stroke = outline)
    val gone = shape("gone", 40f).takeIf { !moved }
    val plate = if (moved) "primaryContainer" else "surfaceContainerHighest"
    return Scene(width = if (moved) 312f else 152f, height = 72f, plate = plate, nodes = eases + listOfNotNull(group, goo, liquid, clipped, gone))
}

class SceneScriptTwinTest {
    @Test
    fun theShellHasTheHuesOfTheApp() = assertRecorded(HUES, hues())

    @Test
    fun theShellHasTheShapesOfTheApp() = assertRecorded(SHAPES, shapes())

    @Test
    fun theShellHasTheFontWidthsOfTheApp() =
        assertRecorded(FONTS, fonts("tools/build/gradle :desktopApp:test --tests '*SceneScriptTwinTest' -P$RECORD_PROPERTY"))

    @Test
    fun theShellTracesEveryNamedOutlineAsTheApp() = runTest {
        val names = shapeNames + listOf(
            "Circle", "COOKIE9", "unknown", "constructor", "", "lobes", "lobes:", "lobes:-1:-1", "lobes:999999:9", "lobes:5:NaN",
            "lobes:3.9:0.3", "round", "round:0:0", "round:1e38:1e38", "round:1:0.5", "round:2:0.5", "round:0.5:0.1", "round:1:0.001",
            "round:-1:1", "M0 0H1V1Z", "M.5 0A.5.5 0 1 1 .5 1A.5.5 0 1 1 .5 0Z", "M0 0C0 1 1 1 1 0Z", "M0 0Q.5 1 1 0",
            "M0 0L0 0M.2 .2H.8V.9Z", "M0 0L1 0M0 1L1 1", "M0 0", "M1e9", "M0 0X1 1",
        )
        withTwin { twin ->
            val js = twin().js
            for (name in names) {
                val asked = "JSON.stringify(Array.from(Outlines.outlinePoints(${JsonPrimitive(name)})))"
                val shell = Json.parseToJsonElement(js.evaluate<String>(asked)) as JsonArray
                val app = outlinePoints(name)
                assertEquals(app.size, shell.size, name)
                app.forEachIndexed { index, value ->
                    val other = shell[index].jsonPrimitive.content.toDouble()
                    assertTrue(abs(value - other) <= SAME_POINT, "$name at $index: app $value, shell $other")
                }
            }
        }
    }

    @Test
    fun theShellReadsPathDataAsTheApp() = runTest {
        val written = listOf(
            "M0 0H10V10Z", "m5,5 l10 0 0 10 -10 0z", "M1 2 3 4 5 6", "m1 2 3 4", "L5 5", "M0 0ZZL5 5", "M0 0L5 5ZL7 7", "M0 0Zm5 5l1 1",
            "M0 0L0 0Z", "M0 0L10 10L0 0Z", "M1 1M2 2L3 3", "M1 1L3 3M5 5", "M0 0C1 2 3 4 5 6S7 8 9 10", "M0 0S7 8 9 10s1 2 3 4",
            "M2 3c1 2 3 4 5 6s7 8 9 10 1 1 2 2", "M0 0Q1 2 3 4T5 6t7 8", "M1 1T5 6q1 1 2 2t3 3", "M0 0C1 1 2 2 3 3T9 9",
            "M0 0A10 10 0 0 1 20 20", "M0 0a5 10 30 1 0 8 8 5 5 0 0 1 2 2l1 1", "M0 0A1 1 0 1 1 40 0", "M0 0A0 5 0 0 1 4 4l1 1",
            "M0 0A5 5 0 0 1 0 0L3 3", "M-1-2L.5.5 1e1,2E1", "M+1 2L3 4", "M0 0 junk 5 5", "M0 0H1 2 3v1 2", "M0 0L1",
            " M 0 0 z m 1 1 h 2 z ", "", "Z", "zL1 1", "M0 0X1 1", "M0.1 0.2l0.3 0.4l0.5 0.6z l1 1",
        )
        withTwin { twin ->
            val js = twin().js
            for (words in written) {
                val app = LiveDrawing().apply { aim(words, animate = false) }.path(UNIT)
                val asked = "var s = Outlines.pathSteps(${JsonPrimitive(words)}); Outlines.dataOf(s.types, s.points, $UNIT)"
                val shell = commands(pathOf(js.evaluate<String>(asked)))
                assertSameCommands(commands(app), shell, "`$words`")
            }
        }
    }

    @Test
    fun theShellEndsATextOfLimitedLinesAsTheApp() = runTest {
        withTwin { start ->
            val twin = start()
            // Skia rounds the height of a line, the shell sets the exact pitch.
            twin.baselineClose = 0.5
            for (moved in listOf(false, true, false)) {
                val scene = limitedTexts(moved)
                val where = "limited lines, moved $moved"
                twin.showBuilt(scene)
                twin.compare("$where, taken")
                for (frame in 1..60) {
                    twin.step()
                    if (frame in moments) twin.compare(where)
                }
                assertTrue(twin.compareBuiltTaps(scene, "$where, taps") > 0)
            }
        }
    }

    @Test
    fun theLinesOfATextStandItsLineHeightApart() = runTest {
        withTwin { start ->
            val twin = start()
            // Skia rounds the height of a line, the shell sets the exact pitch.
            twin.baselineClose = 0.5
            val title = AppNode(
                "title",
                NodeKind.TEXT,
                mapOf("x" to AppNum.Rest(1f), "y" to AppNum.Rest(20f), "size" to AppNum.Rest(22f), "maxW" to AppNum.Rest(150f)),
                mapOf("text" to "Everything In Its Right Place", "face" to "strong", "base" to "mid", "fill" to "onSurface"),
                emptyMap(),
                emptyList(),
                null,
                tap = Tap(act = "title"),
                lines = 2,
                lineHeight = 28f,
            )
            val scene = AppScene(152f, 72f, "surfaceContainerHighest", listOf(title))
            twin.showBuilt(scene)
            twin.compare("two lines of 28")
            val runs = Json.parseToJsonElement(twin.js.evaluate<String>("JSON.stringify(textData(p.roots[0], $UNIT, p.time))")).jsonArray
            val (first, second) = runs.map { it.jsonObject.getValue("y").jsonPrimitive.content.toDouble() }
            assertEquals(28.0 * UNIT, second - first, 0.5)
            assertTrue(twin.compareBuiltTaps(scene, "two lines of 28, taps") > 0)
        }
    }

    @Test
    fun theShellKeepsTheAppsLinesInAWiderFontOfItsOwn() = runTest {
        withTwin { start ->
            val twin = start()
            twin.showBuilt(limitedTexts(false))
            val laid = twin.js.evaluate<String>(
                "var wider = function (font, text) { return widthOf(font, text) * 1.25; }; " +
                    "JSON.stringify(p.roots.map(function (n) { return [textData(n, 1.5, p.time), textData(n, 1.5, p.time, wider)]; }))",
            )
            val texts = Json.parseToJsonElement(laid).jsonArray.map { pair -> pair.jsonArray.map { runs -> runs.jsonArray.map { it.jsonObject } } }
            assertTrue(texts.any { (app, _) -> app.size == 2 }, "no text of two lines in $laid")
            for ((app, shell) in texts) {
                assertEquals(app.map { it.getValue("text") }, shell.map { it.getValue("text") })
                for ((theirs, mine) in app.zip(shell)) {
                    fun JsonObject.width() = getValue("width").jsonPrimitive.content.toFloat()
                    assertTrue(mine.width() <= theirs.width() + 0.01f, "$mine is wider than $theirs")
                }
            }
        }
    }

    @Test
    fun theShellPlayerAgreesWithTheAppOnTheProtocolCases() = runTest {
        val drawn = cases().filter { (_, scene) -> sceneOf(scene) != null }
        assertTrue(drawn.size >= 4, "cases in ${File(CASES).absolutePath}: ${drawn.size}")
        withTwin { twin ->
            for ((name, scene) in drawn) {
                val player = twin()
                player.show(scene)
                repeat(3) { player.step() }
                player.compare(name)
            }
            val changing = twin()
            for ((name, scene) in drawn) changing.change(scene, "changed to $name", frames = 4)
            changing.change(outlinesOnly(true), "changed to outlines")
            changing.showBuilt(picturesOnly("/cover"))
            changing.hang(mapOf("/cover" to true))
            changing.follow("changed to pictures", frames = 4)
            assertEquals(NodeKind.entries.toSet(), changing.kinds, "kinds under the twin")
        }
    }

    @Test
    fun theShellHangsPicturesAsTheApp() = runTest {
        withTwin { start ->
            val twin = start()
            suspend fun turn(scene: AppScene, loaded: Map<String, Boolean>, where: String, frames: Int = LONGEST_CHANGE) {
                twin.showBuilt(scene)
                twin.hang(loaded)
                twin.follow(where, frames)
            }
            val face = "/face" to true
            turn(picturesOnly("/a"), emptyMap(), "nothing loaded")
            turn(picturesOnly("/a"), mapOf("/a" to true, face), "the first files arrive")
            turn(picturesOnly("/b", saturation = 0.3f), mapOf(face), "the next file still loads")
            turn(picturesOnly("/b", saturation = 0.3f), mapOf("/b" to true, face), "the next file crosses over", frames = 4)
            turn(picturesOnly("/c", width = 60f), mapOf("/c" to true, face), "another file in the middle of the cross")
            turn(picturesOnly("/broken"), mapOf("/broken" to false, face), "a file that cannot be read")
            turn(picturesOnly("/a"), mapOf("/a" to true, face), "a file after the broken one")
            turn(picturesOnly(null), mapOf(face), "no file")
            assertTrue(twin.mostLayers > 1, "no picture was drawn over another")

            val cached = start()
            cached.showBuilt(picturesOnly("/a"))
            cached.hang(mapOf("/a" to true, face))
            cached.follow("files loaded before the first frame", frames = 4)
        }
    }

    @Test
    fun theShellKeepsTheDinosEyeOfOverlappingContoursByTriangulatingThePath() = runTest {
        val tile = checkNotNull(cases().toMap()["scene--tile-ci.json"])
        fun paths(nodes: List<SceneNode>): List<String> = nodes.flatMap { listOfNotNull(it.path?.d) + paths(it.group?.children.orEmpty()) }
        val drawn = paths(tile.nodes)
        assertTrue(drawn.any { d -> d.count { it == 'M' } > 1 }, "no path of several contours in the ci tile")
        withTwin { twin ->
            val js = twin().js
            suspend fun frame(words: String, reach: Int) = Json.parseToJsonElement(
                js.evaluate<String>(
                    "var d = new LiveDrawing(); d.aim(${JsonPrimitive(words)}, false); " +
                        "JSON.stringify(drawingFrame({ drawing: d }, $UNIT, $reach))",
                ),
            )
            fun JsonElement.at(key: String) = jsonObject.getValue(key).jsonPrimitive.content.toFloat()
            for (words in drawn) {
                val app = LiveDrawing().apply { aim(words, animate = false) }.path(UNIT).getBounds()
                val box = frame(words, 10_000)
                val margins = listOf(
                    app.left - box.at("x"),
                    app.top - box.at("y"),
                    box.at("x") + box.at("width") - app.right,
                    box.at("y") + box.at("height") - app.bottom,
                )
                assertTrue(margins.all { it >= 1f && it < 2f }, "frame $box around $app of $words")
            }
            assertEquals(302f, frame("M0 0H200V20H0Z", 100).at("width"))
            assertEquals(JsonNull, frame("M-1e6 -1e6H1e6V1e6Z", 100))
            assertEquals(JsonNull, frame("", 100))
        }
    }

    @Test
    fun theShellDrawsALineOfNoLengthAsADot() = runTest {
        fun line(id: String, end: Float) = SceneNode(id = id, fill = "error", line = SceneLine(points = listOf(20f, 20f, end, 20f), width = rest(31f)))
        val scene = Scene(width = 76f, height = 40f, nodes = listOf(line("dot", 20f), line("dash", 40f)))
        withTwin { start ->
            val twin = start()
            twin.show(scene)
            val dots = twin.js.evaluate<String>("JSON.stringify(p.roots.map(function (n) { return dotOf(n, $UNIT, 46.5); }))")
            assertEquals("[[30,30,23.25],null]", dots)
        }
    }

    @Test
    fun theShellKnowsTheNodeKindsOfTheApp() = runTest {
        withTwin { twin ->
            val kinds = twin().js.evaluate<String>("KINDS.join()")
            assertEquals(NodeKind.entries.joinToString(",") { it.name.lowercase() }, kinds)
        }
    }

    @Test
    fun theShellColoursEveryRoleAndHueAsTheApp() = runTest {
        val hues = hueNames.keys + (0..359).map { "hue$it" }
        val specs = roleNames + listOf("surfaceBright", "hue360", "onhue5", "#1a2b3c", "#801a2b3c", "mix(red,#fff)", " primary ") +
            roleNames.flatMap { listOf("mix($it,primary,0.37)", "apart($it,surface,0.6)", "$it@0.5") } +
            hues.flatMap(::variants) +
            hues.flatMap { listOf("mix($it,onSurface,0.5)", "apart($it,${it}Container,0.42)", "${it}Container@0.78") } +
            "mix(mix(primaryContainer,apart(primary,primaryContainer,0.28),0.340),apart(error,errorContainer,0.28),0.700)@0.78"
        val list = JsonArray(specs.map(::JsonPrimitive))
        withTwin { twin ->
            val js = twin().js
            suspend fun agree(app: ColorScheme, given: Map<String, String>?, dark: Boolean, where: String) {
                val sent = given?.let { JsonObject(it.mapValues { role -> JsonPrimitive(role.value) }) }
                val painted = "var q = paletteOf($sent, $dark); JSON.stringify($list.map(function (s) { return hexOf(colorOf(s, q)); }))"
                val shell = Json.parseToJsonElement(js.evaluate<String>(painted)) as JsonArray
                specs.forEachIndexed { index, spec ->
                    assertSameColor(sceneColor(spec, app).argb(), (shell[index] as JsonPrimitive).content, "$where, $spec")
                }
            }
            for (dark in listOf(false, true)) {
                val own = fallbackColorScheme(dark)
                agree(own, null, dark, "own, dark $dark")
                val theirs = tileSchemes.getValue(if (dark) "dark" else "light")
                val given = roleNames.filter { it != "none" && it != "transparent" }.associateWith { "#" + sceneColor(it, theirs).argb().drop(3) }
                agree(theirs, given, !dark, "given, dark $dark")
                agree(own, given - "outline", dark, "a role short, dark $dark")
            }
        }
    }

    @Test
    fun theShellPlayerAgreesWithTheAppOnTheExamples() = runTest {
        withTwin { twin ->
            for ((name, scenes) in drawnExamples()) {
                val first = scenes.first()
                for ((index, next) in scenes.drop(1).withIndex()) {
                    val player = twin()
                    player.show(first)
                    player.compare("$name at rest")
                    player.change(next, "$name to state $index")
                    player.show(first)
                    repeat(6) { player.step() }
                    player.change(next, "$name, state $index over a change back")
                }
            }
        }
    }

    @Test
    fun theShellPlayerAgreesWithTheAppWhenATileIsResized() = runTest {
        val scenes = drawnExamples()
        withTwin { twin ->
            for (key in TileGuide.examples) {
                val player = twin()
                player.show(scenes.getValue("$key 2x2").first())
                player.change(scenes.getValue("$key 4x2").last(), "$key resized")
            }
        }
    }

    @Test
    fun theShellTicksTextAsTheApp() = runTest {
        val walls = listOf(-120_000L, -1L, 0L, 700L, 1099L, 1100L, 60_000L, 3_600_500L, 200_000_000L).map { DRAWN_AT + it }
        withTwin { twin ->
            val player = twin()
            for (words in tickingWords) {
                for (wall in walls) {
                    val asked = "var w = ${JsonPrimitive(words)}; JSON.stringify([filled(w, $wall), nextTickMs(w, $wall)])"
                    val app = JsonArray(listOf(JsonPrimitive(filled(words, SceneTime(wallMs = wall))), JsonPrimitive(nextTickMs(words, wall))))
                    assertEquals(app, Json.parseToJsonElement(player.js.evaluate<String>(asked)), "`$words` at ${wall - DRAWN_AT}")
                }
            }
            player.show(textsOnly(false))
            player.compare("texts at rest")
            player.change(textsOnly(true), "texts changed")
            player.show(textsOnly(false))
            repeat(6) { player.step() }
            player.change(textsOnly(true), "texts, a roll over a roll")
        }
    }

    @Test
    fun theShellDrawsGooAndLiquidAsTheApp() = runTest {
        withTwin { twin ->
            val player = twin()
            player.show(fluidsOnly(false))
            player.compare("fluids at rest")
            player.change(fluidsOnly(true), "fluids moved")
            player.show(fluidsOnly(false))
            repeat(6) { player.step() }
            player.compare("fluids on the way back")
            player.change(fluidsOnly(true), "fluids, a change over a change back")
        }
    }

    @Test
    fun theShellTakesTapsWhereTheAppDoes() = runTest {
        withTwin { twin ->
            val player = twin()
            assertEquals(20, player.compareTaps(tapsOnly(), turned = false, "front"))
            assertEquals(2, player.compareTaps(tapsOnly(), turned = true, "back"))
        }
    }

    @Test
    fun theShellHitsATargetOfAtLeast48PixelsInsideTheTile() = runTest {
        val scene = """{width: 100, height: 100}"""
        val targets = """[{id: "under", box: {left: 0, top: 0, right: 4, bottom: 4}}, {id: "over", box: {left: 20, top: 0, right: 30, bottom: 4}}]"""
        withTwin { twin ->
            val js = twin().js
            suspend fun at(x: Int, y: Int) = js.evaluate<String>("var hit = targetAt($scene, $targets, $x, $y, 200, 200, 48); hit ? hit.id : 'tile'")
            assertEquals(
                listOf("under", "under", "over", "over", "tile", "tile"),
                listOf(at(0, 0), at(25, 47), at(26, 47), at(73, 0), at(74, 0), at(0, 48)),
            )
        }
    }

    @Test
    fun theShellAsksForAFrameWhileATileMovesAndNoneAtRest() = runTest {
        withTwin { twin ->
            val player = twin()
            suspend fun due() = player.js.evaluate<String>("String(p.due(true))")
            player.show(outlinesOnly(false))
            val shown = due()
            player.show(outlinesOnly(true))
            val moving = due()
            repeat(LONGEST_CHANGE) { if (player.shellSettles) player.step() }

            assertEquals(listOf("null", "0", "null"), listOf(shown, moving, due()))
        }
    }

    @Test
    fun theShellNamesTheFacesOfTheApp() = runTest {
        val round = appMap("SceneTextKt", "FlexFaces").entries.associate { (name, face) ->
            fun number(field: String) = (checkNotNull(face).javaClass.getDeclaredField(field).apply { isAccessible = true }.get(face) as Number).toInt()
            name as String to (number("width") to number("round"))
        }
        val app = appMap("SceneTexts", "weights").entries.associate { (name, weight) ->
            val (width, roundness) = round[name] ?: (100 to 0)
            name as String to listOf(width, (weight as FontWeight).weight, roundness)
        }
        withTwin { twin ->
            val shell = Json.parseToJsonElement(twin().js.evaluate<String>("JSON.stringify(FACES)")) as JsonObject
            assertEquals(app, shell.mapValues { face -> (face.value as JsonArray).map { it.jsonPrimitive.content.toInt() } })
        }
    }

    @Test
    fun theShellPlayerRestsOnTheFrameTheAppDoes() = runTest {
        withTwin { twin ->
            val both = listOf("numbers" to ::numbersOnly, "outlines" to ::outlinesOnly)
            for ((what, away) in both.flatMap { what -> listOf(3, 20, LONGEST_CHANGE).map { what to it } }) {
                val (name, scenes) = what
                val player = twin()
                player.show(scenes(false))
                for (scene in listOf(scenes(true), scenes(false))) {
                    player.show(scene)
                    for (frame in 1..away) {
                        player.step()
                        assertEquals(player.appSettles, player.shellSettles, "moving at frame $frame of $away")
                        player.compare("$name, $away frames")
                        if (!player.appSettles) break
                    }
                }
                player.paint(dark = true)
                player.show(scenes(false))
                repeat(90) {
                    player.step(awake = false)
                    player.compare("$name, paused")
                }
            }
        }
    }
}
