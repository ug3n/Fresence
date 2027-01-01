package app.fresence.desktop.api

import app.fresence.client.runtime.Logger
import app.fresence.model.AppModel
import app.fresence.model.RoomId
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.KnobValue
import app.fresence.protocol.ApiErrorCode
import app.fresence.protocol.ApiScene
import app.fresence.protocol.ApiSceneNode
import app.fresence.protocol.ApiTap
import app.fresence.uikit.attempt
import fresence.content.v1.TileArt
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock

internal interface TilePort {
    val view: StateFlow<CustomTilesView>

    val canvases: StateFlow<Map<CanvasSlot, TileArt>>

    /** False when the app did not take the tap. */
    suspend fun act(tile: String, act: String, value: KnobValue?, room: RoomId): Boolean
}

internal class ApiActs(
    private val model: StateFlow<AppModel>,
    private val tiles: TilePort,
    private val scenes: ApiScenes,
    private val log: Logger,
    private val clock: Clock,
) {
    private val order = ConcurrentHashMap<String, Mutex>()

    suspend fun run(room: String, id: String, act: String, value: KnobValue?): OwnTile {
        val tile = shown(room, id).tile
        return order.getOrPut(tile) { Mutex() }.withLock {
            // Read again: an act that ran while this one waited may have changed the scene.
            val own = shown(room, id)
            val offered = own.scene?.taps().orEmpty().any { it.offers(act, value) }
            if (!offered || !tiles.view.value.takesActs(own.tile) || !took(own, act, value)) {
                refuse(ApiErrorCode.ACT_REFUSED, "the tile does not take this act")
            }
            own
        }
    }

    private fun shown(room: String, id: String): OwnTile = ownTile(model.value, clock.now(), room, id, scenes)
        ?: refuse(ApiErrorCode.UNKNOWN_TILE, "your card in this room has no custom tile with this id")

    private suspend fun took(own: OwnTile, act: String, value: KnobValue?): Boolean = attempt { tiles.act(own.tile, act, value, own.room) }
        .getOrElse {
            log.warn("local_api_act_failed", "tile" to own.tile, cause = it)
            refuse(ApiErrorCode.INTERNAL, "the app could not do that")
        }
}

private fun ApiTap.offers(act: String, value: KnobValue?) = this.act == act && value == (number?.let(KnobValue::Amount) ?: text?.let(KnobValue::Word))

private fun ApiScene.taps(): List<ApiTap> = listOfNotNull(tap) + nodes.taps() + back?.nodes.orEmpty().taps()

private fun List<ApiSceneNode>.taps(): List<ApiTap> = flatMap { node ->
    listOfNotNull(node.tap) + listOfNotNull(node.clip).taps() + node.group?.children.orEmpty().taps()
}
