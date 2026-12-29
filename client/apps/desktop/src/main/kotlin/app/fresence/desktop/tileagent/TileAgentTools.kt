package app.fresence.desktop.tileagent

import app.fresence.client.runtime.Logger
import app.fresence.client.tiles.KindNamed
import app.fresence.client.tiles.RequestKind
import app.fresence.client.tiles.TileBench
import app.fresence.client.tiles.TileDrawing
import app.fresence.client.tiles.TileFinding
import app.fresence.client.tiles.TileGuide
import app.fresence.client.tiles.TilePlace
import app.fresence.client.tiles.TilePut
import app.fresence.client.tiles.TileRequest
import app.fresence.client.tiles.TileResult
import app.fresence.client.tiles.TileSummary
import app.fresence.client.tiles.TileWishHeld
import app.fresence.client.tiles.describe
import app.fresence.model.AppModel
import app.fresence.model.scene.TileSketch
import app.fresence.model.scene.TileSketchShape
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Claude Code drops a call that says nothing for 5 minutes, so one call ends before that and the agent asks again. */
private val WISH_WAIT = 4.minutes
private val PATIENCE = 12.minutes
private val SHORTEST_WAIT = 5.seconds

internal const val WISHES_TOOL = "tile_wishes"
internal const val KIND_TOOL = "request_kind"
internal const val SKETCH_TOOL = "tile_sketch"
private const val SKETCH_SHAPES_MAX = 6
private val COLOUR = Regex("#[0-9a-fA-F]{6}")
private const val HEX = 16
private const val OPAQUE = 0xFF000000.toInt()
private const val CALL_AGAIN = "and tell the user they can call you again when they have asked for something in the app."

internal const val OWN_DRAWING = "own drawing"
private val LAYOUTS = listOf("side", "poster", "split", "center", "cut")
private val WIDGET = Regex("""\bwidget\(""")
private val LAYOUT_GIVEN = Regex("""\blayout\s*:\s*(?:["'](\w+)["'](?=\s*[,}]))?|[{,]\s*layout\s*(?=[,}])""")

internal class LabelledPicture(val label: String, val webp: ByteArray)

internal class ToolResult(val text: String, val failed: Boolean = false, val image: ByteArray? = null, val pictures: List<LabelledPicture> = emptyList())

internal val toolList: JsonArray = buildJsonArray {
    tool(
        "tile_guide",
        "Read this first. A tile is a small live picture on the user's card that friends see, drawn by a JavaScript program you write. " +
            "Returns how to write one and the names of the examples; with `example` returns that example's code.",
    ) {
        field("example", "string", "Name of an example")
    }
    tool(
        "tile_put",
        "Add a version of a tile: the program is checked in every size and stored, the user then decides whether to show it. " +
            "Returns the problems found and a PNG of the tile as it is drawn.",
        required = listOf("id", "code"),
    ) {
        field("id", "string", "The tile id a wish gave, or a short new one of a-z, 0-9, _ and -")
        field("code", "string", "The whole tile.js, the view")
        field(
            "source",
            "string",
            "The whole source.js, when the tile has a source. A new version of a tile that has one sends it again, or \"\" to drop it",
        )
        field("name", "string", "Name the user sees, if not the one in the program")
        field("note", "string", "What the user will see changed, one short plain line in their language, no code, sizes or field names")
        field("printed", "string", "Sample output of the program's source, to check how it is read")
        field("card", "string", "Card id, when the tile is one of a whole card. It is then stored with the card, by $CARD_PUT_TOOL")
        field("size", "string", "With `card`: the cells the tile takes on it, such as \"2x2\"")
    }
    tool(
        "tile_list",
        "The user's tiles and their versions. With `id` also returns tile.js, source.js and a PNG of it as it is drawn. " +
            "With a card id returns the card: its plan, layout and the code of its tiles.",
    ) {
        field("id", "string", "Tile or card id")
        field("version", "integer", "Version whose code to return; without it the one on the card")
    }
    cardTools()
    cardLookTool()
    tool(
        KIND_TOOL,
        "Name what a request with no kind is for, once and before anything else is done with it.",
        required = listOf("id", "kind"),
    ) {
        field("id", "string", "The id a wish gave")
        field("kind", "string", "\"tile\" for a new tile, \"card\" for a new card, \"change\" for a change of the card the user was looking at")
    }
    tool(
        WISHES_TOOL,
        "What the user asked for in the app: new tiles, whole cards and changes to existing ones. " +
            "With `wait` true it waits up to 4 minutes for a wish.",
    ) {
        field("wait", "boolean", "Wait for a wish when there is none")
    }
}

/** What a run of the app sees: its one wish is taken already, and the app shows a sketch of its tile. */
internal val runToolList = JsonArray(toolList.filter { (it as JsonObject).string("name") != WISHES_TOOL } + buildJsonArray { sketchTool() })

internal val runToolNames = runToolList.mapNotNull { (it as JsonObject).string("name") }

internal fun JsonArrayBuilder.tool(name: String, description: String, required: List<String> = emptyList(), fields: JsonObjectBuilder.() -> Unit) =
    addJsonObject {
        put("name", name)
        put("description", description)
        putJsonObject("inputSchema") {
            put("type", "object")
            putJsonObject("properties", fields)
            if (required.isNotEmpty()) putJsonArray("required") { required.forEach(::add) }
        }
    }

internal fun JsonObjectBuilder.field(name: String, type: String, description: String) {
    putJsonObject(name) {
        put("type", type)
        put("description", description)
    }
}

internal fun JsonObject.string(name: String): String? = (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.waits(): Boolean = (get("wait") as? JsonPrimitive)?.booleanOrNull == true

private fun JsonArrayBuilder.sketchTool() = tool(
    SKETCH_TOOL,
    "Optional. Tells the user's screen the rough look of the tile while you still make it: call it once, first, before you write the tile.",
    required = listOf("background", "accent"),
) {
    field("background", "string", "The colour of the tile as #RRGGBB")
    field("accent", "string", "The colour of what stands on it as #RRGGBB")
    putJsonObject("shapes") {
        put("type", "array")
        put("description", "Up to $SKETCH_SHAPES_MAX big shapes, the back one first")
        putJsonObject("items") {
            put("type", "object")
            putJsonObject("properties") {
                field("shape", "string", "\"rect\", or \"circle\" for the largest circle in the box")
                field("x", "number", "Left of the box, 0 to 1 of the tile")
                field("y", "number", "Top of the box, 0 to 1")
                field("w", "number", "Width of the box, 0 to 1")
                field("h", "number", "Height of the box, 0 to 1")
                field("color", "string", "#RRGGBB")
            }
            putJsonArray("required") { listOf("shape", "x", "y", "w", "h", "color").forEach(::add) }
        }
    }
}

/** Throws [IllegalArgumentException] with the reason the agent is told. */
private fun sketchOf(arguments: JsonObject): TileSketch {
    val shapes = arguments["shapes"] ?: JsonArray(emptyList())
    require(shapes is JsonArray) { "`shapes` is a list" }
    require(shapes.size <= SKETCH_SHAPES_MAX) { "at most $SKETCH_SHAPES_MAX shapes" }
    return TileSketch(arguments.colour("background"), arguments.colour("accent"), shapes.map(::shapeOf))
}

private fun shapeOf(given: JsonElement): TileSketchShape {
    require(given is JsonObject) { "each shape is an object" }
    val kind = given.string("shape")
    require(kind == "rect" || kind == "circle") { "`shape` is \"rect\" or \"circle\"" }
    val width = given.fraction("w")
    val height = given.fraction("h")
    require(width > 0 && height > 0) { "`w` and `h` are above 0" }
    return TileSketchShape(kind == "circle", given.fraction("x"), given.fraction("y"), width, height, given.colour("color"))
}

private fun JsonObject.colour(key: String): Int {
    val given = string(key)
    require(given != null && COLOUR.matches(given)) { "`$key` is a colour as #RRGGBB" }
    return OPAQUE or given.drop(1).toInt(HEX)
}

private fun JsonObject.fraction(key: String): Float {
    val given = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.floatOrNull
    require(given != null && given in 0f..1f) { "`$key` is a number from 0 to 1" }
    return given
}

internal fun layoutOf(code: String): String {
    if (!WIDGET.containsMatchIn(code)) return OWN_DRAWING
    val given = LAYOUT_GIVEN.findAll(code).map { it.groupValues[1] }.toSet()
    return when (given.size) {
        0 -> LAYOUTS.first()
        1 -> given.single().ifEmpty { "varies" }
        else -> "varies"
    }
}

/** `longest` is what the agent's program lets a call last, by the address it was given. */
internal fun wishWait(arguments: JsonObject, longest: Duration?): Duration = when {
    !arguments.waits() -> Duration.ZERO
    longest != null -> longest.coerceIn(SHORTEST_WAIT, WISH_WAIT)
    else -> WISH_WAIT
}

private fun takenBackNotice(tiles: List<String>): String = tiles.joinToString("\n") {
    "The user took back the request for $it. Stop working on that request, no program is stored for it."
}

private fun replacedNotice(tiles: List<String>): String = tiles.joinToString("\n") {
    "The user replaced the request for $it. Drop the earlier one and work on the one below."
}

private fun kindNext(id: String) = "$KIND_TOOL with id $id and kind tile (a new tile), card (a new card) or change (the card " +
    "the user was looking at). It was typed where tiles are added, so words that do not say which mean tile."

private val UNGATED_TOOLS = listOf("tile_guide", CARD_LOOK_TOOL, SKETCH_TOOL)

private val CARD_TOOLS = listOf(CARD_GUIDE_TOOL, CARD_PUT_TOOL)

internal class TileAgentTools(
    private val bench: TileBench,
    private val log: Logger,
    private val painter: TilePainter,
    model: () -> AppModel?,
    private val pictures: RequestPictureStore? = null,
) {
    private val cards = CardTools(bench, log, ::pictured)
    private val cardLook = CardLook(bench, log, model)

    /** Every tool but [WISHES_TOOL], whose answer has to be taken back when it is not delivered; null for an unknown name. */
    suspend fun call(name: String, arguments: JsonObject, session: String?, run: RunPass? = null, look: Looker = { null }): ToolResult? {
        val id = arguments.string("id")
        val card = arguments.string("card")
        val version = (arguments["version"] as? JsonPrimitive)?.intOrNull
        return when {
            name in UNGATED_TOOLS -> ungated(name, arguments, run)

            name != "tile_list" && name != "tile_put" && name != KIND_TOOL && name !in CARD_TOOLS -> null

            run != null && !opens(run, name, id, card) -> closed(run)

            name == KIND_TOOL -> name(arguments, session, run)

            name == CARD_GUIDE_TOOL -> cards.guide(arguments, session)

            name == CARD_PUT_TOOL -> cards.put(arguments, session, run, look)

            name == "tile_put" -> if (card == null) put(arguments, session, run, look) else cards.putTile(arguments, card, session, run)

            run != null -> asked(run, session, version)

            else -> list(id, session, version)
        }
    }

    private suspend fun ungated(name: String, arguments: JsonObject, run: RunPass?): ToolResult? = when (name) {
        CARD_LOOK_TOOL -> cardLook.look()
        SKETCH_TOOL -> run?.let { sketch(arguments, it) }
        else -> guide(arguments.string("example"))
    }

    private fun forCard(run: RunPass) = bench.asked(run.taken)?.card != null

    private fun sketch(arguments: JsonObject, run: RunPass): ToolResult {
        val wish = bench.asked(run.taken)
        if (wish == null || wish.open || wish.card != null) {
            return ToolResult("Not taken: only a request for one tile has a sketch. Go on without it.", failed = true)
        }
        run.sketch = try {
            sketchOf(arguments)
        } catch (e: IllegalArgumentException) {
            return ToolResult("Not taken: ${e.message}.", failed = true)
        }
        return ToolResult("Shown. Now write the tile.")
    }

    /** Whether a run may call `name` with these ids: what it took, and the tiles of a card it took. */
    private fun opens(run: RunPass, name: String, id: String?, card: String?): Boolean {
        val wish = bench.asked(run.taken)
        val own = wish?.tile ?: run.tile
        return when {
            name == KIND_TOOL -> id == null || id == own || id == run.taken.tile
            wish?.open == true && name != "tile_list" -> false
            name == "tile_put" && card != null -> card == own
            name == "tile_list" && id != null && id.startsWith("$own-") -> forCard(run)
            else -> id == null || id == own
        }
    }

    private fun closed(run: RunPass): ToolResult {
        val wish = bench.asked(run.taken)
        val own = wish?.tile ?: run.tile
        val why = if (wish?.open == true) {
            "The kind of $own is not named yet: only tile_list, tile_guide and $KIND_TOOL work until then.\nNext: ${kindNext(own)}"
        } else {
            "Only ${if (forCard(run)) "card" else "tile"} $own can be read and changed here."
        }
        return ToolResult(why, failed = true)
    }

    private suspend fun name(arguments: JsonObject, session: String?, run: RunPass?): ToolResult {
        val id = arguments.string("id")
        val kind = arguments.string("kind")?.let { asked -> RequestKind.entries.firstOrNull { it.name.lowercase() == asked } }
        if (id == null || kind == null) {
            return ToolResult("$KIND_TOOL needs the strings `id` and `kind`, which is tile, card or change.", failed = true)
        }
        return when (val named = bench.open.name(id, kind, session, run?.taken)) {
            is KindNamed.Named -> {
                run?.tile = named.wish.tile
                ToolResult(named(named.wish), pictures = references(named.wish.tile))
            }

            is KindNamed.Refused -> if (named.takenBack) {
                val next = if (run == null) "call $WISHES_TOOL" else "stop"
                ToolResult("${takenBackNotice(listOf(id))}\nNext: $next.", failed = true)
            } else {
                val next = bench.unnamed(id)?.let { "call $KIND_TOOL with another kind, or leave the request." } ?: "go on with the kind it has."
                ToolResult("Not named: ${named.reason}.\nNext: $next", failed = true)
            }
        }
    }

    private fun named(wish: TileWishHeld): String = if (wish.card == null) {
        "The user asks for ${wish.line(null)}\nNext: tile_guide if you have not read it, then tile_put with id ${wish.tile}."
    } else {
        "The user asks for ${cards.line(wish)}\nNext: ${cards.next(wish.tile)}"
    }

    private fun TileWishHeld.openLine() = "a request with no kind yet, id $tile: $text"

    private suspend fun asked(run: RunPass, session: String?, version: Int?): ToolResult {
        val wish = bench.asked(run.taken) ?: return ToolResult("The user no longer asks for this tile. Stop.", failed = true)
        val answer = work(wish, session, version)
        return ToolResult(answer.text, answer.failed, answer.image, references(wish.tile))
    }

    private suspend fun work(wish: TileWishHeld, session: String?, version: Int?): ToolResult {
        if (wish.open) return ToolResult("The user asks for ${wish.openLine()}\nNext: ${kindNext(wish.tile)}")
        if (wish.card != null) {
            val view = cards.view(wish.tile, session)?.text.orEmpty()
            return ToolResult("The user asks for ${cards.line(wish)}\n\n$view")
        }
        val known = bench.list().firstOrNull { it.tile == wish.tile }
        val words = "The user asks for ${wish.line(known)}\nNext: tile_guide if you have not read it, then tile_put."
        if (known == null) return ToolResult(words + layouts(bench.list()))
        val held = list(wish.tile, session, version)
        return ToolResult("$words\n\n${held.text}", held.failed, held.image)
    }

    private suspend fun references(request: String): List<LabelledPicture> {
        val kept = pictures?.of(request).orEmpty()
        return kept.mapIndexed { index, picture ->
            val label = "Reference picture ${index + 1} of ${kept.size} from the user for request $request. " +
                "Before you draw, read \"Reference pictures\" in tile_guide."
            LabelledPicture(label, picture.bytes)
        }
    }

    private fun TileWishHeld.line(known: TileSummary?): String {
        val kind = if (known == null) "a new tile, put it under id $tile" else "a change to tile $tile (${known.name})"
        return "$kind: $text" + if (problem.isEmpty()) "" else "\n  Your last program for it was not stored: $problem"
    }

    suspend fun wishes(taken: List<TileWishHeld>, waited: Duration, dropped: List<String>): ToolResult {
        val (replaced, gone) = dropped.partition { tile -> taken.any { it.tile == tile } }
        val notice = listOf(takenBackNotice(gone), replacedNotice(replaced)).filter { it.isNotEmpty() }.joinToString("") { it + "\n" }
        if (taken.isEmpty()) return ToolResult(notice + noWishes(waited))
        val known = bench.list().associateBy { it.tile }
        val lines = taken.joinToString("\n") {
            "- " + when {
                it.open -> "${it.openLine()}\n  Next: ${kindNext(it.tile)}"
                it.card != null -> "${cards.line(it)}\n  Next: ${cards.next(it.tile)}"
                else -> it.line(known[it.tile])
            }
        }
        val next = "Next: tile_guide if you have not read it, tile_list with the id for the code of a change, then tile_put."
        val text = "$notice${taken.size} waiting:\n$lines" + if (taken.any { it.card == null && !it.open }) "\n$next" else ""
        return ToolResult(text, pictures = taken.flatMap { references(it.tile) })
    }

    private fun noWishes(waited: Duration): String = when {
        waited == Duration.ZERO -> "No wishes are waiting.\nNext: call $WISHES_TOOL with wait true, or stop."

        else ->
            "No wish came yet.\nNext: call $WISHES_TOOL with wait true again. After ${(PATIENCE / waited).toInt()} empty answers in a row stop, $CALL_AGAIN"
    }

    private fun guide(example: String?): ToolResult {
        if (example == null) {
            val names = TileGuide.examples.joinToString(", ")
            return ToolResult("${TileGuide.text()}\n\nExamples, each by tile_guide with `example`: $names")
        }
        return TileGuide.example(example)?.let { ToolResult(texts(it, TileGuide.exampleSource(example))) }
            ?: ToolResult("No example `$example`. There are: ${TileGuide.examples.joinToString(", ")}", failed = true)
    }

    private suspend fun list(id: String?, session: String?, version: Int?): ToolResult {
        val tiles = bench.list()
        if (id == null) {
            if (tiles.isEmpty()) return ToolResult("There are no tiles yet.\nNext: call $WISHES_TOOL.")
            return ToolResult(tiles.joinToString("\n") { it.line() } + layouts(tiles))
        }
        bench.unnamed(id)?.let { return ToolResult("Request $id: $it.\nNext: ${kindNext(id)}") }
        val tile = tiles.firstOrNull { it.tile == id } ?: return cardOrNothing(id, session)
        val program = bench.program(id, version) ?: return ToolResult("Tile $id has no version $version.\n${tile.line()}", failed = true)
        val which = version?.let { "Version $it" } ?: "Current code"
        val answer = ToolResult("${tile.line()}\n\n$which:\n${texts(program.code, program.source)}")
        return pictured(answer, bench.drawings(id, version))
    }

    /** An id that is no tile may name a card or one of its tiles. */
    private suspend fun cardOrNothing(id: String, session: String?): ToolResult =
        cards.view(id.substringBefore('-'), session) ?: ToolResult("No tile `$id`.\nNext: call tile_list without an id.", failed = true)

    private fun texts(code: String, source: String) = if (source.isEmpty()) code else "tile.js:\n$code\n\nsource.js:\n$source"

    private fun TileSummary.line(): String {
        val held = versions.joinToString("; ") { "${it.number}" + if (it.note.isEmpty()) "" else " (${it.note})" }
        return "$tile: $name, ${if (placed) "on the card" else "not on the card"}, versions: ${held.ifEmpty { "none" }}"
    }

    private fun layouts(tiles: List<TileSummary>): String {
        val used = tiles.filter { it.placed }.mapNotNull { tile -> bench.program(tile.tile)?.let { tile.tile to layoutOf(it.code) } }
        if (used.isEmpty()) return ""
        val free = LAYOUTS - used.map { it.second }.toSet()
        val lines = used.joinToString("") { (tile, layout) -> "\n- $tile: $layout" }
        return "\nLayouts on the card:$lines\nFree layouts: ${free.joinToString().ifEmpty { "none" }}"
    }

    private suspend fun put(arguments: JsonObject, session: String?, run: RunPass?, look: Looker): ToolResult {
        val id = arguments.string("id")
        val code = arguments.string("code")
        if (id == null || code == null) return ToolResult("tile_put needs the strings `id` and `code`.", failed = true)
        val name = arguments.string("name")
        val note = arguments.string("note").orEmpty()
        val printed = arguments.string("printed")
        val source = arguments.string("source")
        val request = bench.requestFor(id)
        val put = if (run == null) {
            bench.put(id, code, name, note, printed, tilePalettes, session, source)
        } else {
            bench.put(run.taken, code, name, note, printed, tilePalettes, source).also { if (it is TilePut.Added) run.made = true }
        }
        return when (put) {
            is TilePut.Added -> answered(put, request, last = run != null, look)

            is TilePut.Refused -> if (put.takenBack) {
                val next = if (run == null) "call $WISHES_TOOL" else "stop"
                ToolResult("Not stored.\n${takenBackNotice(listOf(put.tile))}\nNext: $next.", failed = true)
            } else {
                pictured(
                    ToolResult(
                        "Not stored: ${put.reason}.${problems(
                            put.findings,
                        )}\nNext: fix that and call tile_put again. The user does not see this problem, only that you are still at work.",
                        failed = true,
                    ),
                    put.drawings,
                )
            }
        }
    }

    private suspend fun pictured(answer: ToolResult, drawings: List<TileDrawing>): ToolResult {
        if (drawings.isEmpty()) return answer
        val picture = try {
            painter.paint(drawings)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("tile_picture_failed", cause = e)
            return answer
        }
        val leftOut = if (picture.leftOut.isEmpty()) "" else "\nNot in the picture: ${picture.leftOut.joinToString(", ")}."
        return ToolResult(answer.text + leftOut, answer.failed, picture.png)
    }

    private suspend fun answered(put: TilePut.Added, request: TileRequest?, last: Boolean, look: Looker): ToolResult {
        val drawn = pictured(ToolResult(""), put.drawings)
        val png = drawn.image?.takeIf { put.findings.none { it.fault } }
        val bothers = if (png == null || request == null) null else look(Shown(request, card = false, png))
        return ToolResult(added(put, last, bothers) + drawn.text, image = drawn.image)
    }

    /** `last` is a wish after which there is no other to ask for. */
    private fun added(put: TilePut.Added, last: Boolean, bothers: String?): String {
        val done = if (last) "stop" else "call $WISHES_TOOL with wait true"
        val next = when {
            bothers != null -> fixOnce("tile", bothers, "tile_put", done)
            put.findings.none { it.fault } ->
                "if you can make it better, call tile_put again, the user keeps one version for one wish. When you are done, $done."
            else -> "fix the problems and call tile_put again, at most three times, then ${if (last) "stop" else "call $WISHES_TOOL"}."
        }
        return "Added version ${put.version} of tile ${put.tile}.${problems(put.findings)}${put.reading()}\nNext: $next"
    }
}

/** What the printed output reads as and the shell line that waits for the user, when a put has them. */
internal fun TilePut.Added.reading(): String {
    val printed = when (val result = read) {
        null -> ""
        is TileResult.Ok -> "\nThe printed output reads as ${result.value}"
        is TileResult.Failed -> "\nThe printed output cannot be read: ${result.problem.describe()}"
    }
    return printed + approval?.let { "\nThis shell line runs only after the user approves it in the app: $it" }.orEmpty()
}

internal fun problems(findings: List<TileFinding>): String {
    val (faults, notes) = findings.partition { it.fault }
    val weighed = if (notes.isEmpty()) "" else "\nNotes on the composition, weigh each:${lines(notes)}"
    return lines(faults) + weighed
}

private fun lines(findings: List<TileFinding>): String = findings.joinToString("") { finding ->
    val seen = finding.seen.groupBy { it.state }.entries.joinToString("; ") { (state, places) ->
        "${state.named()}: ${places.sizes()}"
    }
    "\n- ${finding.problem.describe()}" + if (seen.isEmpty()) "" else " [$seen]"
}

private fun List<TilePlace>.sizes(): String = groupBy { it.size }.entries.joinToString(", ") { (size, places) ->
    val only = places.singleOrNull()?.let { if (it.living) " living" else " still" }.orEmpty()
    "${size.cols}x${size.rows}$only"
}

internal fun String?.named(): String = when {
    this == null -> "sample"
    startsWith("after ") -> this
    else -> "state $this"
}
