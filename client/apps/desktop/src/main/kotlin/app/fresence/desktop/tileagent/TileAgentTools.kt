package app.fresence.desktop.tileagent

import app.fresence.client.runtime.Logger
import app.fresence.client.tiles.KindNamed
import app.fresence.client.tiles.LineTry
import app.fresence.client.tiles.LinesTried
import app.fresence.client.tiles.PRINTED_STATE
import app.fresence.client.tiles.RemadeTile
import app.fresence.client.tiles.RequestKind
import app.fresence.client.tiles.TileBench
import app.fresence.client.tiles.TileDrawing
import app.fresence.client.tiles.TileFinding
import app.fresence.client.tiles.TileGuide
import app.fresence.client.tiles.TileLook
import app.fresence.client.tiles.TilePlace
import app.fresence.client.tiles.TilePut
import app.fresence.client.tiles.TileRequest
import app.fresence.client.tiles.TileResult
import app.fresence.client.tiles.TileSummary
import app.fresence.client.tiles.TileWishHeld
import app.fresence.client.tiles.describe
import app.fresence.model.AppModel
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.TileLineLeft
import fresence.content.v1.TileArt
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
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
private const val CALL_AGAIN = "and tell the user they can call you again when they have asked for something in the app."

internal const val OWN_DRAWING = "own drawing"
private val LAYOUTS = listOf("side", "poster", "split", "center", "cut")
private val WIDGET = Regex("""\bwidget\(""")
private val LAYOUT_GIVEN = Regex("""\blayout\s*:\s*(?:["'](\w+)["'](?=\s*[,}]))?|[{,]\s*layout\s*(?=[,}])""")

internal class LabelledPicture(val label: String, val webp: ByteArray)

internal class ToolResult(val text: String, val failed: Boolean = false, val image: ByteArray? = null, val pictures: List<LabelledPicture> = emptyList())

internal fun styleSamples(cardStyle: String?): List<LabelledPicture> = TileGuide.samples(cardStyle).map { LabelledPicture(it.label, it.webp) }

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
            "Returns the problems found and a PNG of the tile as it is drawn. A shell line is shown to the user before you see its " +
            "output: the call waits for the answer up to 4 minutes, then runs the line and returns what the tile draws from it.",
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
    cardPlanTool()
    askTool()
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

/** What a run of the app sees: its one wish is taken already. */
internal val runToolList = JsonArray(toolList.filter { (it as JsonObject).string("name") != WISHES_TOOL })

internal val runToolNames = runToolList.mapNotNull { (it as JsonObject).string("name") }

internal fun kotlinx.serialization.json.JsonArrayBuilder.tool(
    name: String,
    description: String,
    required: List<String> = emptyList(),
    fields: JsonObjectBuilder.() -> Unit,
) = addJsonObject {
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
internal fun wishWait(arguments: JsonObject, longest: Duration?): Duration = if (arguments.waits()) userWait(longest) else Duration.ZERO

/** How long one call waits for the user. */
internal fun userWait(longest: Duration?): Duration = longest?.coerceIn(SHORTEST_WAIT, WISH_WAIT) ?: WISH_WAIT

private fun takenBackNotice(tiles: List<String>): String = tiles.joinToString("\n") {
    "The user took back the request for $it. Stop working on that request, no program is stored for it."
}

private fun replacedNotice(tiles: List<String>): String = tiles.joinToString("\n") {
    "The user replaced the request for $it. Drop the earlier one and work on the one below."
}

private fun kindNext(id: String) = "$KIND_TOOL with id $id and kind tile (a new tile), card (a new card) or change (the card " +
    "the user was looking at). It was typed where tiles are added, so words that do not say which mean tile."

private fun TileWishHeld.kindNext() = if (remakes == null) {
    kindNext(tile)
} else {
    "$KIND_TOOL with id $tile and kind tile. The words are about this one tile, so card or change only when they ask for a whole card."
}

private fun RemadeTile.words(): String {
    val how = look?.let {
        "Make a look of it, as \"A look of a built-in tile\" in tile_guide says: the source is `source({ look: \"${it.name}\" })`, the tile keeps " +
            "its settings, and `render` gets data of this form, here with sample values: ${it.data}"
    } ?: "This kind takes no look yet, so what you make is a tile of its own that stands beside it."
    return "\n  It is about this built-in tile on the user's card: ${builtinSettings(tile)}\n  $how"
}

private val READING_TOOLS = listOf("tile_guide", CARD_LOOK_TOOL)

private val REQUEST_TOOLS = listOf(CARD_GUIDE_TOOL, CARD_PUT_TOOL, PLAN_PUT_TOOL, ASK_TOOL)

private val MAKING_TOOLS = listOf("tile_put", CARD_PUT_TOOL, PLAN_PUT_TOOL)

internal class TileAgentTools(
    private val bench: TileBench,
    private val log: Logger,
    private val painter: TilePainter,
    model: () -> AppModel?,
    private val pictures: RequestPictureStore? = null,
    canvases: () -> Map<CanvasSlot, TileArt> = { emptyMap() },
) {
    private val cards = CardTools(bench, log, ::pictured)
    private val plans = CardPlanTool(bench)
    private val asking = AskTool(bench)
    private val cardLook = CardLook(bench, log, model, canvases)

    /** Every tool but [WISHES_TOOL], whose answer has to be taken back when it is not delivered; null for an unknown name. */
    suspend fun call(
        name: String,
        arguments: JsonObject,
        session: String?,
        run: RunPass? = null,
        patience: Duration = WISH_WAIT,
        look: Looker = { null },
    ): ToolResult? {
        val id = arguments.string("id")
        val card = arguments.string("card")
        val version = (arguments["version"] as? JsonPrimitive)?.intOrNull
        return when {
            name in READING_TOOLS -> read(name, arguments, run)

            name != "tile_list" && name != "tile_put" && name != KIND_TOOL && name !in REQUEST_TOOLS -> null

            run != null && !opens(run, name, id, card) -> closed(run)

            madeTooEarly(name, card, id) -> ToolResult(STILL_ASKING, failed = true)

            name == KIND_TOOL -> name(arguments, session, run)

            name in REQUEST_TOOLS -> ofRequest(name, arguments, session, run, patience, look)

            name == "tile_put" -> tilePut(arguments, card, session, run, patience, look)

            run != null -> asked(run, session, version)

            else -> list(id, session, version)
        }
    }

    private fun madeTooEarly(name: String, card: String?, id: String?): Boolean {
        val request = card ?: id ?: return false
        return name in MAKING_TOOLS && bench.questions.waits(request)
    }

    private suspend fun ofRequest(name: String, arguments: JsonObject, session: String?, run: RunPass?, patience: Duration, look: Looker) = when (name) {
        CARD_GUIDE_TOOL -> cards.guide(arguments, session)
        PLAN_PUT_TOOL -> plans.put(arguments, session, run, patience)
        ASK_TOOL -> asking.ask(arguments, session, run, patience)
        else -> cards.put(arguments, session, run, look)
    }

    private suspend fun tilePut(arguments: JsonObject, card: String?, session: String?, run: RunPass?, patience: Duration, look: Looker) =
        if (card == null) put(arguments, session, run, patience, look) else cards.putTile(arguments, card, session, run, patience)

    private suspend fun read(name: String, arguments: JsonObject, run: RunPass?): ToolResult =
        if (name == CARD_LOOK_TOOL) cardLook.look() else guide(arguments.string("example"), run)

    private fun forCard(run: RunPass) = bench.asked(run.taken)?.card != null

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
        "The user asks for ${wish.line(null)}\nNext: tile_guide if you have not read it, then tile_put with id ${wish.tile}." +
            "\n${TileGuide.cardStyle(bench.mainCardStyle)}"
    } else {
        "The user asks for ${cards.line(wish)}\nNext: ${cards.next(wish.tile)}"
    }

    private fun TileWishHeld.openLine() = "a request with no kind yet, id $tile: $text${remakes?.words().orEmpty()}${answeredLines()}"

    private suspend fun asked(run: RunPass, session: String?, version: Int?): ToolResult {
        val wish = bench.asked(run.taken) ?: return ToolResult("The user no longer asks for this tile. Stop.", failed = true)
        val answer = work(wish, session, version)
        return ToolResult(answer.text, answer.failed, answer.image, references(wish.tile))
    }

    private suspend fun work(wish: TileWishHeld, session: String?, version: Int?): ToolResult {
        if (wish.open) return ToolResult("The user asks for ${wish.openLine()}\nNext: ${wish.kindNext()}")
        if (wish.card != null) {
            val view = cards.view(wish.tile, session)?.text.orEmpty()
            return ToolResult("The user asks for ${cards.line(wish)}\n\n$view")
        }
        val known = bench.list().firstOrNull { it.tile == wish.tile }
        val words = "The user asks for ${wish.line(known)}\nNext: tile_guide if you have not read it, then tile_put."
        if (known == null) return ToolResult("$words\n${TileGuide.cardStyle(bench.mainCardStyle)}" + layouts(bench.list()))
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
        val words = "$kind: $text${remakes?.words().orEmpty()}${answeredLines()}"
        return words + if (problem.isEmpty()) "" else "\n  Your last program for it was not stored: $problem"
    }

    suspend fun wishes(taken: List<TileWishHeld>, waited: Duration, dropped: List<String>): ToolResult {
        val (replaced, gone) = dropped.partition { tile -> taken.any { it.tile == tile } }
        val notice = listOf(takenBackNotice(gone), replacedNotice(replaced)).filter { it.isNotEmpty() }.joinToString("") { it + "\n" }
        if (taken.isEmpty()) return ToolResult(notice + noWishes(waited))
        val known = bench.list().associateBy { it.tile }
        val lines = taken.joinToString("\n") {
            "- " + when {
                it.open -> "${it.openLine()}\n  Next: ${it.kindNext()}"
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

    private fun guide(example: String?, run: RunPass?): ToolResult {
        if (example == null) {
            val names = TileGuide.examples.joinToString(", ")
            val samples = if (run != null && forCard(run)) emptyList() else styleSamples(bench.mainCardStyle)
            return ToolResult("${TileGuide.text()}\n\nExamples, each by tile_guide with `example`: $names", pictures = samples)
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

    private suspend fun put(arguments: JsonObject, session: String?, run: RunPass?, patience: Duration, look: Looker): ToolResult {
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
            is TilePut.Added -> answered(put, request, run, patience, look)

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

    private suspend fun answered(put: TilePut.Added, request: TileRequest?, run: RunPass?, patience: Duration, look: Looker): ToolResult {
        run?.leftAt(put.tile, put.lineLeft(null))
        val tried = run.whileAsking { bench.tryLines(put, patience, tilePalettes) }
        run?.leftAt(put.tile, put.lineLeft(tried))
        val findings = (put.findings + tried?.findings.orEmpty()).distinct()
        val drawn = pictured(ToolResult(""), tried?.drawings?.ifEmpty { null } ?: put.drawings)
        val png = drawn.image?.takeIf { findings.none { it.fault } && tried?.allRan != false }
        val bothers = if (png == null || request == null) null else look(Shown(request, card = false, png))
        return ToolResult(added(put, findings, tried, last = run != null, bothers) + drawn.text, image = drawn.image)
    }

    /** `last` is a wish after which there is no other to ask for. */
    private fun added(put: TilePut.Added, findings: List<TileFinding>, tried: LinesTried?, last: Boolean, bothers: String?): String {
        val done = if (last) "stop" else "call $WISHES_TOOL with wait true"
        val thenDone = "at most three times, then ${if (last) "stop" else "call $WISHES_TOOL"}."
        val next = when {
            bothers != null -> fixOnce("tile", bothers, "tile_put", done)
            findings.any { it.fault } -> "fix the problems and call tile_put again, $thenDone"
            tried?.anyBroke == true -> "fix the line or how its output is read and call tile_put again, $thenDone"
            tried?.allRan == false -> "do not guess what the line prints. $done."
            else -> "if you can make it better, call tile_put again, the user keeps one version for one wish. When you are done, $done."
        }
        return "Added version ${put.version} of tile ${put.tile}.${problems(findings)}${put.reading(tried)}\nNext: $next"
    }
}

/** A line allowed before runs on the tile whatever the user lets the agent see. */
internal fun TilePut.Added.lineLeft(tried: LinesTried?): TileLineLeft? = when {
    tried == null -> TileLineLeft.UNALLOWED.takeIf { unapproved.isNotEmpty() }
    tried.broken() -> TileLineLeft.BROKEN
    else -> TileLineLeft.UNALLOWED.takeIf { tried.each.any { (line, end) -> end !is LineTry.Ran && line in unapproved } }
}

private fun LinesTried.broken(): Boolean {
    if (anyBroke) return true
    return each.values.any { it is LineTry.Ran } && (drawings.isEmpty() || findings.any { it.problem !is TileLook })
}

private const val MAX_TOLD_DATA_CHARS = 500
private const val EMPTY_UNTIL_ALLOWED = "so it never ran and nothing it prints is known. The tile has no data of it until they allow it."
private const val SEEN_BY_THE_TILE_ONLY = "so what it prints is not shown to you. The tile still runs it on their computer."

/** What the printed output reads as and what became of the shell line, when a put has them. */
internal fun TilePut.Added.reading(tried: LinesTried? = null): String {
    val ends = tried?.each.orEmpty()
    val printed = when (val result = read.takeIf { ends.values.none { it is LineTry.Ran } }) {
        null -> ""
        is TileResult.Ok -> "\nThe printed output reads as ${result.value}"
        is TileResult.Failed -> "\nThe printed output cannot be read: ${result.problem.describe()}"
    }
    if (tried == null) return printed + unapproved.joinToString("") { "\nThis shell line runs only after the user approves it in the app: $it" }
    return printed + ends.entries.joinToString("") { (line, end) -> "\n" + told(line, end) }
}

private fun TilePut.Added.told(line: String, end: LineTry): String {
    val named = if (lines.size == 1) "shell line" else "shell line `$line`"
    val unseen = if (line in unapproved) EMPTY_UNTIL_ALLOWED else SEEN_BY_THE_TILE_ONLY
    return when (end) {
        is LineTry.Ran ->
            "The $named ran on the user's computer and the program reads its output as " +
                "${end.data.toString().take(MAX_TOLD_DATA_CHARS)}\nThe picture shows this, not the sample: check that it is what the user asked for."

        is LineTry.Broke -> "The $named ran on the user's computer and gave nothing the tile can show: ${end.problem}"

        LineTry.Left -> "The user did not allow the $named, $unseen"

        LineTry.Unanswered -> "The user has not said whether the $named may run, $unseen"
    }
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
    this == PRINTED_STATE || startsWith("after ") -> this
    else -> "state $this"
}
