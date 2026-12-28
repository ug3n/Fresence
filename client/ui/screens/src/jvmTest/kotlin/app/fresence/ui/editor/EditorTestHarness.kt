@file:OptIn(ExperimentalTestApi::class)

package app.fresence.ui.editor

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.TileGap
import app.fresence.card.geometry.cellSize
import app.fresence.card.tile.LocalShakes
import app.fresence.card.tile.Shakes
import app.fresence.card.tile.TIME_ZONE_ELEMENT
import app.fresence.card.tile.WidgetKind
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountContent
import app.fresence.model.RoomId
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TileSetup
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.builtinSources
import app.fresence.ui.factory.EditorTiles
import app.fresence.ui.factory.FactoryVisit
import app.fresence.ui.factory.MadeTile
import app.fresence.ui.factory.MadeTileSize
import app.fresence.ui.factory.TileDrop
import app.fresence.ui.platform.Platform
import app.fresence.uikit.BackHandler
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.rememberRunner
import fresence.content.v1.Card
import fresence.content.v1.ClockTile
import fresence.content.v1.DeviceKind
import fresence.content.v1.ElementRef
import fresence.local.v1.Command
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlin.test.assertEquals
import kotlin.time.Instant

internal fun ComposeUiTest.assertTheNextCarryLands(agent: SampleAgent, from: GridKind) {
    val to = if (from == GridKind.ROW) GridKind.DETAIL else GridKind.ROW
    val grids = grids(wide = true)
    onRoot().performTouchInput { down(grids.of(from).cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
    mainClock.advanceTimeBy(LONG_PRESS_MS)
    onRoot().performTouchInput { moveTo(grids.of(to).cellCenter(col = 2, row = 0, cols = 1, rows = 1)) }
    mainClock.advanceTimeBy(HOVER_MS)
    onRoot().performTouchInput { up() }
    mainClock.advanceTimeBy(SAVE_MS)
    val saved = agent.layout().withoutIds()
    val (left, landed) = if (from == GridKind.ROW) saved.row to saved.detail else saved.detail to saved.row
    val expected = emptyList<WireWidget>() to listOf(Clock1.at(col = 2, row = 0, cols = 1, rows = 1))
    assertEquals(expected, left to landed, "the drag after it did not carry")
}

internal const val LONG_PRESS_MS = 1_000L

internal const val HOVER_MS = 1_000L
internal const val SAVE_MS = 2_000L
internal const val PHONE_WIDTH = 420
internal const val PHONE_HEIGHT = 680
internal const val SHEET_WINDOW_WIDTH = 880
internal const val WIDE_WINDOW_WIDTH = 1280
internal const val SHEET_WINDOW_HEIGHT = 768
internal const val LEAVE_MS = 100L
internal typealias WireWidget = fresence.content.v1.Widget
internal typealias WirePlace = fresence.content.v1.Place
internal typealias WireLayout = fresence.content.v1.Layout

internal fun WireWidget.at(col: Int, row: Int, cols: Int = 1, rows: Int = 1): WireWidget =
    copy(place = WirePlace(col = col, row = row, cols = cols, rows = rows))

internal fun clockTile(col: Int = 0, row: Int = 0, cols: Int = 1, rows: Int = 1, label: String = ""): WireWidget =
    WireWidget(clock = ClockTile(ref = ElementRef(element = TIME_ZONE_ELEMENT)), label = label).at(col, row, cols, rows)

internal val Clock1 = clockTile()
internal val Clock2 = clockTile(cols = 2, rows = 2)
internal val Squeezed = Clock1.at(col = 2, row = 0)
internal val WallTile = Clock1.at(col = 3, row = 0)
internal const val TALL_HEIGHT = 2400

internal object TestPlatform : BarePlatform()

internal object DesktopSourcesPlatform : BarePlatform(DeviceKind.DEVICE_KIND_DESKTOP.builtinSources())

internal fun app.fresence.model.Agent.layout(): WireLayout = model.value.me!!.content.main_card?.layout ?: WireLayout()

internal fun app.fresence.model.Agent.commands(): List<Command> = model.value.config.commands

internal suspend fun app.fresence.demo.SampleAgent.updateLayout(transform: (WireLayout) -> WireLayout): WireLayout {
    editAccount(null) { content ->
        val card = content.main_card ?: Card()
        content.copy(main_card = card.copy(layout = transform(card.layout ?: WireLayout())))
    }
    return layout()
}

internal suspend fun app.fresence.demo.SampleAgent.setLayout(
    row: List<WireWidget> = emptyList(),
    detail: List<WireWidget> = emptyList(),
    commands: List<Command>? = null,
): WireLayout {
    if (commands != null) setCommands(commands)
    return updateLayout { WireLayout(row = row, detail = detail) }
}

internal suspend fun app.fresence.demo.SampleAgent.setCommands(commands: List<Command>) {
    editConfig { it.copy(commands = commands) }
}

internal fun EditorState.changeDetail(index: Int, change: (WireWidget) -> WireWidget) =
    ui.layout.detail[index].let { submit(EditorEdit.TileChange(GridKind.DETAIL, it.id, change(it))) }

internal fun EditorState.editBy(change: (WireLayout) -> WireLayout) = edit(ui.layout, change(ui.layout))

internal fun EditorSaves.placeOwn(
    scope: EditorScope,
    id: String,
    write: CompletableDeferred<Unit>,
    col: Int,
    row: Int = 0,
    own: String = "mine",
    cols: Int = 2,
): DropPlan? {
    val source = TILE_PREFIX + own
    val addition = Addition(WidgetKind.SCENE, source, null, open = false)
    val variant = TileVariant(null, GridSize(cols, 1), source)
    val made = MadeTile(own, TileLook(own, 1, MadeTileSize, state = null, setup = TileSetup()), drawings = emptyMap())
    return place(scope, addition, variant, TileDrop(GridKind.DETAIL, col, row, id), made) { write.await() }
}

internal class HeldAgent(private val inner: app.fresence.model.Agent) : app.fresence.model.Agent by inner {
    var offline = false
        set(value) {
            field = value
            publish()
        }
    var synced = true
    private var pendingAccount = false
    private val shown = MutableStateFlow(inner.model.value)
    override val model = shown

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).launch {
            inner.model.collect { publish() }
        }
    }

    private val waiting = ArrayDeque<CompletableDeferred<Unit>>()
    private var holding = false
    var started = 0
        private set
    var landed = 0
        private set
    var open = 0
        private set
    var mostOpen = 0
        private set
    val written = mutableListOf<AccountContent>()
    private val waitingConfig = ArrayDeque<CompletableDeferred<Unit>>()
    private var holdingConfig = false
    var configStarted = 0
        private set
    var configLanded = 0
        private set

    fun hold() {
        holding = true
    }

    fun holdConfig() {
        holdingConfig = true
    }

    fun failConfig(error: Throwable) {
        holdingConfig = false
        val gates = waitingConfig.toList()
        waitingConfig.clear()
        gates.forEach { it.completeExceptionally(error) }
    }

    fun releaseConfig() {
        holdingConfig = false
        val gates = waitingConfig.toList()
        waitingConfig.clear()
        gates.forEach { it.complete(Unit) }
    }

    fun release() {
        holding = false
        val gates = waiting.toList()
        waiting.clear()
        gates.forEach { it.complete(Unit) }
    }

    override suspend fun editConfig(edit: (fresence.local.v1.Config) -> fresence.local.v1.Config) {
        configStarted++
        inner.editConfig(edit)
        if (holdingConfig) {
            val gate = CompletableDeferred<Unit>()
            waitingConfig += gate
            gate.await()
        }
        configLanded++
    }

    fun failHeld(error: Throwable) {
        holding = false
        val gates = waiting.toList()
        waiting.clear()
        gates.forEach { it.completeExceptionally(error) }
    }

    override suspend fun editAccount(basedOn: AccountContent?, edit: (AccountContent) -> AccountContent) {
        started++
        if (offline && !synced) throw app.fresence.model.ClientError.Offline
        open++
        mostOpen = maxOf(mostOpen, open)
        try {
            if (holding) {
                val gate = CompletableDeferred<Unit>()
                waiting += gate
                gate.await()
            }
            inner.editAccount(basedOn, edit)
            pendingAccount = offline
            publish()
            landed++
            written += inner.model.value.me!!.content
        } finally {
            open--
        }
    }

    private fun publish() {
        if (!offline) pendingAccount = false
        shown.value = inner.model.value.copy(
            pending = if (pendingAccount) {
                listOf(
                    app.fresence.model.PendingWrite(
                        app.fresence.model.PendingKind.Account,
                        app.fresence.model.PendingTarget.Account,
                        app.fresence.model.PendingState.Waiting,
                    ),
                )
            } else {
                emptyList()
            },
        )
    }
}

private class AgentWithTiles(agent: app.fresence.model.Agent, override val customTiles: CustomTiles) : app.fresence.model.Agent by agent

internal fun ComposeUiTest.showEditor(
    agent: app.fresence.model.Agent,
    platform: Platform = TestPlatform,
    marks: FrameMarks = FrameMarks.None,
    back: TestBack? = null,
    onPageBack: () -> Unit = {},
    onBrowsed: () -> Unit = {},
    pressFocus: Boolean = true,
    customTiles: CustomTiles? = null,
    layoutClass: () -> app.fresence.ui.platform.LayoutClass = { app.fresence.ui.platform.LayoutClass.PHONE },
    haptics: app.fresence.uikit.Haptics? = null,
) {
    setContent {
        if (back != null) {
            val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher.addInput(back)
                onDispose { dispatcher.removeInput(back) }
            }
            BackHandler(onBack = onPageBack)
        }
        val scope = rememberCoroutineScope()
        val runner = rememberRunner(scope)
        val saves = remember { closing(EditorSaves(agent)) }
        val account = remember { customTiles?.let { AgentWithTiles(agent, it) } ?: agent }
        val state = remember { closing(EditorState(account, platform.builtinSources, null, saves)) }
        val tiles = remember { customTiles?.let { EditorTiles.OnPage(state.cardTiles) {} } }
        TileTime(
            Instant.parse("2026-09-30T09:00:00Z"),
            LocalRunner provides runner,
            LocalFrameMarks provides marks,
            LocalShakes provides Shakes(emptyFlow(), byTouch = true),
            app.fresence.uikit.LocalHaptics provides haptics,
        ) {
            var open by remember { mutableStateOf(true) }
            MaterialTheme {
                if (open) {
                    androidx.compose.foundation.layout.Column(
                        if (pressFocus) {
                            androidx.compose.ui.Modifier
                        } else {
                            androidx.compose.ui.Modifier.focusProperties { onEnter = { cancelFocusChange() } }.focusGroup()
                        },
                    ) {
                        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.height(48.dp)) {
                            androidx.compose.material3.IconButton(onClick = {
                                state.close()
                                open = false
                            }) { app.fresence.uikit.Symbol("arrow_back", contentDescription = "Back") }
                        }
                        var browsing by remember { mutableStateOf(false) }
                        val ui = state.ui
                        Editor(
                            card = ui.card(ui.layout),
                            env = EditorEnv(platform = platform, tiles = tiles),
                            frame = EditorFrame(onPacks = null, quick = null, undo = state.undoOffer),
                            browsing = browsing,
                            onBrowsing = {
                                if (it) onBrowsed()
                                browsing = it
                            },
                            onEdit = state::submit,
                            layoutClass = layoutClass(),
                        )
                    }
                }
                NoticeHost(runner.notices)
            }
        }
    }
    mainClock.advanceTimeBy(HOVER_MS)
}

internal fun ComposeUiTest.showCardEditor(
    agent: app.fresence.model.Agent,
    platform: Platform = TestPlatform,
    layoutClass: app.fresence.ui.platform.LayoutClass = app.fresence.ui.platform.LayoutClass.PHONE,
    startBrowsing: Boolean = false,
    start: RoomId? = null,
    openOn: String? = null,
    onState: (EditorState) -> Unit = {},
    onFactory: ((FactoryVisit) -> Unit)? = null,
    ask: app.fresence.ui.factory.AskState? = null,
    sets: (EditorState) -> app.fresence.ui.editor.sets.PanelSets? = { null },
    open: () -> Boolean = { true },
    around: @Composable (@Composable () -> Unit) -> Unit = { it() },
) {
    val editor: @Composable () -> Unit = {
        val scope = rememberCoroutineScope()
        val runner = rememberRunner(scope)
        val state = remember { closing(EditorState(agent, platform.builtinSources, start, tile = openOn)).also(onState) }
        val panelSets = remember { sets(state) }
        TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
            MaterialTheme {
                if (open()) {
                    CardEditor(
                        state,
                        platform,
                        onBack = {},
                        startBrowsing = startBrowsing,
                        layoutClass = layoutClass,
                        onFactory = onFactory,
                        ask = ask,
                        sets = panelSets,
                    )
                }
                NoticeHost(runner.notices)
            }
        }
    }
    setContent { around(editor) }
    mainClock.advanceTimeBy(HOVER_MS)
}

internal fun ComposeUiTest.drag(from: Offset, to: (Grids) -> Offset) {
    onRoot().performTouchInput { down(from) }
    mainClock.advanceTimeBy(LONG_PRESS_MS)
    onRoot().performTouchInput { moveTo(to(grids())) }
    mainClock.advanceTimeBy(HOVER_MS)
    onRoot().performTouchInput { up() }
}

private fun ComposeUiTest.gridOnScreen(kind: GridKind): Grid {
    val at = onNodeWithTag("$GRID_TAG:$kind").fetchSemanticsNode().boundsInRoot
    return with(density) {
        val cell = cellSize(at.width.toDp())
        Grid(at.topLeft, (cell + TileGap).toPx(), cell.toPx())
    }
}

internal fun ComposeUiTest.grids(wide: Boolean = false): Grids {
    if (wide) return Grids(row = gridOnScreen(GridKind.ROW), detail = gridOnScreen(GridKind.DETAIL))
    val root = onRoot().fetchSemanticsNode().boundsInRoot
    val editor = with(density) { root.width.toDp() }.coerceAtMost(640.dp)
    val cell = cellSize(editor - 32.dp)
    return with(density) {
        val left = (root.width - editor.toPx()) / 2 + 16.dp.toPx()
        val rowTop = 48.dp.toPx() + 8.dp.toPx()
        val step = (cell + TileGap).toPx()
        Grids(
            row = Grid(Offset(left, rowTop), step, cell.toPx()),
            detail = Grid(Offset(left, rowTop + (cell + 24.dp).toPx()), step, cell.toPx()),
        )
    }
}

internal class Grid(val topLeft: Offset, val step: Float, val cell: Float) {
    fun cellCenter(col: Int, row: Int, cols: Int, rows: Int) =
        topLeft + Offset(step * col + (step * (cols - 1) + cell) / 2, step * row + (step * (rows - 1) + cell) / 2)
}

internal class Grids(val row: Grid, val detail: Grid) {
    fun of(kind: GridKind) = if (kind == GridKind.ROW) row else detail
}

internal fun SampleAgent.rowNow(): List<WireWidget> = layout().withoutIds().row
