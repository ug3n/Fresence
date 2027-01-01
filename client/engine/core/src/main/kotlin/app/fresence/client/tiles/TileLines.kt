package app.fresence.client.tiles

import app.fresence.client.collect.Elements
import app.fresence.model.AccountContent
import app.fresence.model.StoredTile
import app.fresence.model.drawingDevice
import app.fresence.model.runsAs
import app.fresence.model.scene.TileLineAsk
import app.fresence.model.storedTile
import app.fresence.model.storedTiles
import app.fresence.model.tileOrigin
import app.fresence.model.withStoredTile
import app.fresence.model.withStoredTiles
import fresence.content.v1.TileChoice
import fresence.local.v1.ApprovedLines
import fresence.local.v1.Config
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import okio.ByteString
import kotlin.time.Duration

private const val MAX_KEPT_LINES = 16

/** The shell lines the user approved for `tile` on this device, by their exact text. */
internal fun Config.approvedLines(tile: String): Set<String> {
    val last = tile_shells[tile] ?: return emptySet()
    return tile_lines[tile]?.lines.orEmpty().toSet() + last
}

internal fun Config.approving(tile: String, line: String): Config {
    val lines = (approvedLines(tile) - line + line).toList().takeLast(MAX_KEPT_LINES)
    return copy(tile_shells = tile_shells + (tile to line), tile_lines = tile_lines + (tile to ApprovedLines(lines = lines)))
}

internal fun Config.forgettingLines(tile: String): Config = copy(tile_shells = tile_shells - tile, tile_lines = tile_lines - tile)

/** `card` is the first device a card names for the tile; `listed` are the devices of the account that can run a line, `own` is this one. */
internal data class LineComputers(val own: ByteString = ByteString.EMPTY, val card: ByteString? = null, val listed: Set<ByteString> = emptySet()) {
    /** The computer a line is about, also one that left the account. */
    fun named(choice: TileChoice?): ByteString? = choice?.computer?.takeIf { it.size > 0 } ?: card

    /** Null when no computer of the account has the line, so each of them may take it. */
    fun owner(choice: TileChoice?): ByteString? = named(choice)?.takeIf { it in listed }
}

internal fun AccountContent.lineComputers(tile: String, own: ByteString, active: Set<ByteString>): LineComputers {
    val named = Elements.tilesOfAllDevices(this)[tile].orEmpty().map { it.first.bytes }
    val able = active.filterTo(HashSet()) { devices.drawingDevice(it, shell = true, app = emptyList()) == it }
    return LineComputers(own, named.firstOrNull { it.size > 0 }, able)
}

/**
 * The account once a line of `program` was approved on the computer `lines` is of: an input whose computer left the account
 * goes there, one of another computer stays. A saved card keeps what the user set on its own copy of the tile.
 */
internal fun AccountContent.withLinesTaken(tile: String, program: StoredTile, inputs: Set<String>, lines: LineComputers): AccountContent {
    fun StoredTile.withLines(): StoredTile {
        if (!runsAs(program)) return this
        val set = program()
        val taken = inputs.filter { input -> lines.owner(set.choices[input]).let { it == null || it == lines.own } }
        return setLike(set.copy(choices = set.choices + taken.associateWith { TileChoice(computer = lines.own) }), ownSetup)
    }
    val placed = storedTile(tile)?.withLines()
    val account = if (placed == null) this else withStoredTile(tile, placed)
    return account.copy(
        saved_cards = saved_cards.mapValues { (_, card) ->
            val held = card.storedTiles
            val taken = held.mapValues { (id, one) -> if (id.tileOrigin == tile.tileOrigin) one.withLines() else one }
            if (taken == held) card else card.withStoredTiles(taken)
        },
    )
}

/** What became of the shell lines of a program an agent put; `drawings` show what the lines that ran gave in place of the sample. */
class LinesTried(val each: Map<String, LineTry>, val findings: List<TileFinding> = emptyList(), val drawings: List<TileDrawing> = emptyList()) {
    val allRan: Boolean get() = each.values.all { it is LineTry.Ran }

    val anyBroke: Boolean get() = each.values.any { it is LineTry.Broke }
}

sealed interface LineTry {
    /** `data` is what the program makes of what the line printed here. */
    data class Ran(val data: JsonObject) : LineTry

    /** The line or the reading of its output failed; `problem` is for the agent. */
    data class Broke(val problem: String) : LineTry

    data object Left : LineTry

    data object Unanswered : LineTry
}

/** The shell lines agents wait for the user to answer, one entry a waiting call. */
class TileLines {
    private class Waiting(val ask: TileLineAsk) {
        val answer = CompletableDeferred<Boolean>()
    }

    private val waiting = MutableStateFlow(emptyList<Waiting>())

    /** The lines whose output the user let an agent see, until the app is closed. */
    private val shown = MutableStateFlow(emptySet<TileLineAsk>())

    val asked: Flow<TileLineAsk?> = waiting.map { it.firstOrNull()?.ask }.distinctUntilChanged()

    fun answer(tile: String, line: String, allowed: Boolean) {
        val answered = TileLineAsk(tile, line)
        val calls = waiting.value.filter { it.ask == answered }
        if (allowed && calls.isNotEmpty()) shown.update { it + answered }
        calls.forEach { it.answer.complete(allowed) }
    }

    /** Asks about `lines` one by one: whether the user lets the agent see what each prints, without those not answered within `patience`. */
    internal suspend fun ask(tile: String, lines: List<String>, patience: Duration): Map<String, Boolean> {
        val answers = mutableMapOf<String, Boolean>()
        withTimeoutOrNull(patience) { lines.forEach { answers[it] = ask(tile, it) } }
        return answers
    }

    private suspend fun ask(tile: String, line: String): Boolean {
        val mine = Waiting(TileLineAsk(tile, line))
        if (mine.ask in shown.value) return true
        waiting.update { it + mine }
        return try {
            mine.answer.await()
        } finally {
            waiting.update { it - mine }
        }
    }
}
