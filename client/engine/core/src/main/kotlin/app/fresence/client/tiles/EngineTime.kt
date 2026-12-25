package app.fresence.client.tiles

import app.fresence.model.AccountId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val SHARE = 1.seconds
private val WINDOW = 1.minutes

/** The engine time the programs of each member took at this device in the last minute. */
internal class EngineTime(private val monotonic: () -> Duration) {
    private class Run(val end: Duration, val took: Duration)

    private val runs = MutableStateFlow<Map<AccountId, List<Run>>>(emptyMap())

    /** How long until `member` has engine time again; zero when they have some now. */
    fun wait(member: AccountId): Duration {
        val recent = recent(member)
        var over = recent.total() - SHARE
        if (over < Duration.ZERO) return Duration.ZERO
        for (run in recent) {
            over -= run.took
            if (over < Duration.ZERO) return run.end + WINDOW - monotonic()
        }
        return WINDOW
    }

    /** Counts what the program of `engine` runs in `block`; `left` says whether the member still has time. */
    suspend fun <T> spend(member: AccountId, engine: TileEngine, block: suspend (left: () -> Boolean) -> T): T {
        val before = recent(member).total()
        val from = engine.took
        try {
            return block { before + (engine.took - from) < SHARE }
        } finally {
            val end = monotonic()
            val run = Run(end, engine.took - from)
            runs.update { it + (member to it[member].orEmpty().filter { past -> past.end > end - WINDOW } + run) }
        }
    }

    private fun recent(member: AccountId): List<Run> {
        val since = monotonic() - WINDOW
        return runs.value[member].orEmpty().filter { it.end > since }
    }

    private fun List<Run>.total(): Duration = fold(Duration.ZERO) { sum, run -> sum + run.took }
}
