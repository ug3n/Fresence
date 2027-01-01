package app.fresence.desktop.tileagent

import app.fresence.client.runtime.Logger
import app.fresence.client.tiles.CardRequest
import app.fresence.client.tiles.CardStored
import app.fresence.client.tiles.TileBench
import app.fresence.client.tiles.TileDrawing
import app.fresence.client.tiles.TileGuide
import app.fresence.client.tiles.TilePut
import app.fresence.client.tiles.TileRequest
import app.fresence.client.tiles.TileWishHeld
import app.fresence.client.tiles.program
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.programTile
import app.fresence.model.storedTiles
import app.fresence.protocol.SAVED_CARD_NAME_MAX_CHARS
import app.fresence.protocol.SAVED_CARD_PLAN_MAX_CHARS
import fresence.content.v1.Layout
import fresence.content.v1.SavedCard
import fresence.content.v1.SceneDrawing
import fresence.content.v1.TileProgram
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.Locale
import kotlin.math.floor
import kotlin.time.Duration
import kotlin.time.Instant

internal const val CARD_GUIDE_TOOL = "card_guide"
internal const val CARD_PUT_TOOL = "card_put"
private const val CARD_CODE_MAX_BYTES = 64 * 1024
private const val TEXT_CONTRAST = 4.5f

internal fun JsonArrayBuilder.cardTools() {
    tool(
        CARD_GUIDE_TOOL,
        "Read this before making or changing a whole card: the set of tiles friends see, built-in ones and your own.",
        required = listOf("id"),
    ) {
        field("id", "string", "The card id a wish gave")
    }
    tool(
        CARD_PUT_TOOL,
        "Store a whole card: every tile and its place. Put your own tiles with tile_put first. The user then decides whether to use it.",
        required = listOf("id", "row", "detail"),
    ) {
        field("id", "string", "The card id a wish gave")
        field("name", "string", "Name of the card the user sees, needed for a new one")
        field("plan", "string", "The one story of the card and what each tile adds to it")
        val styles = TileGuide.styles.joinToString()
        field("style", "string", "Style pack of the card, one of $styles; new tiles take it. Leave out to keep it")
        tiles("row", "The strip that is always visible, 4 columns and 1 row")
        tiles("detail", "The grid that opens under it, 4 columns and up to 4 rows")
    }
}

internal fun JsonObjectBuilder.tiles(name: String, description: String) {
    putJsonObject(name) {
        put("type", "array")
        put("description", description)
        putJsonObject("items") { put("type", "object") }
    }
}

private fun failed(text: String) = ToolResult(text, failed = true)

private fun cardTakenBack(card: String, run: RunPass?) = failed(
    "Not stored.\nThe user took back the request for card $card. Stop working on that request.\n" +
        "Next: ${if (run == null) "call $WISHES_TOOL" else "stop"}.",
)

/** By account id, the size each custom tile has in the saved card. */
private fun SavedCard?.sizes(): Map<String, TileSize> {
    val layout = this?.layout ?: return emptyMap()
    return (layout.row + layout.detail).mapNotNull { widget ->
        val tile = widget.programTile ?: return@mapNotNull null
        val place = widget.place ?: return@mapNotNull null
        tile to TileSize(place.cols, place.rows)
    }.toMap()
}

private fun tooLong(new: Boolean, name: String, plan: String): List<String> = listOfNotNull(
    "the `name` is ${name.length} characters, at most $SAVED_CARD_NAME_MAX_CHARS".takeIf { new && name.length > SAVED_CARD_NAME_MAX_CHARS },
    "the `plan` is ${plan.length} characters, at most $SAVED_CARD_PLAN_MAX_CHARS".takeIf { plan.length > SAVED_CARD_PLAN_MAX_CHARS },
)

private fun tooHeavy(programs: Map<String, TileProgram>): String? {
    val sizes = programs.mapValues { (_, program) -> program.code.encodeToByteArray().size + program.source.encodeToByteArray().size }
    val total = sizes.values.sum()
    if (total <= CARD_CODE_MAX_BYTES) return null
    val heaviest = sizes.maxBy { it.value }.key
    return "the code and source of the own tiles are $total bytes, at most $CARD_CODE_MAX_BYTES; $heaviest is the largest"
}

private fun Layout.styled(style: String) = if (style.isEmpty()) this else copy(style = style)

private fun unknownStyle(style: String): String? {
    if (style.isEmpty() || style in TileGuide.styles) return null
    return "there is no style `$style`; `style` is one of ${TileGuide.styles.joinToString()}, or left out to keep the card's own"
}

private fun spots(card: String, saved: SavedCard): List<Pair<String, String>> {
    val layout = saved.layout ?: return emptyList()
    return listOf("row" to layout.row, "detail" to layout.detail).flatMap { (strip, widgets) ->
        cardGrid(card, widgets).map { element ->
            val tile = element.jsonObject
            val name = tile["id"]?.let { "$card-${it.jsonPrimitive.content}" } ?: tile.getValue("kind").jsonPrimitive.content
            name to "$strip ${listOf("col", "row", "cols", "rows").map(tile::getValue)}"
        }
    }
}

private fun changes(card: String, before: SavedCard, after: SavedCard): String {
    val left = spots(card, before).toMutableList()
    val came = spots(card, after).toMutableList()
    came.removeAll { left.remove(it) }
    val moved = mutableListOf<String>()
    val added = mutableListOf<String>()
    came.forEach { (name, _) ->
        val from = left.indexOfFirst { it.first == name }
        if (from < 0) {
            added += name
        } else {
            left.removeAt(from)
            moved += name
        }
    }
    val programsBefore = before.storedTiles.mapValues { it.value.program() }
    val recoded = after.storedTiles.filter { (tile, stored) ->
        val old = programsBefore[tile] ?: return@filter false
        val program = stored.program()
        old.code != program.code || old.source != program.source
    }.keys
    val lines = listOf("added" to added, "removed" to left.map { it.first }, "moved" to moved, "new code" to recoded)
        .filter { (_, tiles) -> tiles.isNotEmpty() }
        .joinToString("") { (what, tiles) -> "\n- $what: ${tiles.joinToString()}" }
    return if (lines.isEmpty()) "" else "\nAgainst the card before:$lines"
}

private fun ratio(value: Float) = String.format(Locale.ROOT, "%.1f", floor(value * 10) / 10)

internal class CardTools(private val bench: TileBench, private val log: Logger, private val pictured: suspend (ToolResult, List<TileDrawing>) -> ToolResult) {

    private val cards get() = bench.cards

    private fun noCard(card: String) = bench.unnamed(card)?.let { failed("$it.\nNext: call $KIND_TOOL with id $card.") }
        ?: failed("No card `$card`.\nNext: call $WISHES_TOOL.")

    fun line(wish: TileWishHeld): String {
        val saved = cards.request(wish.tile)?.saved
        val kind = if (saved == null) "a new card ${wish.tile}" else "a change to card ${wish.tile} (${saved.name})"
        val words = "$kind: ${wish.text}${wish.answeredLines()}"
        return words + if (wish.problem.isEmpty()) "" else "\n  Your last card was not stored: ${wish.problem}"
    }

    fun next(card: String): String {
        val request = cards.request(card)
        val read = if (request?.saved == null) "" else "tile_list $card, "
        val planned = request != null && request.saved == null && request.plan?.accepted_at == null
        val plan = if (planned) "tile_put with card $card and size for the main tile, $PLAN_PUT_TOOL with id $card, " else ""
        return "$read$CARD_GUIDE_TOOL $card if you have not read it, " +
            "${plan}tile_put with card $card and size for each own tile, then $CARD_PUT_TOOL with id $card."
    }

    suspend fun guide(arguments: JsonObject, session: String?): ToolResult {
        val id = arguments.string("id") ?: return failed("$CARD_GUIDE_TOOL needs the string `id`.")
        val request = cards.request(id) ?: return noCard(id)
        cards.renew(id, session)
        val guide = TileGuide.card(request.makeup).replace("{kinds}", builtinKinds())
        val style = request.saved?.layout?.style
        return ToolResult(
            "$guide\nThis card is `$id`: pass it as `card` to tile_put and as `id` to $CARD_PUT_TOOL.\n${TileGuide.cardStyle(style)}",
            pictures = styleSamples(style),
        )
    }

    /** Null when there is no such card. */
    suspend fun view(card: String, session: String?): ToolResult? {
        val request = cards.request(card) ?: return null
        val saved = request.saved
        val head = listOfNotNull(
            "Card $card: ${saved?.name ?: "new, not stored yet"}",
            "Theme: ${request.theme}",
            "Makeup: ${request.makeup.name.lowercase()}",
            TileGuide.cardStyle(saved?.layout?.style),
            request.wish?.let { "The user asks: ${it.text}" },
            request.wish?.problem?.takeIf { it.isNotEmpty() }?.let { "Your last card was not stored: $it" },
            request.plan?.takeIf { it.accepted_at != null }?.let(::drawnPlan),
        )
        val put = cards.tiles(card, session).map { (tile, held) -> "$tile ${held.size.word()}" }
        val waiting = if (put.isEmpty()) "" else "\n\nPut and not stored in the card yet: ${put.joinToString(", ")}"
        val held = saved?.let { "\n\n${kept(request, it)}" }.orEmpty()
        return ToolResult("${head.joinToString("\n")}$held$waiting\n\nNext: ${next(card)}")
    }

    private fun kept(request: CardRequest, saved: SavedCard): String {
        val layout = buildJsonObject {
            put("row", cardGrid(request.card, saved.layout?.row.orEmpty()))
            put("detail", cardGrid(request.card, saved.layout?.detail.orEmpty()))
        }
        val sizes = saved.sizes()
        val code = saved.storedTiles.entries.joinToString("") { (tile, stored) ->
            val program = stored.program()
            val source = if (program.source.isEmpty()) "" else "\n\nsource.js:\n${program.source}"
            "\n\nTile $tile ${sizes[tile]?.word().orEmpty()}:\n${program.code}$source"
        }
        return "Plan: ${saved.plan}\n\nLayout, as $CARD_PUT_TOOL takes it:\n$layout$code"
    }

    suspend fun putTile(arguments: JsonObject, card: String, session: String?, run: RunPass?, patience: Duration): ToolResult {
        val id = arguments.string("id")
        val code = arguments.string("code")
        val size = arguments.string("size")?.let(::tileSize)
        if (id == null || code == null || size == null) {
            return failed("tile_put with `card` needs the strings `id`, `code` and `size`, such as \"2x2\".")
        }
        val name = id.removePrefix("$card-")
        val put = cards.putTile(
            card = card,
            name = name,
            size = size,
            code = code,
            source = arguments.string("source").orEmpty(),
            title = arguments.string("name"),
            printed = arguments.string("printed"),
            schemes = tilePalettes,
            session = session,
            taken = run?.taken,
        )
        return when (put) {
            is TilePut.Added -> added(put, card, name, size, run, patience)

            is TilePut.Refused -> if (put.takenBack) {
                cardTakenBack(card, run)
            } else {
                pictured(failed("Not stored: ${put.reason}.${problems(put.findings)}\nNext: fix that and call tile_put again."), put.drawings)
            }
        }
    }

    private suspend fun added(put: TilePut.Added, card: String, name: String, size: TileSize, run: RunPass?, patience: Duration): ToolResult {
        run?.leftAt(put.tile, put.lineLeft(null))
        val tried = run.whileAsking { bench.tryLines(put, patience, tilePalettes, listOf(size)) }
        run?.leftAt(put.tile, put.lineLeft(tried))
        val findings = (put.findings + tried?.findings.orEmpty()).distinct()
        val then = "put your other tiles and call $CARD_PUT_TOOL, where this one is kind \"own\" with id \"$name\"."
        val next = when {
            tried?.anyBroke == true -> "fix the line or how its output is read with tile_put again, at most three times, then $then"
            tried?.allRan == false -> "do not guess what the line prints. ${then.replaceFirstChar { it.uppercase() }}"
            else -> "fix the faults with tile_put again, or $then"
        }
        return pictured(
            ToolResult("Put tile ${put.tile} for card $card, ${size.word()}.${problems(findings)}${put.reading(tried)}\nNext: $next"),
            tried?.drawings?.ifEmpty { null } ?: put.drawings,
        )
    }

    suspend fun put(arguments: JsonObject, session: String?, run: RunPass?, look: Looker): ToolResult {
        val id = arguments.string("id") ?: return failed("$CARD_PUT_TOOL needs the string `id` and the lists `row` and `detail`.")
        if (run != null && bench.asked(run.taken) == null) return failed("The user no longer asks for this card. Stop.")
        val request = cards.request(id) ?: return if (cards.withdrawn(id, session)) cardTakenBack(id, run) else noCard(id)
        val name = arguments.string("name").orEmpty()
        val plan = arguments.string("plan")?.takeIf { it.isNotEmpty() } ?: request.saved?.plan.orEmpty()
        val layout = cardLayout(arguments, id, request.makeup, request.saved?.plan.orEmpty())
        val style = arguments.string("style").orEmpty()
        val shown = layout.layout.keepingLooks(request.saved).styled(style)
        val sizes = request.saved.sizes() + cards.tiles(id, session).mapValues { it.value.size }
        val resized = layout.custom.mapNotNull { (tile, size) ->
            sizes[tile]?.takeIf { it != size }?.let { "$tile stands ${size.word()}, it is made for ${it.word()}" }
        }
        val unnamed = listOfNotNull("a new card needs a `name`".takeIf { request.saved == null && name.isEmpty() })
        val programs = cards.programs(id, shown, session)
        val unput = programs.filterValues { it == null }.keys.map { "$it is on the card and was not put" }
        val found = programs.mapNotNull { (tile, program) -> program?.let { tile to it } }.toMap()
        val faults = layout.faults + unnamed + resized + unput + tooLong(request.saved == null, name, plan) +
            listOfNotNull(tooHeavy(found), unknownStyle(style))
        if (faults.isNotEmpty()) return refused(id, faults, session)
        val now = cards.now()
        val drawings = cards.drawings(shown, found, now)
        val undrawn = layout.custom.filterKeys { it !in drawings }.map { (tile, size) -> "$tile does not draw in ${size.word()}" }
        if (undrawn.isNotEmpty()) return refused(id, undrawn, session)
        val asked = bench.requestFor(id)
        return when (val stored = cards.store(id, name, plan, shown, session, run?.taken)) {
            is CardStored.Stored -> {
                run?.made = true
                run?.cardMade = true
                val notes = layout.notes + looks(found.filterKeys(layout.custom::containsKey), layout.custom)
                val png = picture(stored.saved, found, drawings.values.toList(), now)
                ToolResult(stored(id, stored, notes, last = run != null, bothers(asked, png, look)), image = png)
            }

            is CardStored.Refused -> if (stored.takenBack) cardTakenBack(id, run) else refused(id, listOf(stored.reason), session)
        }
    }

    private suspend fun bothers(asked: TileRequest?, png: ByteArray?, look: Looker): String? =
        if (asked == null || png == null) null else look(Shown(asked, card = true, png))

    private suspend fun refused(card: String, faults: List<String>, session: String?): ToolResult {
        cards.refused(card, faults.joinToString("; "), session)
        return failed("Not stored:${faults.joinToString("") { "\n- $it" }}\nNext: fix that and call $CARD_PUT_TOOL again.")
    }

    private suspend fun picture(saved: SavedCard, programs: Map<String, TileProgram>, drawings: List<SceneDrawing>, now: Instant): ByteArray? {
        val layout = saved.layout ?: return null
        return try {
            cardPicture(saved.name, layout, drawings, now, bench.cards.canvases(layout, programs, now))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("card_picture_failed", cause = e)
            null
        }
    }

    private suspend fun looks(programs: Map<String, TileProgram>, sizes: Map<String, TileSize>): List<String> {
        val looks = programs.mapValues { (tile, program) ->
            cards.look(tile, program, sizes.getValue(tile), tilePalettes, TEXT_CONTRAST)
        }
        val moving = looks.filterValues { it.moves }.keys
        val many = "${moving.joinToString()} all move by themselves, let one tile move at most".takeIf { moving.size > 1 }
        val faint = looks.flatMap { (tile, look) ->
            look.faint.groupBy { it.node }.map { (node, found) ->
                val worst = found.minBy { it.ratio }
                "$tile: text `$node` is ${ratio(worst.ratio)}:1 on ${worst.scheme}, it reads from ${ratio(TEXT_CONTRAST)}:1"
            }
        }
        return listOfNotNull(many) + faint
    }

    private fun stored(card: String, stored: CardStored.Stored, notes: List<String>, last: Boolean, bothers: String?): String {
        val saved = stored.saved
        val changed = stored.before?.let { changes(card, it, saved) }.orEmpty()
        val weighed = if (notes.isEmpty()) "" else "\nNotes on the card, weigh each:${notes.joinToString("") { "\n- $it" }}"
        val done = if (last) "stop" else "call $WISHES_TOOL with wait true"
        val next = bothers?.let { fixOnce("card", it, "tile_put for the tiles and $CARD_PUT_TOOL", done) }
            ?: "if you can make it better, call $CARD_PUT_TOOL again. When you are done, $done."
        return "Stored card $card \"${saved.name}\".$changed$weighed\nNext: $next"
    }
}
