package app.fresence.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import app.fresence.app
import app.fresence.askTileIntent
import app.fresence.card.scene.sceneOf
import app.fresence.card.scene.taps
import app.fresence.client.runtime.Logger
import app.fresence.model.AppModel
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.FriendTile
import app.fresence.model.scene.TileActed
import app.fresence.model.scene.TileTouched
import app.fresence.model.scene.knob
import app.fresence.ui.settings.HomeTile
import app.fresence.ui.settings.HomeTileDrawing
import app.fresence.ui.settings.HomeTileView
import app.fresence.ui.settings.homeTile
import app.fresence.uikit.attempt
import fresence.content.v1.Tap
import fresence.content.v1.TileArt
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

private val TileParam = ActionParameters.Key<String>("tile")
private val TapParam = ActionParameters.Key<ByteArray>("tap")

// The system gives a broadcast about ten seconds, and both waits happen inside one.
private val TileWait = 6.seconds
private val DrawingWait = 3.seconds

private val order = Mutex()

internal fun tileTap(key: String, tap: Tap): Action =
    actionRunCallback<TileActAction>(actionParametersOf(TileParam to key, TapParam to Tap.ADAPTER.encode(tap)))

class TileActAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val key = parameters[TileParam] ?: return
        val tap = parameters[TapParam]?.let(Tap.ADAPTER::decode) ?: return
        val app = context.app
        val core = app.running?.core ?: return
        val openAsk = { tile: String, asked: Tap -> context.startActivity(askTileIntent(context, tile, asked)) }
        if (HomeTileActs(core.model, core.customTiles, app.log, Clock.System, openAsk).act(key, tap)) app.widgets.showNow()
    }
}

/** Taps on tiles of the home screen, one at a time in the order they were made. */
internal class HomeTileActs(
    private val model: StateFlow<AppModel>,
    private val tiles: CustomTiles,
    private val log: Logger,
    private val clock: Clock,
    private val openAsk: (tile: String, tap: Tap) -> Unit,
) {
    /** True once the tile of the user has a new drawing; a friend's is drawn by the friend's device, at a time of its own. */
    suspend fun act(key: String, tap: Tap): Boolean {
        val tapped = order.withLock { run(key, tap) } ?: return false
        if (!tapped.me) return false
        val drawings = combine(model, tiles.canvases) { model, canvases -> model.tile(key, canvases)?.drawing }
        return withTimeoutOrNull(DrawingWait) { drawings.first { it != tapped.drawing } != null } == true
    }

    private suspend fun run(key: String, tap: Tap): HomeTile? {
        val tile = withTimeoutOrNull(TileWait) { ready(key) }
        val offered = tile?.tappedScenes.orEmpty().mapNotNull(::sceneOf).any { tap in it.taps() }
        if (tile == null || !offered) {
            log.warn("tile_act_refused", "tile" to key)
            return null
        }
        val taken = attempt {
            when {
                !tile.me -> touch(tile, tap)
                tiles.tileAsk(tile.tile, tap.act) != null -> null.also { openAsk(tile.tile, tap) }
                else -> tiles.actOnTile(tile.tile, tap.act, tap.knob, tile.room) is TileActed.Taken
            }
        }
            .onFailure { log.warn("tile_act_failed", "tile" to tile.tile, cause = it) }
            .getOrNull() ?: return null
        if (!taken) log.warn("tile_act_refused", "tile" to tile.tile)
        return tile.takeIf { taken }
    }

    private val HomeTile.tappedScenes get() = (drawing as? HomeTileDrawing.Drawn)?.takeIf { it.takesTaps }?.scenes

    private suspend fun touch(tile: HomeTile, tap: Tap): Boolean =
        tap.friends && tiles.touchTile(FriendTile(tile.room, tile.owner, tile.tile), tap.act, tap.knob) is TileTouched.Taken

    /** A tap may start the process, and the tile and its program come up some time after it. */
    private suspend fun ready(key: String): HomeTile? = combine(model, tiles.view, tiles.canvases) { model, view, canvases ->
        model.tile(key, canvases)?.takeIf { !it.me || view.takesActs(it.tile) }
    }.mapNotNull { it }.firstOrNull()

    private fun AppModel.tile(key: String, canvases: Map<CanvasSlot, TileArt>): HomeTile? = (homeTile(key, clock.now(), canvases) as? HomeTileView.Shown)?.tile
}
