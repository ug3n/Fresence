package app.fresence.demo.tiles

import app.fresence.model.RoomId
import app.fresence.model.TileRebinding
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TILE_SIZES
import app.fresence.model.scene.TileActed
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TilePasted
import app.fresence.model.scene.TilePreview
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileTour
import app.fresence.model.scene.TileUndo
import app.fresence.model.scene.sceneElement
import app.fresence.ui.onboarding.sample.wire
import fresence.content.v1.AllowedHost
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.FieldValue
import fresence.content.v1.SceneDrawing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** The ready tiles of the demo, except that the task is the engine's and a pasted program belongs to it from then on. */
internal class EngineTiles(
    private val samples: CustomTiles,
    private val engine: CustomTiles,
    private val scope: CoroutineScope,
    private val clock: Clock,
    private val keepTile: (tile: String, name: String?) -> Unit,
    private val showTile: (tile: String, element: Element?) -> Unit,
) : CustomTiles by samples {
    override val tour: TileTour? get() = engine.tour

    private val pasted = MutableStateFlow(emptySet<String>())
    private val onCard = mutableMapOf<String, Job>()

    override val view: StateFlow<CustomTilesView> = combine(samples.view, engine.view, pasted) { ready, real, pasted ->
        val tiles = (ready.tiles.filter { it.id !in pasted } + real.tiles.filter { it.id in pasted }).sortedBy { it.id }
        CustomTilesView(tiles, ready.agent, unnamed = ready.unnamed)
    }.stateIn(scope, SharingStarted.Eagerly, samples.view.value)

    private fun of(tile: String) = if (tile in pasted.value) engine else samples

    override suspend fun tileTask(tile: String, text: String): String = engine.tileTask(tile, text)

    override suspend fun pasteTile(tile: String, answer: String): TilePasted = engine.pasteTile(tile, answer).also { put ->
        if (put is TilePasted.Added) pasted.update { it + tile }
    }

    override fun tilePreview(looks: Flow<TileLook>): Flow<TilePreview> = routed(looks) { tilePreview(it) }

    override fun tilePreviews(looks: Flow<TileLook>): Flow<Map<TileSize, TilePreview>> = routed(looks) { tilePreviews(it) }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> routed(looks: Flow<TileLook>, draw: CustomTiles.(Flow<TileLook>) -> Flow<T>): Flow<T> =
        combine(looks, pasted) { look, pasted -> look.tile in pasted }
            .distinctUntilChanged()
            .flatMapLatest { own -> (if (own) engine else samples).draw(looks) }

    override suspend fun tileRef(look: TileLook): ElementRef = of(look.tile).tileRef(look)

    override suspend fun lookOf(look: TileLook): String? = of(look.tile).lookOf(look)

    override suspend fun programName(look: TileLook): String? = of(look.tile).programName(look)

    override suspend fun placeTile(look: TileLook, approvedLines: List<String>): ElementRef {
        if (look.tile !in pasted.value) return samples.placeTile(look, approvedLines)
        val ref = engine.placeTile(look, approvedLines)
        val name = engine.view.value.tiles.firstOrNull { it.id == look.tile }?.name.orEmpty()
        keepTile(look.tile, name)
        keepDrawing(look)
        return ref
    }

    override fun rebinding(tile: String): TileRebinding? = of(tile).rebinding(tile)

    override suspend fun setTileSetting(tile: String, name: String, value: FieldValue?) = of(tile).setTileSetting(tile, name, value)

    override suspend fun setTileTapAdds(tile: String, amount: Double?) = of(tile).setTileTapAdds(tile, amount)

    override suspend fun setTileDayStart(tile: String, minutes: Int) = of(tile).setTileDayStart(tile, minutes)

    override suspend fun allowTileHosts(tile: String, hosts: List<AllowedHost>) = of(tile).allowTileHosts(tile, hosts)

    override suspend fun tuneTile(look: TileLook) {
        of(look.tile).tuneTile(look)
        if (look.tile in onCard) keepDrawing(look)
    }

    /** Redraws the card after every tap and undo, the way the runtime of a signed-in device does. */
    private fun keepDrawing(look: TileLook) {
        onCard.remove(look.tile)?.cancel()
        onCard[look.tile] = scope.launch {
            engine.tilePreviews(flowOf(look)).collect { previews ->
                val at = wire(clock.now())
                val drawings = TILE_SIZES.mapNotNull { size ->
                    previews[size]?.scene?.let { SceneDrawing(cols = size.cols, rows = size.rows, scene = it, observed_at = at) }
                }
                showTile(look.tile, sceneElement(look.tile, drawings))
            }
        }
    }

    override suspend fun approveTileLine(tile: String, line: String) = of(tile).approveTileLine(tile, line)

    override suspend fun removeCustomTile(tile: String) {
        onCard.remove(tile)?.cancel()
        if (tile in pasted.value) {
            engine.removeCustomTile(tile)
            keepTile(tile, null)
            showTile(tile, null)
        }
        samples.removeCustomTile(tile)
        pasted.update { it - tile }
    }

    override suspend fun actOnTile(tile: String, act: String, value: KnobValue?, room: RoomId?): TileActed? = of(tile).actOnTile(tile, act, value, room)

    override fun undoTile(undo: TileUndo) = of(undo.tile).undoTile(undo)
}
