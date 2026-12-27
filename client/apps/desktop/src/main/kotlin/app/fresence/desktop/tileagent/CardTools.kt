package app.fresence.desktop.tileagent

import app.fresence.client.tiles.CardRequest
import app.fresence.client.tiles.CardStored
import app.fresence.client.tiles.TileBench
import app.fresence.client.tiles.TileDrawing
import app.fresence.client.tiles.TileGuide
import app.fresence.client.tiles.TilePut
import app.fresence.client.tiles.TileWishHeld
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileSize
import app.fresence.protocol.SAVED_CARD_NAME_MAX_CHARS
import app.fresence.protocol.SAVED_CARD_PLAN_MAX_CHARS
import fresence.content.v1.SavedCard
import fresence.content.v1.TileProgram
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

internal const val CARD_GUIDE_TOOL = "card_guide"
internal const val CARD_PUT_TOOL = "card_put"
private const val CARD_CODE_MAX_BYTES = 64 * 1024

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
        tiles("row", "The strip that is always visible, 4 columns and 1 row")
        tiles("detail", "The grid that opens under it, 4 columns and up to 4 rows")
    }
}

private fun JsonObjectBuilder.tiles(name: String, description: String) {
    putJsonObject(name) {
        put("type", "array")
        put("description", description)
        putJsonObject("items") { put("type", "object") }
    }
}

private fun failed(text: String) = ToolResult(text, failed = true)

private fun noCard(card: String) = failed("No card `$card`.\nNext: call $WISHES_TOOL.")

private fun cardTakenBack(card: String, run: RunPass?) = failed(
    "Not stored.\nThe user took back the request for card $card. Stop working on that request.\n" +
        "Next: ${if (run == null) "call $WISHES_TOOL" else "stop"}.",
)

/** By account id, the size each custom tile has in the saved card. */
private fun SavedCard?.sizes(): Map<String, TileSize> {
    val layout = this?.layout ?: return emptyMap()
    return (layout.row + layout.detail).mapNotNull { widget ->
        val element = widget.scene?.ref?.element ?: return@mapNotNull null
        val place = widget.place ?: return@mapNotNull null
        element.removePrefix(TILE_PREFIX) to TileSize(place.cols, place.rows)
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

internal class CardTools(private val bench: TileBench, private val pictured: suspend (ToolResult, List<TileDrawing>) -> ToolResult) {
    private val cards get() = bench.cards

    fun line(wish: TileWishHeld): String {
        val saved = cards.request(wish.tile)?.saved
        val kind = if (saved == null) "a new card ${wish.tile}" else "a change to card ${wish.tile} (${saved.name})"
        return "$kind: ${wish.text}" + if (wish.problem.isEmpty()) "" else "\n  Your last card was not stored: ${wish.problem}"
    }

    fun next(card: String): String {
        val read = if (cards.request(card)?.saved == null) "" else "tile_list $card, "
        return "$read$CARD_GUIDE_TOOL $card if you have not read it, " +
            "tile_put with card $card and size for each own tile, then $CARD_PUT_TOOL with id $card."
    }

    suspend fun guide(arguments: JsonObject, session: String?): ToolResult {
        val id = arguments.string("id") ?: return failed("$CARD_GUIDE_TOOL needs the string `id`.")
        val request = cards.request(id) ?: return noCard(id)
        cards.renew(id, session)
        val guide = TileGuide.card(request.makeup).replace("{kinds}", builtinKinds())
        return ToolResult("$guide\nThis card is `$id`: pass it as `card` to tile_put and as `id` to $CARD_PUT_TOOL.")
    }

    /** Null when there is no such card. */
    suspend fun view(card: String, session: String?): ToolResult? {
        val request = cards.request(card) ?: return null
        val saved = request.saved
        val head = listOfNotNull(
            "Card $card: ${saved?.name ?: "new, not stored yet"}",
            "Theme: ${request.theme}",
            "Makeup: ${request.makeup.name.lowercase()}",
            request.wish?.let { "The user asks: ${it.text}" },
            request.wish?.problem?.takeIf { it.isNotEmpty() }?.let { "Your last card was not stored: $it" },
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
        val code = saved.tiles.entries.joinToString("") { (tile, program) ->
            val source = if (program.source.isEmpty()) "" else "\n\nsource.js:\n${program.source}"
            "\n\nTile $tile ${sizes[tile]?.word().orEmpty()}:\n${program.code}$source"
        }
        return "Plan: ${saved.plan}\n\nLayout, as $CARD_PUT_TOOL takes it:\n$layout$code"
    }

    suspend fun putTile(arguments: JsonObject, card: String, session: String?, run: RunPass?): ToolResult {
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
            is TilePut.Added -> pictured(
                ToolResult(
                    "Put tile ${put.tile} for card $card, ${size.word()}.${problems(put.findings)}${put.reading()}\n" +
                        "Next: fix the faults with tile_put again, or put your other tiles and call $CARD_PUT_TOOL, " +
                        "where this one is kind \"own\" with id \"$name\".",
                ),
                put.drawings,
            )

            is TilePut.Refused -> if (put.takenBack) {
                cardTakenBack(card, run)
            } else {
                pictured(failed("Not stored: ${put.reason}.${problems(put.findings)}\nNext: fix that and call tile_put again."), put.drawings)
            }
        }
    }

    suspend fun put(arguments: JsonObject, session: String?, run: RunPass?): ToolResult {
        val id = arguments.string("id") ?: return failed("$CARD_PUT_TOOL needs the string `id` and the lists `row` and `detail`.")
        if (run != null && bench.asked(run.taken) == null) return failed("The user no longer asks for this card. Stop.")
        val request = cards.request(id) ?: return if (cards.withdrawn(id, session)) cardTakenBack(id, run) else noCard(id)
        val name = arguments.string("name").orEmpty()
        val plan = arguments.string("plan")?.takeIf { it.isNotEmpty() } ?: request.saved?.plan.orEmpty()
        val layout = cardLayout(arguments, id, request.makeup, request.saved?.plan.orEmpty())
        val sizes = request.saved.sizes() + cards.tiles(id, session).mapValues { it.value.size }
        val resized = layout.custom.mapNotNull { (tile, size) ->
            sizes[tile]?.takeIf { it != size }?.let { "$tile stands ${size.word()}, it is made for ${it.word()}" }
        }
        val unnamed = listOfNotNull("a new card needs a `name`".takeIf { request.saved == null && name.isEmpty() })
        val programs = cards.programs(id, layout.layout, session)
        val unput = programs.filterValues { it == null }.keys.map { "$it is on the card and was not put" }
        val found = programs.mapNotNull { (tile, program) -> program?.let { tile to it } }.toMap()
        val faults = layout.faults + unnamed + resized + unput + tooLong(request.saved == null, name, plan) + listOfNotNull(tooHeavy(found))
        if (faults.isNotEmpty()) return refused(id, faults, session)
        val drawings = cards.drawings(layout.layout, found)
        val undrawn = layout.custom.filterKeys { it !in drawings }.map { (tile, size) -> "$tile does not draw in ${size.word()}" }
        if (undrawn.isNotEmpty()) return refused(id, undrawn, session)
        return when (val stored = cards.store(id, name, plan, layout.layout, session, run?.taken)) {
            is CardStored.Stored -> {
                run?.made = true
                stored(id, stored.saved, layout.notes, last = run != null)
            }

            is CardStored.Refused -> if (stored.takenBack) cardTakenBack(id, run) else refused(id, listOf(stored.reason), session)
        }
    }

    private suspend fun refused(card: String, faults: List<String>, session: String?): ToolResult {
        cards.refused(card, faults.joinToString("; "), session)
        return failed("Not stored:${faults.joinToString("") { "\n- $it" }}\nNext: fix that and call $CARD_PUT_TOOL again.")
    }

    private fun stored(card: String, saved: SavedCard, notes: List<String>, last: Boolean): ToolResult {
        val weighed = if (notes.isEmpty()) "" else "\nNotes on the card, weigh each:${notes.joinToString("") { "\n- $it" }}"
        val done = if (last) "stop" else "call $WISHES_TOOL with wait true"
        return ToolResult(
            "Stored card $card \"${saved.name}\".$weighed\nNext: if you can make it better, call $CARD_PUT_TOOL again. When you are done, $done.",
        )
    }
}
