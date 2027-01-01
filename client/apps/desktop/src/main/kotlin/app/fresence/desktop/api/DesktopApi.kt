package app.fresence.desktop.api

import app.fresence.client.Core
import app.fresence.client.pushed.PushReply
import app.fresence.client.pushed.PushedValue
import app.fresence.client.runtime.Logger
import app.fresence.desktop.APP_DIR
import app.fresence.desktop.appIsDark
import app.fresence.desktop.doctor.DoctorReport
import app.fresence.model.AppModel
import app.fresence.model.RoomId
import app.fresence.model.SessionState
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TileActed
import app.fresence.protocol.ApiErrorCode
import fresence.content.v1.TileArt
import fresence.content.v1.Value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlin.time.Duration

internal suspend fun serveDesktopApi(core: Core, version: String, scope: CoroutineScope, log: Logger, onOn: () -> Unit) {
    val pushed = object : PushedPort {
        override suspend fun set(name: String, value: Value, lifetime: Duration): PushReply = core.pushed.set(name, value, lifetime)

        override suspend fun clear(name: String) = core.pushed.clear(name)

        override fun live(): List<PushedValue> = core.pushed.live()

        override fun reach(name: String): PushReply = core.pushed.reach(name)
    }
    val tiles = object : TilePort {
        override val view = core.customTiles.view
        override val canvases = core.customTiles.canvases

        override suspend fun act(tile: String, act: String, value: KnobValue?, room: RoomId): Boolean =
            core.customTiles.actOnTile(tile, act, value, room) is TileActed.Taken
    }
    serveLocalApi(
        switch = core.model.map { it.config.local_api },
        path = { apiSocketPath(APP_DIR) },
        requests = ApiRequests(core.model, pushed, tiles, version, log, scope, covers = covers(scope, log), pictures = pictures(scope, log), doctor = {
            DoctorReport().of(core.model.value.me?.content?.hide)
        }),
        log = log,
        onOn = onOn,
        dropped = { core.model.value.accountDropped() },
    )
}

// The app closes this core to build the next one, which starts with the API off.
internal fun AppModel.accountDropped(): Boolean = session is SessionState.Gone || serverMoved

// Serves the demo's cards so a shell widget can be run against them; the demo takes no values and no taps.
internal suspend fun serveDemoApi(model: StateFlow<AppModel>, version: String, log: Logger) = coroutineScope {
    val pushed = object : PushedPort {
        override suspend fun set(name: String, value: Value, lifetime: Duration): PushReply = refuseInDemo()

        override suspend fun clear(name: String): Unit = refuseInDemo()

        override fun live(): List<PushedValue> = emptyList()

        override fun reach(name: String): PushReply = refuseInDemo()
    }
    val tiles = object : TilePort {
        override val view = MutableStateFlow(CustomTilesView())
        override val canvases = MutableStateFlow(emptyMap<CanvasSlot, TileArt>())

        override suspend fun act(tile: String, act: String, value: KnobValue?, room: RoomId) = false
    }
    serveLocalApi(
        switch = flowOf(true),
        path = { apiSocketPath(APP_DIR) },
        requests = ApiRequests(model, pushed, tiles, version, log, this, covers = covers(this, log), pictures = pictures(this, log)),
        log = log,
    )
}

private fun covers(scope: CoroutineScope, log: Logger) = CoverStore({ apiSocketPath(APP_DIR)?.resolveSibling("covers") }, scope, log)

private fun pictures(scope: CoroutineScope, log: Logger) = PictureStore({ apiSocketPath(APP_DIR)?.resolveSibling("pictures") }, scope, log, dark = ::appIsDark)

private fun refuseInDemo(): Nothing = refuse(ApiErrorCode.INTERNAL, "the demo takes no values")
