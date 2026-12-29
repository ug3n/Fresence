package app.fresence.client.tiles

import app.fresence.model.scene.TileLineAsk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlin.time.Duration

/** What became of the shell line of a program an agent put. */
sealed interface LineTry {
    /** `data` is what the program makes of what the line printed here, `drawings` show it in place of the sample. */
    data class Ran(val data: JsonObject, val findings: List<TileFinding>, val drawings: List<TileDrawing>) : LineTry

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

    /** Whether the user lets the agent see what the line prints, null when nothing was said within `patience`. */
    internal suspend fun ask(tile: String, line: String, patience: Duration): Boolean? {
        val mine = Waiting(TileLineAsk(tile, line))
        if (mine.ask in shown.value) return true
        waiting.update { it + mine }
        return try {
            withTimeoutOrNull(patience) { mine.answer.await() }
        } finally {
            waiting.update { it - mine }
        }
    }
}
