package app.fresence.desktop.tileagent

import app.fresence.client.tiles.TileBench
import app.fresence.protocol.SAVED_CARD_PLAN_MAX_CHARS
import app.fresence.uikit.isSymbolName
import fresence.content.v1.CardPlan
import fresence.content.v1.Place
import fresence.content.v1.PlanAct
import fresence.content.v1.PlanActKind
import fresence.content.v1.PlanCell
import fresence.content.v1.PlanKind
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
private const val ACT_WORDS_MAX_CHARS = 24

/** Codex ends a tool call at 10 minutes and Claude Code a silent one at 5. */
internal val PERSON_WAIT = 4.minutes

private const val STILL_WAITING = "Still waiting, stop here.\nThe plan is on the card in the app. " +
    "Do not draw the rest: you are asked again once they tap Draw."

internal fun JsonArrayBuilder.cardPlanTool() {
    tool(
        PLAN_PUT_TOOL,
        "Show the user the plan of a new card before the rest of it is drawn, with the main tile already put by tile_put. " +
            "`row` and `detail` are as card_put takes them, and every tile also has `phrase`, what it will say, and `source`, " +
            "where its data comes from, both for the user to read. The app sketches each tile in thin lines until it is made: " +
            "`shows` is what stands on it, one of $PLAN_KINDS. `icon` is a Material Symbol of its subject, drawn on a small tile, in a list " +
            "and when no `shows` fits. The sketch has empty zeros, so write no made-up figures. `act` is {kind, words} on a tile that does " +
            "something when pressed, the main one too: kind is tap, write or open, words are what the user reads, " +
            "as \"Tap: +1\" or \"Open\", up to $ACT_WORDS_MAX_CHARS characters. " +
            "Waits for them to tap Draw and answers with the plan as they left it.",
        required = listOf("id", "row", "detail", "main"),
    ) {
        field("id", "string", "The card id a wish gave")
        tiles("row", "The strip that is always visible, 4 columns and 1 row")
        tiles("detail", "The grid that opens under it, 4 columns and up to 4 rows")
        field("main", "string", "The `id` of the own tile that is already put, or the `kind` of a built-in one")
    }
}

private fun PlanKind.word() = name.removePrefix("PLAN_KIND_").lowercase()

private val PlanKind.about: String
    get() = when (this) {
        PlanKind.PLAN_KIND_UNSPECIFIED -> ""
        PlanKind.PLAN_KIND_NUMBER -> "one figure"
        PlanKind.PLAN_KIND_GOAL -> "a ring filling towards a goal"
        PlanKind.PLAN_KIND_BY_DAYS -> "a bar a day"
        PlanKind.PLAN_KIND_OVER_TIME -> "a curve"
        PlanKind.PLAN_KIND_MADE_OF -> "parts of a whole"
        PlanKind.PLAN_KIND_LIST -> "rows of things"
        PlanKind.PLAN_KIND_TODO -> "rows to tick"
        PlanKind.PLAN_KIND_TIME_LEFT -> "time till or since something"
        PlanKind.PLAN_KIND_STREAK -> "days in a row"
        PlanKind.PLAN_KIND_TEXT -> "words"
        PlanKind.PLAN_KIND_PEOPLE -> "friends"
        PlanKind.PLAN_KIND_PICTURE -> "a photo or a scene"
        PlanKind.PLAN_KIND_PLACE -> "a map"
        PlanKind.PLAN_KIND_PLAYER -> "music that plays"
        PlanKind.PLAN_KIND_GAME -> "a game"
        PlanKind.PLAN_KIND_CHARACTER -> "a pet or a mascot"
    }

private val planKinds = PlanKind.entries.filter { it != PlanKind.PLAN_KIND_UNSPECIFIED }

internal val PLAN_KINDS = planKinds.joinToString { "${it.word()} (${it.about})" }

internal fun planKind(word: String): PlanKind = planKinds.firstOrNull { it.word() == word } ?: PlanKind.PLAN_KIND_UNSPECIFIED

/** An unknown `shows` falls back to the icon, so it needs one. */
internal fun sketchFaults(of: String, shows: String, icon: String): List<String> = listOfNotNull(
    "$of: there is no icon `$icon`, name a Material Symbol".takeIf { icon.isNotEmpty() && !isSymbolName(icon) },
    "$of: `shows` has no `$shows`, take one of ${planKinds.joinToString { it.word() }} or give an `icon`"
        .takeIf { shows.isNotEmpty() && icon.isEmpty() && planKind(shows) == PlanKind.PLAN_KIND_UNSPECIFIED },
)

private fun PlanActKind.word() = name.removePrefix("PLAN_ACT_KIND_").lowercase()

private val actKinds = PlanActKind.entries.filter { it != PlanActKind.PLAN_ACT_KIND_UNSPECIFIED }

private fun JsonObject.act(): PlanAct? = (get("act") as? JsonObject)?.let { act ->
    PlanAct(kind = actKinds.firstOrNull { it.word() == act.text("kind") } ?: PlanActKind.PLAN_ACT_KIND_UNSPECIFIED, words = act.text("words"))
}

private fun actFaults(cell: PlanCell): List<String> {
    val act = cell.act ?: return emptyList()
    return listOfNotNull(
        "${cell.id}: the `kind` of `act` is one of ${actKinds.joinToString { it.word() }}".takeIf { act.kind == PlanActKind.PLAN_ACT_KIND_UNSPECIFIED },
        "${cell.id}: `act` has no `words`".takeIf { act.words.isEmpty() },
        "${cell.id}: the `words` of `act` are ${act.words.length} characters, at most $ACT_WORDS_MAX_CHARS"
            .takeIf { act.words.length > ACT_WORDS_MAX_CHARS },
    )
}

private fun failed(text: String) = ToolResult(text, failed = true)

private fun JsonObject.text(name: String) = (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()

private class Planned(val cell: PlanCell, val faults: List<String>)

/** In a plan the row of the card is row 0 and its detail grid starts under it. */
private fun planned(card: String, grid: Any?, firstRow: Int): List<Planned> = (grid as? JsonArray).orEmpty().map { element ->
    val tile = element as JsonObject
    fun number(name: String) = tile.getValue(name).jsonPrimitive.int
    val kind = tile.text("kind")
    val own = kind == "own"
    val cell = PlanCell(
        id = if (own) "$card-${tile.text("id").removePrefix("$card-")}" else kind,
        place = Place(col = number("col"), row = number("row") + firstRow, cols = number("cols"), rows = number("rows")),
        phrase = tile.text("phrase"),
        source = tile.text("source"),
        kind = if (own) "" else kind,
        shows = planKind(tile.text("shows")),
        icon = tile.text("icon"),
        act = tile.act(),
    )
    Planned(cell, sketchFaults(cell.id, tile.text("shows"), cell.icon) + actFaults(cell))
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
        cells.sumOf { it.phrase.length + it.source.length + (it.act?.words?.length ?: 0) } > SAVED_CARD_PLAN_MAX_CHARS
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
    val sketch = listOfNotNull(
        "shows ${shows.word()}".takeIf { shows != PlanKind.PLAN_KIND_UNSPECIFIED },
        "icon $icon".takeIf { icon.isNotEmpty() },
        act?.let { "${it.kind.word()} \"${it.words}\"" },
    )
    return "\n- ${kind.ifEmpty { id }} $where ${at.cols}x${at.rows}: $phrase (from $source)${sketch.joinToString("") { ", $it" }}"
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
        val planned = if (faults.isEmpty()) planned(id, arguments["row"], 0) + planned(id, arguments["detail"], 1) else emptyList()
        val cells = planned.map { it.cell }
        val first = cells.firstOrNull { it.id == main || it.id == "$id-$main" }
        if (faults.isEmpty()) {
            faults += wordingFaults(cells) + planned.flatMap { it.faults } + listOfNotNull(mainFault(main, first, cards.tiles(id, session).keys))
        }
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
