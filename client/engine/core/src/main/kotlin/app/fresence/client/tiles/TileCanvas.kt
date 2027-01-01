package app.fresence.client.tiles

import app.fresence.client.tiles.drawings.moved
import app.fresence.model.SceneBound
import app.fresence.model.allNodes
import app.fresence.model.brokenBound
import app.fresence.protocol.CANVAS_BITMAP_CELLS_MAX
import app.fresence.protocol.CANVAS_CHARS_MAX
import app.fresence.protocol.CANVAS_DASHES_MAX
import app.fresence.protocol.CANVAS_DEPTH_MAX
import app.fresence.protocol.CANVAS_OPS_MAX
import app.fresence.protocol.CANVAS_SEGMENTS_MAX
import app.fresence.protocol.TILE_ART_MAX_UNPACKED_BYTES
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
import fresence.content.v1.Glyph
import fresence.content.v1.GlyphSet
import fresence.content.v1.Outline
import fresence.content.v1.Scene
import fresence.content.v1.SceneCanvas
import fresence.content.v1.SceneNode
import fresence.content.v1.Tap
import fresence.content.v1.TileArt
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import okio.ByteString.Companion.toByteString
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import fresence.content.v1.TileSize as ArtSize

private const val MAX_JSON_NESTING = 1000
private const val MAX_PALETTE = 255
private const val MAX_GLYPH_SETS = 4
private const val PER_UNIT = 10
private const val PER_UNIT_MAX = 1000
private const val PART_NUMBERS = 6
private const val FARTHEST_STEP = 1e9

// A viewer draws a glyph two groups deep in a line of its own.
private const val GLYPH_DEPTH = 2
private val GLYPH_CHARS = "0123456789:".map { it.toString() }

/**
 * The output of lib.js `__render` as one size of a tile with the outlines its canvases draw; [inputs] as [TileInput.inputs].
 * The ready drawings it places come from [packs] by the style of the tile.
 */
internal fun tileArt(
    output: String,
    cols: Int,
    rows: Int,
    inputs: JsonObject = JsonObject(emptyMap()),
    packs: (String) -> PackArt? = TileStyles::art,
): TileResult<TileArt> {
    if (output.length > TILE_ART_MAX_UNPACKED_BYTES) return TileResult.Failed(TileProblem.OverBound(null))
    // The JSON reader recurses once per array, so it never gets a depth that could overflow the stack.
    if (output.nesting() > MAX_JSON_NESTING) return refused("canvas: nested too deep")
    val root = try {
        Json.parseToJsonElement(output) as? JsonObject
    } catch (e: SerializationException) {
        null
    } ?: return refused("render returned no scene")
    val facts = when (val read = tileFacts(root["facts"], inputs)) {
        is TileResult.Failed -> return read
        is TileResult.Ok -> read.value
    }
    val art = try {
        val reader = CanvasReader(root["outlines"], root["style"]?.string("style")?.let(packs))
        val scene = wireScene(root, reader)
        val glyphs = reader.glyphSets(root["glyphs"])
        if (scene.allNodes().any { node -> node.text?.glyphs.orEmpty().let { it.isNotEmpty() && glyphs.none { set -> set.name == it } } }) {
            refuse("a text names a glyph set the drawing does not have")
        }
        scene.refuseSharedCanvasId()
        facts.copy(sizes = listOf(ArtSize(cols = cols, rows = rows, scene = scene)), outlines = reader.outlines, glyphs = glyphs)
    } catch (e: CanvasRefused) {
        return refused(e.message.orEmpty())
    }
    val scene = checkNotNull(art.sizes.single().scene)
    scene.refusedLink()?.let { return refused(refusedLinkMessage(it)) }
    // The commands are bounded by the art, the rest of the scene by the bounds of a scene.
    val rest = scene.copy(nodes = scene.nodes.map { it.undrawn() }, back = scene.back?.let { back -> back.copy(nodes = back.nodes.map { it.undrawn() }) })
    val broken = rest.brokenBound() ?: SceneBound.BYTES.takeIf { TileArt.ADAPTER.encodedSize(art) > TILE_ART_MAX_UNPACKED_BYTES }
    return if (broken == null) TileResult.Ok(art) else TileResult.Failed(TileProblem.OverBound(broken))
}

private fun refused(message: String) = TileResult.Failed(TileProblem.Thrown(message, null))

private fun Scene.refuseSharedCanvasId() {
    val ids = allNodes().filter { it.canvas != null }.map { it.id }
    ids.firstOrNull { id -> ids.count { it == id } > 1 }?.let { refuse("two canvases have the id \"$it\", give each its own") }
}

internal fun refusedLinkMessage(address: String) = "a tap cannot open \"$address\": https: or tel:, all ASCII"

private fun SceneNode.undrawn(): SceneNode = copy(
    canvas = canvas?.copy(ops = emptyList()),
    clip = clip?.undrawn(),
    group = group?.let { group -> group.copy(children = group.children.map { it.undrawn() }) },
)

/** A link reaches friends only when the program opens it to them. */
internal fun TileArt.forFriends(): TileArt {
    val size = sizes.single()
    val scene = checkNotNull(size.scene)
    val kept = scene.copy(
        tap = scene.tap?.forFriends(),
        nodes = scene.nodes.map { it.forFriends() },
        back = scene.back?.let { back -> back.copy(nodes = back.nodes.map { it.forFriends() }) },
    )
    return copy(sizes = listOf(size.copy(scene = kept)))
}

private fun Tap.forFriends(): Tap? = takeUnless { it.open_.isNotEmpty() && !it.friends }

private fun SceneNode.forFriends(): SceneNode = copy(
    tap = tap?.forFriends(),
    clip = clip?.forFriends(),
    group = group?.let { group -> group.copy(children = group.children.map { it.forFriends() }) },
)

/** The one size of a drawn tile as it may leave the device: no drawing holds a canvas or a link closed to friends. */
internal fun TileArt.published(): Scene = checkNotNull(forFriends().sizes.single().scene).let { scene ->
    scene.copy(
        nodes = scene.nodes.mapNotNull { it.published() },
        back = scene.back?.let { back -> back.copy(nodes = back.nodes.mapNotNull { it.published() }) },
    )
}

/** The device that drew it shows the art itself, since the published scene lacks some of it. */
internal fun TileArt.keepsBack(): Boolean = published() != sizes.single().scene

private fun SceneNode.published(): SceneNode? = if (canvas != null) {
    null
} else {
    copy(
        text = text?.copy(glyphs = ""),
        clip = clip?.published(),
        group = group?.let { group -> group.copy(children = group.children.mapNotNull { it.published() }) },
    )
}

private fun String.nesting(): Int {
    var depth = 0
    var deepest = 0
    var quoted = false
    var at = 0
    while (at < length) {
        when (this[at]) {
            '\\' -> at++
            '"' -> quoted = !quoted
            '{', '[' -> if (!quoted) deepest = maxOf(deepest, ++depth)
            '}', ']' -> if (!quoted) depth--
        }
        at++
    }
    return deepest
}

internal class CanvasRefused(message: String) : Exception(message)

private fun refuse(message: String): Nothing = throw CanvasRefused("canvas: $message")

private fun need(held: Boolean, message: () -> String) {
    if (!held) refuse(message())
}

/** The canvases of one render: a program can build a canvas node by hand, so nothing the recorder promises is taken for granted. */
internal class CanvasReader(sent: JsonElement?, private val art: PackArt? = null) {
    private val joined = mutableMapOf<Int, Int>()
    private var ops = 0
    private var segments = 0
    private var chars = 0
    private var cells = 0
    private var pooled = 0

    private val pool = mutableListOf<Outline>()
    val outlines: List<Outline> get() = pool

    init {
        sent?.array("outlines")?.forEach { pool(outline(it.obj("an outline"))) }
    }

    private fun pool(outline: Outline) {
        pooled += outline.verbs.length
        need(pooled <= CANVAS_SEGMENTS_MAX) { "over $CANVAS_SEGMENTS_MAX segments" }
        pool += outline
    }

    fun canvas(sent: JsonObject) = SceneCanvas(w = sent.number("w"), h = sent.number("h"), ops = list(sent["ops"], 0, patterned = false))

    fun glyphSets(sent: JsonElement?): List<GlyphSet> {
        if (sent == null) return emptyList()
        val sets = sent.array("glyph sets")
        need(sets.size <= MAX_GLYPH_SETS) { "over $MAX_GLYPH_SETS glyph sets" }
        return sets.map { glyphSet(it.obj("a glyph set")) }
    }

    // A set is bounded like a canvas of its own: what a text draws with it is for the cost check to count.
    private fun glyphSet(sent: JsonObject): GlyphSet {
        ops = 0
        segments = 0
        chars = 0
        cells = 0
        val glyphs = sent["glyphs"].array("glyphs").map {
            val glyph = it.obj("a glyph")
            Glyph(char = glyph.string("char"), advance = glyph.number("advance"), ops = list(glyph["ops"], GLYPH_DEPTH, patterned = false))
        }
        need(glyphs.map { it.char } == GLYPH_CHARS) { "a glyph set draws 0-9 and the colon" }
        return GlyphSet(name = sent.string("name"), height = sent.number("height"), glyphs = glyphs)
    }

    private fun joinedOutline(sent: JsonObject): Outline {
        val ready = ready(sent.string("of"))
        val parts = sent["parts"].array("parts").map { it.finite("a part").toDouble() }
        need(parts.isNotEmpty() && parts.size % PART_NUMBERS == 0) { "a part is $PART_NUMBERS numbers" }
        val unit = sent.count("unit")
        need(unit in 1..PER_UNIT_MAX) { "an outline has 1 to $PER_UNIT_MAX steps in a unit" }
        val verbs = StringBuilder()
        val steps = mutableListOf<Int>()
        var lastX = 0
        var lastY = 0
        for (from in parts.indices step PART_NUMBERS) {
            val at = parts[from].toInt()
            val outline = ready.getOrNull(at)?.outline()?.let(checkNotNull(art).outlines::get) ?: refuse("no outline $at in the ready drawing")
            verbs.append(outline.verbs)
            need(pooled + verbs.length <= CANVAS_SEGMENTS_MAX) { "over $CANVAS_SEGMENTS_MAX segments" }
            val finer = unit.toDouble() / (outline.per_unit.takeIf { it > 0 } ?: PER_UNIT)
            val cos = cos(Math.toRadians(parts[from + 5]))
            val sin = sin(Math.toRadians(parts[from + 5]))
            var readyX = 0
            var readyY = 0
            for (i in outline.steps.indices step 2) {
                readyX += outline.steps[i]
                readyY += outline.steps[i + 1]
                val scaledX = readyX * finer * parts[from + 3]
                val scaledY = readyY * finer * parts[from + 4]
                val x = step(parts[from + 1] * unit + scaledX * cos - scaledY * sin)
                val y = step(parts[from + 2] * unit + scaledX * sin + scaledY * cos)
                steps += x - lastX
                steps += y - lastY
                lastX = x
                lastY = y
            }
        }
        return Outline(verbs = verbs.toString(), steps = steps, per_unit = if (unit == PER_UNIT) 0 else unit)
    }

    private fun step(value: Double): Int {
        need(value in -FARTHEST_STEP..FARTHEST_STEP) { "a point of a path is too far" }
        return value.roundToInt()
    }

    private fun CanvasOp.outline(): Int? = fill?.outline ?: stroke?.outline ?: ribbon?.outline

    private fun outline(sent: JsonObject): Outline {
        if ("of" in sent) return joinedOutline(sent)
        val verbs = sent.string("verbs")
        need(verbs.startsWith('M')) { "an outline begins with M" }
        val points = verbs.sumOf { verb ->
            when (verb) {
                'M', 'L' -> 1
                'Q' -> 2
                'C' -> 3
                'Z' -> 0
                else -> refuse("an outline has the unknown verb $verb")
            }
        }
        val steps = sent["steps"].array("steps").map { it.whole("a step") }
        need(steps.size == points * 2) { "the verbs of an outline do not fit its steps" }
        return Outline(verbs = verbs, steps = steps, per_unit = sent.count("unit"))
    }

    private fun list(sent: JsonElement?, depth: Int, patterned: Boolean): List<CanvasOp> {
        val list = sent.array("commands")
        enter(list.size, depth)
        return list.map { command(it.obj("a command"), depth, patterned) }
    }

    private fun command(sent: JsonObject, depth: Int, patterned: Boolean): CanvasOp =
        if (sent.string("op") == "art") CanvasOp(group = placed(sent, depth, patterned)) else op(sent, depth, patterned)

    private fun op(sent: JsonObject, depth: Int, patterned: Boolean): CanvasOp {
        fun children(key: String) = list(sent[key], depth + 1, patterned)
        return when (val name = sent.string("op")) {
            "group" -> CanvasOp(
                group = CanvasGroup(
                    dx = sent.maybe("dx") ?: 0f,
                    dy = sent.maybe("dy") ?: 0f,
                    turn = sent.maybe("turn") ?: 0f,
                    scale_x = sent.maybe("sx"),
                    scale_y = sent.maybe("sy"),
                    clip = sent.child("clip")?.let(::clip),
                    ops = children("ops"),
                ),
            )

            "layer" -> CanvasOp(
                layer = CanvasLayer(
                    effects = effects(sent),
                    clip = sent.child("clip")?.let(::clip),
                    backdrop = sent.child("backdrop")?.let(::backdrop),
                    ops = children("ops"),
                ),
            )

            "mask" -> CanvasOp(
                mask = CanvasMask(content = children("content"), mask = children("mask"), invert = sent.flag("invert"), luma = sent.flag("luma")),
            )

            "fill" -> CanvasOp(
                fill = CanvasFill(
                    outline = used(sent),
                    paint = paint(sent, depth, patterned),
                    effects = effects(sent),
                    even_odd = sent.flag("evenOdd"),
                ),
            )

            "stroke" -> CanvasOp(stroke = stroke(sent, depth, patterned))

            "ribbon" -> CanvasOp(
                ribbon = CanvasRibbon(
                    outline = used(sent),
                    paint = paint(sent, depth, patterned),
                    effects = effects(sent),
                    widths = sent["widths"].array("widths").map { it.finite("a width") },
                    cap = sent.named("cap", "CANVAS_CAP_", "round", CanvasCap.entries, CanvasCap.CANVAS_CAP_UNSPECIFIED),
                ),
            )

            "shade" -> CanvasOp(
                shade = CanvasShade(outline = used(sent), drop = drop(sent["drop"].obj("a drop")), inner_ = sent.flag("inner")),
            )

            "text" -> CanvasOp(text = text(sent, depth, patterned))

            "bitmap" -> CanvasOp(bitmap = bitmap(sent))

            else -> refuse("no command $name")
        }
    }

    private fun used(sent: JsonObject): Int = used(sent["outline"].whole("an outline"))

    private fun used(index: Int): Int {
        val outline = outlines.getOrNull(index) ?: refuse("no outline $index")
        segments += outline.verbs.length
        need(segments <= CANVAS_SEGMENTS_MAX) { "over $CANVAS_SEGMENTS_MAX segments" }
        return index
    }

    private fun ready(name: String): List<CanvasOp> {
        val pack = art ?: refuse("no ready drawing \"$name\", the style of the tile has none")
        return pack.drawings[name] ?: refuse("no ready drawing \"$name\" in ${pack.style}, there is ${pack.drawings.keys.joinToString()}")
    }

    private fun placed(sent: JsonObject, depth: Int, patterned: Boolean): CanvasGroup {
        val drawing = ready(sent.string("name"))
        count(drawing, depth + 1, patterned)
        val scale = sent.maybe("scale")
        val paints = sent.child("paints").orEmpty().mapValues { (_, colour) -> colour.string("a colour") }
        return CanvasGroup(
            dx = sent.number("dx"),
            dy = sent.number("dy"),
            scale_x = scale,
            scale_y = scale,
            ops = drawing.moved(packPlaces(checkNotNull(art)), paints),
        )
    }

    private fun packPlaces(pack: PackArt) = object : AbstractList<Int>() {
        override val size get() = pack.outlines.size

        override fun get(index: Int): Int = used(joined.getOrPut(index) { outlines.size.also { pool(pack.outlines[index]) } })
    }

    private fun enter(added: Int, depth: Int) {
        need(depth <= CANVAS_DEPTH_MAX) { "nested deeper than $CANVAS_DEPTH_MAX, wrap each moved drawing in c.group()" }
        ops += added
        need(ops <= CANVAS_OPS_MAX) { "over $CANVAS_OPS_MAX commands" }
    }

    private fun write(text: String) {
        chars += text.length
        need(chars <= CANVAS_CHARS_MAX) { "over $CANVAS_CHARS_MAX characters" }
    }

    private fun lay(added: Int) {
        cells += added
        need(cells <= CANVAS_BITMAP_CELLS_MAX) { "over $CANVAS_BITMAP_CELLS_MAX bitmap cells" }
    }

    private fun count(list: List<CanvasOp>, depth: Int, patterned: Boolean) {
        enter(list.size, depth)
        for (op in list) {
            op.text?.let { write(it.text) }
            op.bitmap?.let { lay(it.cells.size) }
            listOfNotNull(op.group?.ops, op.layer?.ops, op.mask?.content, op.mask?.mask).forEach { count(it, depth + 1, patterned) }
            val paint = op.fill?.paint ?: op.stroke?.paint ?: op.ribbon?.paint ?: op.text?.paint
            paint?.pattern?.let {
                need(!patterned) { "a pattern inside a pattern" }
                count(it.ops, depth + 1, patterned = true)
            }
        }
    }

    private fun clip(sent: JsonObject) = CanvasClip(outline = used(sent), even_odd = sent.flag("evenOdd"), out_ = sent.flag("out"))

    private fun stroke(sent: JsonObject, depth: Int, patterned: Boolean): CanvasStroke {
        val dash = sent["dash"]?.array("a dash").orEmpty()
        need(dash.size <= CANVAS_DASHES_MAX) { "over $CANVAS_DASHES_MAX dashes" }
        return CanvasStroke(
            outline = used(sent),
            paint = paint(sent, depth, patterned),
            effects = effects(sent),
            width = sent.number("width"),
            cap = sent.named("cap", "CANVAS_CAP_", "round", CanvasCap.entries, CanvasCap.CANVAS_CAP_UNSPECIFIED),
            join = sent.named("join", "CANVAS_JOIN_", "round", CanvasJoin.entries, CanvasJoin.CANVAS_JOIN_UNSPECIFIED),
            dash = dash.map { it.finite("a dash") },
            phase = sent.maybe("phase") ?: 0f,
        )
    }

    private fun text(sent: JsonObject, depth: Int, patterned: Boolean): CanvasText {
        val text = sent.string("text")
        write(text)
        return CanvasText(
            text = text,
            x = sent.number("x"),
            y = sent.number("y"),
            font = sent.word("font"),
            size = sent.number("size"),
            weight = sent.count("weight"),
            paint = paint(sent, depth, patterned),
            effects = effects(sent),
            align = sent.named("align", "CANVAS_ALIGN_", "start", CanvasAlign.entries, CanvasAlign.CANVAS_ALIGN_UNSPECIFIED),
            base = sent.named("base", "CANVAS_BASE_", "alphabetic", CanvasBase.entries, CanvasBase.CANVAS_BASE_UNSPECIFIED),
            max = sent.maybe("max") ?: 0f,
            rim = sent.word("rim"),
            rim_width = sent.maybe("rimWidth") ?: 0f,
            letter_spacing = sent.maybe("letterSpacing") ?: 0f,
            path = sent.child("path")?.let { CanvasTextPath(outline = used(it), offset = it.maybe("offset") ?: 0f, dy = it.maybe("dy") ?: 0f) },
        )
    }

    private fun bitmap(sent: JsonObject): CanvasBitmap {
        val palette = sent["palette"].array("a palette").map { it.string("a colour") }
        need(palette.size <= MAX_PALETTE) { "over $MAX_PALETTE colours in a palette" }
        val sentCells = sent["cells"].array("cells")
        lay(sentCells.size)
        val cols = sent.count("cols")
        need(cols > 0 && sentCells.size % cols == 0) { "the cells of a bitmap are not whole rows" }
        val bytes = ByteArray(sentCells.size) { at ->
            val cell = sentCells[at].whole("a cell")
            need(cell in 0..palette.size) { "no colour $cell in the palette" }
            cell.toByte()
        }
        return CanvasBitmap(
            x = sent.number("x"),
            y = sent.number("y"),
            cell = sent.number("cell"),
            cols = cols,
            cells = bytes.toByteString(),
            palette = palette,
        )
    }

    private fun paint(of: JsonObject, depth: Int, patterned: Boolean): CanvasPaint {
        val sent = of["paint"]
        if (sent is JsonPrimitive) return CanvasPaint(color = sent.string("a colour"))
        val paint = sent.obj("a paint")
        paint.child("pattern")?.let { return CanvasPaint(pattern = pattern(it, depth, patterned)) }
        paint.child("noise")?.let {
            return CanvasPaint(
                noise = CanvasNoise(
                    size = it.number("size"),
                    octaves = it.count("octaves"),
                    seed = it.count("seed"),
                    color = it.string("color"),
                    gain = it.number("gain"),
                ),
            )
        }
        return CanvasPaint(gradient = gradient(paint))
    }

    private fun pattern(sent: JsonObject, depth: Int, patterned: Boolean): CanvasPattern {
        need(!patterned) { "a pattern inside a pattern" }
        return CanvasPattern(
            w = sent.number("w"),
            h = sent.number("h"),
            x = sent.maybe("x") ?: 0f,
            y = sent.maybe("y") ?: 0f,
            turn = sent.maybe("turn") ?: 0f,
            scale = sent.maybe("scale"),
            ops = list(sent["ops"], depth + 1, patterned = true),
        )
    }

    private fun gradient(sent: JsonObject): CanvasGradient {
        val stops = sent["stops"].array("stops").map {
            val stop = it.array("a stop")
            need(stop.size == 2) { "a stop is a place and a colour" }
            CanvasStop(at = stop[0].finite("a stop"), color = stop[1].string("a colour"))
        }
        need(stops.size >= 2) { "a gradient takes two stops or more" }
        fun values(key: String, count: Int): List<Float>? {
            val values = sent[key]?.array(key)?.map { it.finite(key) } ?: return null
            need(values.size == count) { "$key takes $count numbers" }
            return values
        }
        values("linear", 4)?.let { (x0, y0, x1, y1) -> return CanvasGradient(linear = CanvasLinear(x0, y0, x1, y1), stops = stops) }
        values("radial", 3)?.let { (cx, cy, r) -> return CanvasGradient(radial = CanvasRadial(cx, cy, r), stops = stops) }
        val (cx, cy, from, to) = values("sweep", 4) ?: refuse("no such paint")
        return CanvasGradient(sweep = CanvasSweep(cx, cy, from, to), stops = stops)
    }

    private fun effects(of: JsonObject): CanvasEffects? = of.child("fx")?.let { sent ->
        CanvasEffects(
            alpha = sent.maybe("alpha"),
            blend = sent.named("blend", "CANVAS_BLEND_", "source-over", CanvasBlend.entries, CanvasBlend.CANVAS_BLEND_UNSPECIFIED),
            blur = sent.maybe("blur") ?: 0f,
            shadow = sent.child("shadow")?.let(::drop),
        )
    }

    private fun drop(sent: JsonObject) = CanvasDrop(dx = sent.number("dx"), dy = sent.number("dy"), blur = sent.number("blur"), color = sent.string("color"))

    private fun backdrop(sent: JsonObject) = CanvasBackdrop(
        blur = sent.maybe("blur") ?: 0f,
        saturate = sent.maybe("saturate"),
        brightness = sent.maybe("brightness"),
        lens = sent.child("lens")?.let {
            CanvasLens(
                x = it.number("x"),
                y = it.number("y"),
                w = it.number("w"),
                h = it.number("h"),
                radius = it.maybe("r") ?: 0f,
                depth = it.maybe("depth") ?: 0f,
                bend = it.maybe("bend") ?: 0f,
                dispersion = it.maybe("dispersion") ?: 0f,
            )
        },
    )
}

private fun JsonElement?.obj(what: String): JsonObject = this as? JsonObject ?: refuse("$what is not an object")

private fun JsonElement?.array(what: String): JsonArray = this as? JsonArray ?: refuse("$what is not a list")

private fun JsonElement?.string(what: String): String = (this as? JsonPrimitive)?.takeIf { it.isString }?.content ?: refuse("$what is not a text")

private fun JsonElement?.finite(what: String): Float =
    (this as? JsonPrimitive)?.takeUnless { it.isString }?.floatOrNull?.takeIf { it.isFinite() } ?: refuse("$what is not a number")

private fun JsonElement?.whole(what: String): Int = (this as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: refuse("$what is not a whole number")

private fun JsonObject.child(key: String): JsonObject? = get(key)?.obj(key)

private fun JsonObject.string(key: String): String = get(key).string(key)

private fun JsonObject.word(key: String): String = get(key)?.string(key).orEmpty()

private fun JsonObject.number(key: String): Float = get(key).finite(key)

private fun JsonObject.maybe(key: String): Float? = get(key)?.finite(key)

private fun JsonObject.count(key: String): Int = (get(key)?.whole(key) ?: 0).also { need(it >= 0) { "$key is below zero" } }

private fun JsonObject.flag(key: String): Boolean {
    val sent = get(key) ?: return false
    return (sent as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: refuse("$key is not true or false")
}

private fun <E : Enum<E>> JsonObject.named(key: String, prefix: String, plain: String, entries: List<E>, unset: E): E {
    val sent = get(key)?.string(key) ?: return unset
    if (sent == plain) return unset
    val name = prefix + sent.uppercase().replace('-', '_')
    return entries.find { it.name == name } ?: refuse("no $key $sent")
}
