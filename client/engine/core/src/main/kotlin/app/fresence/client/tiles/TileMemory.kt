package app.fresence.client.tiles

import app.fresence.client.crypto.instantOf
import app.fresence.client.crypto.wireOf
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.catchNonCancel
import app.fresence.model.AccountContent
import app.fresence.model.heldBySet
import app.fresence.model.storedTile
import app.fresence.model.tileIds
import fresence.content.v1.TileState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

internal val TAPS_SETTLE = 2.seconds
private val SAVE_GAP = 1.minutes

// What the account's tiles remember, with the taps of this device that the account data does not hold yet on top. A
// series of taps is one write; leaving the app writes at once what a pause of a minute was holding back.
internal class TileMemory(
    private val env: CoreEnv,
    private val content: StateFlow<AccountContent?>,
    private val atHand: StateFlow<Boolean>,
    private val now: () -> Instant,
    private val save: suspend (String, TileState) -> Unit,
    private val engine: CoroutineDispatcher = TileEngine.wasmThread,
) {
    private val tapped = MutableStateFlow<Map<String, TileState>>(emptyMap())

    // A new engine for every tap of a series would cost the program's load each time.
    private val kept = MutableStateFlow<Pair<Pair<String, String>, TileEngine>?>(null)
    internal val holding: TileEngine? get() = kept.value?.second

    init {
        SharedEngine.reportUnreadable(env.log)
    }

    /** Starts the engine ahead of the first drawing or tap of an own tile, once the app is open. */
    suspend fun warm() {
        content.first { !it?.tileIds.isNullOrEmpty() }
        atHand.first { it }
        withContext(engine) { SharedEngine.boot() }
    }

    val states: Flow<Map<String, TileState>> = combine(content, tapped) { account, own ->
        account?.tileIds.orEmpty().mapNotNull { tile -> newer(account?.tile_states?.get(tile), own[tile])?.let { tile to it } }.toMap()
    }.distinctUntilChanged()

    private fun newer(saved: TileState?, own: TileState?): TileState? = listOfNotNull(saved, own).maxByOrNull(::actedAt)

    private fun actedAt(state: TileState): Instant = state.acted_at?.let(::instantOf) ?: Instant.DISTANT_PAST

    /** Null when the account has no such tile. A tap that came while the act ran is not lost: the act runs again on top of it. */
    suspend fun act(tile: String, name: String, value: JsonPrimitive? = null): TileResult<TileTurn>? {
        while (true) {
            val account = content.value ?: return null
            val own = tapped.value
            val at = now()
            val act = TileAct(name, at.toEpochMilliseconds(), value, zoneMinutes = zoneMinutes(at))
            val code = account.storedTile(tile)?.program()?.code ?: return null
            val turn = engineOf(tile, code).act(newer(account.tile_states[tile], own[tile]) ?: TileState(), act)
            if (turn !is TileResult.Ok || tapped.compareAndSet(own, own + (tile to turn.value.after))) return turn
        }
    }

    private fun engineOf(tile: String, code: String): TileEngine {
        kept.value?.takeIf { it.first == tile to code }?.let { return it.second }
        return TileEngine(tile, code, thread = engine).also { kept.value = (tile to code) to it }
    }

    private fun releaseOutdated(account: AccountContent?) {
        val held = kept.value ?: return
        val (tile, code) = held.first
        if (account?.storedTile(tile)?.program()?.code != code && kept.compareAndSet(held, null)) held.second.close()
    }

    fun undo(tile: String, turn: TileTurn) = tapped.update { it + (tile to turn.before.copy(acted_at = wireOf(now()))) }

    suspend fun run(): Unit = coroutineScope {
        launch { content.collect { releaseOutdated(it) } }
        val savers = mutableMapOf<String, Job>()
        tapped.collect { all -> all.keys.forEach { tile -> savers.getOrPut(tile) { launch { saveSettled(tile) } } } }
    }

    private suspend fun saveSettled(tile: String) {
        var savedAt = Instant.DISTANT_PAST
        tapped.map { it[tile] }.distinctUntilChanged().collectLatest {
            withTimeoutOrNull(TAPS_SETTLE) { leaving() }
            withTimeoutOrNull(savedAt + SAVE_GAP - now()) { atHand.first { !it } }
            withContext(NonCancellable) { saveNow(tile) }
            savedAt = now()
        }
    }

    private suspend fun leaving() = atHand.dropWhile { !it }.first { !it }

    suspend fun flush() = tapped.value.keys.forEach { saveNow(it) }

    private suspend fun saveNow(tile: String) {
        val own = tapped.value[tile] ?: return
        val account = content.value ?: return
        if (tile !in account.tileIds && !account.heldBySet(tile) || newer(account.tile_states[tile], own) == account.tile_states[tile]) return
        catchNonCancel({ e -> env.log.warn("tile_state_not_saved", "tile" to tile, cause = e) }) { save(tile, own) }
    }
}
