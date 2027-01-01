package app.fresence.desktop.tileagent

import app.fresence.client.tiles.TileBench
import app.fresence.protocol.SAVED_CARD_PLAN_MAX_CHARS
import fresence.content.v1.CardPlan
import fresence.content.v1.Place
import fresence.content.v1.PlanCell
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

internal const val PLAN_PUT_TOOL = "plan_put"
private const val PLAN_LINE_MAX_CHARS = 120

/** Codex ends a tool call at 10 minutes and Claude Code a silent one at 5. */
internal val PERSON_WAIT = 4.minutes

private const val STILL_WAITING = "Still waiting, stop here.\nThe plan is on the card in the app. " +
    "Do not draw the rest: you are asked again once they tap Draw."

internal fun JsonArrayBuilder.cardPlanTool() {
    tool(
        PLAN_PUT_TOOL,
        "Show the user the plan of a new card before the rest of it is drawn, with the main tile already put by tile_put. " +
            "`row` and `detail` are as card_put takes them, and every tile also has `phrase`, what it will say, and `source`, " +
            "where its data comes from, both for the user to read. Waits for them to tap Draw and answers with the plan as they left it.",
        required = listOf("id", "row", "detail", "main"),
    ) {
        field("id", "string", "The card id a wish gave")
        tiles("row", "The strip that is always visible, 4 columns and 1 row")
        tiles("detail", "The grid that opens under it, 4 columns and up to 4 rows")
        field("main", "string", "The `id` of the own tile that is already put, or the `kind` of a built-in one")
    }
}

private fun failed(text: String) = ToolResult(text, failed = true)

private fun JsonObject.text(name: String) = (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()

/** In a plan the row of the card is row 0 and its detail grid starts under it. */
private fun planCells(card: String, grid: Any?, firstRow: Int): List<PlanCell> = (grid as? JsonArray).orEmpty().map { element ->
    val tile = element as JsonObject
    fun number(name: String) = tile.getValue(name).jsonPrimitive.int
    val kind = tile.text("kind")
    val own = kind == "own"
    PlanCell(
        id = if (own) "$card-${tile.text("id").removePrefix("$card-")}" else kind,
        place = Place(col = number("col"), row = number("row") + firstRow, cols = number("cols"), rows = number("rows")),
        phrase = tile.text("phrase"),
        source = tile.text("source"),
        kind = if (own) "" else kind,
    )
}

private fun wordingFaults(cells: List<PlanCell>): List<String> = cells.flatMap { cell ->
    listOf("phrase" to cell.phrase, "source" to cell.source).mapNotNull { (name, value) ->
        when {
            value.isEmpty() -> "${cell.id} has no `$name`"
            value.length > PLAN_LINE_MAX_CHARS -> "${cell.id}: `$name` is ${value.length} characters, at most $PLAN_LINE_MAX_CHARS"
            else -> null
        }
    }
} + listOfNotNull(
    "the plan is over $SAVED_CARD_PLAN_MAX_CHARS characters".takeIf {
        cells.sumOf { it.phrase.length + it.source.length } > SAVED_CARD_PLAN_MAX_CHARS
    },
)

private fun mainFault(main: String, cell: PlanCell?, put: Set<String>): String? = when {
    cell == null -> "`main` is `$main`, which is not a tile of the plan"
    cell.kind.isEmpty() && cell.id !in put -> "the main tile ${cell.id} is not put, put it with tile_put first"
    else -> null
}

private fun PlanCell.line(): String {
    val at = checkNotNull(place)
    val where = if (at.row == 0) "row ${at.col},0" else "detail ${at.col},${at.row - 1}"
    return "\n- ${kind.ifEmpty { id }} $where ${at.cols}x${at.rows}: $phrase (from $source)"
}

/** The plan after "Draw", for the agent that makes the rest of the card. */
internal fun drawnPlan(plan: CardPlan): String {
    val (struck, kept) = plan.cells.partition { it.struck }
    val out = if (struck.isEmpty()) "" else "\nStruck out, do not make: ${struck.joinToString { "${it.id} (${it.phrase})" }}"
    val added = if (plan.words.isEmpty()) "" else "\nThey added: ${plan.words}"
    return "The user tapped Draw. The plan as they left it:${kept.joinToString("") { it.line() }}$out$added"
}

internal class CardPlanTool(private val bench: TileBench) {
    private val cards get() = bench.cards

    suspend fun put(arguments: JsonObject, session: String?, run: RunPass?, patience: Duration): ToolResult {
        val id = arguments.string("id")
        val main = arguments.string("main")
        if (id == null || main == null) return failed("$PLAN_PUT_TOOL needs the strings `id` and `main` and the lists `row` and `detail`.")
        val request = cards.request(id)?.takeIf { it.wish != null } ?: return failed("No request for a card `$id`.")
        if (request.saved != null) return failed("Card $id is stored already, change it with $CARD_PUT_TOOL.")
        request.plan?.takeIf { it.accepted_at != null }?.let { return failed("The plan of $id is drawn already. ${drawnPlan(it)}") }
        val faults = cardLayout(arguments, id, request.makeup).faults.toMutableList()
        val cells = if (faults.isEmpty()) planCells(id, arguments["row"], 0) + planCells(id, arguments["detail"], 1) else emptyList()
        val first = cells.firstOrNull { it.id == main || it.id == "$id-$main" }
        if (faults.isEmpty()) faults += wordingFaults(cells) + listOfNotNull(mainFault(main, first, cards.tiles(id, session).keys))
        if (first == null || faults.isNotEmpty()) {
            return failed("Not shown:${faults.joinToString("") { "\n- $it" }}\nNext: fix that and call $PLAN_PUT_TOOL again.")
        }
        if (!cards.plan(id, CardPlan(cells = cells, main = first.id), session, run?.taken)) return takenBack(id)
        run.whileAsking { withTimeoutOrNull(minOf(patience, PERSON_WAIT)) { cards.awaitDraw(id) } } ?: return ToolResult(STILL_WAITING)
        val drawn = cards.request(id)?.plan?.takeIf { it.accepted_at != null } ?: return takenBack(id)
        cards.renew(id, session)
        return ToolResult("${drawnPlan(drawn)}\nNext: tile_put with card $id and size for each own tile not put yet, then $CARD_PUT_TOOL.")
    }

    private fun takenBack(card: String) = failed("The user took back the request for card $card. Stop working on it.")
}
