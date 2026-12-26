package app.fresence.client.tiles

import app.fresence.client.runtime.CoreClock
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileTour
import app.fresence.model.scene.TourTile
import fresence.content.v1.Scene
import fresence.content.v1.TileState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal class LocalTileTour(private val clock: CoreClock, private val engine: CoroutineDispatcher) : TileTour {
    private val remembered = MutableStateFlow<Map<TourTile, TileState>>(emptyMap())

    override fun draw(tile: TourTile, size: TileSize, words: Map<String, String>, knobs: Map<String, KnobValue>): Flow<Scene> = remembered
        .map { it[tile] ?: TileState() }
        .distinctUntilChanged()
        .mapNotNull { state ->
            val now = clock.now()
            val input = TileInput(
                cols = size.cols,
                rows = size.rows,
                now = now.toEpochMilliseconds(),
                data = JsonObject(words.mapValues { JsonPrimitive(it.value) }),
                knobs = knobs.toJson(),
                zoneMinutes = zoneMinutes(now),
                remembered = state,
            )
            (runner(tile).render(input) as? TileResult.Ok)?.value
        }

    override suspend fun act(tile: TourTile, act: String, value: KnobValue?) {
        val now = clock.now()
        val tap = TileAct(act, now.toEpochMilliseconds(), value?.json(), zoneMinutes = zoneMinutes(now))
        do {
            val seen = remembered.value
            val turn = runner(tile).act(seen[tile] ?: TileState(), tap) as? TileResult.Ok ?: return
        } while (!remembered.compareAndSet(seen, seen + (tile to turn.value.after)))
    }

    private fun runner(tile: TourTile) = TileRunner(tile.name, resource("tour/${tile.name}.js"), thread = engine)
}
