package app.fresence.client.tiles

import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.SystemClock
import app.fresence.model.AccountContent
import app.fresence.model.scene.CustomTiles
import fresence.content.v1.TileState
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import okio.ByteString

/** The custom tiles of one device with no account behind them: programs run and keep their state in memory only. */
fun localTiles(scope: CoroutineScope, device: ByteString, engine: CoroutineDispatcher = TileRunner.engineThread): CustomTiles {
    val env = CoreEnv(scope, CoreDispatchers.Default, SystemClock, Unlogged)
    val account = MutableStateFlow<AccountContent?>(AccountContent())
    val config = MutableStateFlow(Config())
    val live = MutableStateFlow(LiveTiles())
    val edit: suspend ((AccountContent) -> AccountContent) -> Unit = { change -> account.update { change(checkNotNull(it)) } }
    val bench = TileBench(env, account, { config.value.approvedLines(it) }, { device }, edit, engine)

    fun keep(tile: String, state: TileState) = live.update { LiveTiles(it.data, it.states + (tile to state)) }

    return CustomTileFacade(
        env,
        account,
        config,
        { device },
        { setOf(device) },
        hasShell = false,
        bench,
        statuses = MutableStateFlow(emptyMap()),
        awaitedDrawings = flowOf(emptyMap()),
        live,
        readings = { flowOf(emptyMap()) },
        act = { tile, name, value, _ ->
            bench.program(tile)?.let { program ->
                val now = env.clock.now()
                val state = live.value.states[tile] ?: TileState()
                val turned = TileRunner(tile, program.code, program.source, engine)
                    .act(state, TileAct(name, now.toEpochMilliseconds(), value, zoneMinutes = zoneMinutes(now)))
                (turned as? TileResult.Ok)?.let {
                    keep(tile, it.value.after)
                    OwnAct.Turned(it.value)
                }
            }
        },
        undo = { tile, turn -> keep(tile, turn.before) },
        takeBack = { _, _ -> },
        friends = null,
        editAccount = edit,
        editConfig = { change -> config.update { change(it) } },
        engine = engine,
    )
}

private object Unlogged : Logger {
    override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

    override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

    override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

    override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit
}
