@file:OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)

package app.fresence.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.elements
import app.fresence.card.tile.tile
import app.fresence.card.tile.views
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AppModel
import app.fresence.model.RoomId
import app.fresence.model.WidgetView
import app.fresence.ui.layer.OverlayHost
import app.fresence.ui.layer.OverlayLayer
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.InstalledApp
import app.fresence.ui.rooms.ROOM_PAGE_BAR_TITLE_TAG
import app.fresence.ui.rooms.ROOM_PAGE_INVITE_TAG
import app.fresence.ui.rooms.RoomPageContent
import app.fresence.ui.rooms.RoomPageState
import app.fresence.ui.settings.AppPicker
import app.fresence.ui.settings.HIDE_SELECT_ALL_TAG
import app.fresence.uikit.FrameTrace
import app.fresence.uikit.NOTICE_TAG
import app.fresence.uikit.Notice
import app.fresence.uikit.NoticeResult
import app.fresence.uikit.Notices
import app.fresence.uikit.now
import app.fresence.uikit.traceFrames
import fresence.content.v1.Form
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlin.test.fail
import kotlin.time.Instant
import fresence.content.v1.Color as ColorRole

internal sealed interface WatchedRegion {
    data class Tagged(val tag: String) : WatchedRegion
    data object Window : WatchedRegion
}

internal enum class StateKind { OVERLAY, PAGE, TILE }

internal class SceneControls(val test: ComposeUiTest, model: (Instant) -> AppModel) {
    val clock = DemoClock()
    val agent = SampleAgent(clock, model(clock.now()))
    val roomOpens = MutableSharedFlow<RoomId>(extraBufferCapacity = 1)
    val platform = object : BarePlatform() {}
    lateinit var notices: Notices
    lateinit var scope: CoroutineScope
    var open by mutableStateOf(false)
    var sheetClosing by mutableStateOf(false)
    var alive by mutableStateOf(true)
    var registry by mutableStateOf(SaveableStateRegistry(null) { true })
    var tiles by mutableStateOf(emptyList<WidgetView>())
    var invitable by mutableStateOf(true)
}

internal class StateChange(
    val name: String,
    val kind: StateKind,
    val region: WatchedRegion,
    val layer: OverlayLayer? = null,
    val model: (Instant) -> AppModel = ::sampleModel,
    val live: Boolean = false,
    val window: Size = Size(PHONE_WIDTH, PHONE_HEIGHT),
    val scene: @Composable SceneControls.() -> Unit,
    val prepare: SceneControls.() -> Unit = {},
    val survivesRecreation: (ComposeUiTest.() -> Unit)? = null,
    val change: SceneControls.() -> Unit,
)

private fun notice() = Notice("Copied", window = null)

private fun overlayScene(layer: OverlayLayer): @Composable SceneControls.() -> Unit = {
    WithRunner { runnerNotices, runnerScope ->
        notices = runnerNotices
        scope = runnerScope
        OverlayHost(overlayScene(layer, runnerNotices, { open }, { sheetClosing })) { Box(Modifier.fillMaxSize()) }
    }
}

private fun overlayChange(name: String, layer: OverlayLayer, prepare: SceneControls.() -> Unit = {}, change: SceneControls.() -> Unit) = StateChange(
    name,
    StateKind.OVERLAY,
    if (layer == OverlayLayer.NOTICE) WatchedRegion.Tagged(NOTICE_TAG) else WatchedRegion.Window,
    layer,
    scene = overlayScene(layer),
    prepare = prepare,
    change = change,
)

internal val SheetRemovedAtOnce =
    overlayChange("sheet removed from composition at once", OverlayLayer.SHEET, prepare = { open = true }) { open = false }

private val shellScene: @Composable SceneControls.() -> Unit = {
    scope = rememberCoroutineScope()
    val state = remember { AppState(agent, "test", scope) {} }
    TestShell(state, platform, scope, computer = false, clock = clock, roomOpens = roomOpens)
}

private fun SceneControls.openSettings() = test.onNodeWithContentDescription("Settings").performClick()

private fun SceneControls.openRoom(index: Int) {
    val rooms = agent.model.value.rooms
    roomOpens.tryEmit(rooms[index.coerceAtMost(rooms.lastIndex)].id)
}

private fun pageChange(
    name: String,
    model: (Instant) -> AppModel = ::sampleModel,
    prepare: SceneControls.() -> Unit = {},
    survivesRecreation: (ComposeUiTest.() -> Unit)? = null,
    change: SceneControls.() -> Unit,
) = StateChange(
    name,
    StateKind.PAGE,
    WatchedRegion.Window,
    model = model,
    live = true,
    scene = shellScene,
    prepare = prepare,
    survivesRecreation = survivesRecreation,
    change = change,
)

private val roomPageScene: @Composable SceneControls.() -> Unit = {
    val state = remember { closing(RoomPageState(agent, Sample.friends, clock)) }
    val ui by state.uiState.collectAsState()
    val shown = ui.copy(page = ui.page?.copy(canInvite = invitable))
    WithRunner { _, _ ->
        TileTime(clock.now()) { RoomPageContent(shown, state, platform, onBack = {}, raised = false, connection = null, owner = state) }
    }
}

private fun roomPageChange(name: String, tag: String, prepare: SceneControls.() -> Unit = {}, change: SceneControls.() -> Unit) = StateChange(
    name,
    StateKind.PAGE,
    WatchedRegion.Tagged(tag),
    live = true,
    window = Size(PHONE_WIDTH, ROOM_PAGE_HEIGHT),
    scene = roomPageScene,
    prepare = prepare,
    change = change,
)

private val pickerApps = listOf("Slack", "Spotify", "Telegram").map { InstalledApp(it.lowercase(), it, null) }

private val hidePickerScene: @Composable SceneControls.() -> Unit = {
    WithRunner { _, _ -> Box(Modifier.fillMaxSize()) { AppPicker(pickerApps, emptySet(), null, {}, { _, _ -> }) } }
}

private fun hidePickerChange(name: String, prepare: SceneControls.() -> Unit = {}, change: SceneControls.() -> Unit) = StateChange(
    name,
    StateKind.PAGE,
    WatchedRegion.Tagged(HIDE_SELECT_ALL_TAG),
    live = true,
    scene = hidePickerScene,
    prepare = prepare,
    change = change,
)

private fun SceneControls.searchApps(text: String) = test.onNode(hasSetTextAction()).performTextReplacement(text)

private fun SceneControls.scrollRoomPage() = test.onAllNodes(hasScrollAction()).onFirst().performScrollToIndex(1)

private val tileNow = Instant.parse("2026-10-03T12:00:00Z")
private val tileLabels = listOf("a" to "Alpha", "b" to "Beta", "c" to "Gamma")

private val tileScene: @Composable SceneControls.() -> Unit = {
    TileTime(tileNow) {
        MaterialTheme { Box(Modifier.fillMaxSize()) { CardGrid(tiles, GridKind.DETAIL, null, null, Modifier.width(TILE_GRID_WIDTH.dp)) } }
    }
}

private fun gridOf(count: Int, edited: Boolean = false): List<WidgetView> {
    val shown = tileLabels.take(count)
    val widgets = shown.mapIndexed { i, (id, _) ->
        val color = if (edited && id == "b") ColorRole.COLOR_TERTIARY else ColorRole.COLOR_PRIMARY
        tile(WidgetKind.MEASURE, Place(col = i % 2 * 2, row = i / 2, cols = 2, rows = 1), form = Form.FORM_TEXT, source = id, color = color)
    }
    return widgets.views(elements { shown.forEach { (id, label) -> text(id, if (edited && id == "b") "$label edited" else label) } })
}

private fun tileChange(name: String, before: List<WidgetView>, after: List<WidgetView>) = StateChange(
    name,
    StateKind.TILE,
    WatchedRegion.Window,
    window = Size(TILE_GRID_WIDTH, TILE_GRID_HEIGHT),
    scene = tileScene,
    prepare = { tiles = before },
    change = { tiles = after },
)

private fun withoutRooms(now: Instant) = sampleModel(now).copy(rooms = emptyList())

internal val StateChanges = listOf(
    overlayChange("notice appears", OverlayLayer.NOTICE) { scope.launch { notices.show(notice()) } },
    overlayChange(
        "notice leaves",
        OverlayLayer.NOTICE,
        prepare = { scope.launch { notices.show(notice()) } },
    ) { notices.shown?.let { notices.close(it, NoticeResult.DISMISSED) } },
    overlayChange("dialog opens", OverlayLayer.DIALOG) { open = true },
    overlayChange("dialog closes", OverlayLayer.DIALOG, prepare = { open = true }) { open = false },
    overlayChange("sheet opens", OverlayLayer.SHEET) { open = true },
    overlayChange("sheet closes", OverlayLayer.SHEET, prepare = { open = true }) { sheetClosing = true },
    overlayChange("report layer opens", OverlayLayer.REPORT) { open = true },
    overlayChange("report layer closes", OverlayLayer.REPORT, prepare = { open = true }) { sheetClosing = true },
    pageChange("room switch", prepare = { openRoom(Int.MAX_VALUE) }) { openRoom(0) },
    pageChange("settings pane opens", survivesRecreation = { onNodeWithText("About Fresence").assertExists() }) { openSettings() },
    pageChange(
        "settings pane closes",
        prepare = { openSettings() },
        survivesRecreation = { onNodeWithText("About Fresence").assertDoesNotExist() },
    ) { test.onNodeWithContentDescription("Back").performClick() },
    pageChange("rooms home empty to filled", model = ::withoutRooms) { scope.launch { agent.createRoom("Friends") } },
    roomPageChange("room page title appears on scroll", ROOM_PAGE_BAR_TITLE_TAG) { scrollRoomPage() },
    roomPageChange("room page title leaves on scroll", ROOM_PAGE_BAR_TITLE_TAG, prepare = { scrollRoomPage() }) {
        test.onAllNodes(hasScrollAction()).onFirst().performScrollToIndex(0)
    },
    roomPageChange("room page invite button appears", ROOM_PAGE_INVITE_TAG, prepare = { invitable = false }) { invitable = true },
    roomPageChange("room page invite button leaves", ROOM_PAGE_INVITE_TAG) { invitable = false },
    hidePickerChange("app picker select all appears", prepare = { searchApps("zzzz") }) { searchApps("") },
    hidePickerChange("app picker select all leaves") { searchApps("zzzz") },
    tileChange("tile added", gridOf(2), gridOf(3)),
    tileChange("tile removed", gridOf(3), gridOf(2)),
    tileChange("tile edited", gridOf(2), gridOf(2, edited = true)),
)

internal val NoPopOptOuts: Map<String, String> = mapOf(
    "app picker select all leaves" to
        "2026-12-16: the button fades over 7 frames, but the picker's content shifts 2 px in the frame the list empties " +
        "and that shift is most of the ink in the button's region",
    "rooms home empty to filled" to
        "2026-12-15: the first own room arrives through ownRoomArrives, a one-frame swap by design " +
        "so the own card does not shrink",
)

private const val PHONE_WIDTH = 360f
private const val PHONE_HEIGHT = 640f
private const val TILE_GRID_WIDTH = 336f
private const val TILE_GRID_HEIGHT = 180f
private const val ROOM_PAGE_HEIGHT = 400f
private const val CHANGE_FRAMES = 45
private const val PREPARE_MS = 700L

private fun ComposeUiTest.showScene(change: StateChange): SceneControls = run {
    val controls = SceneControls(this, change.model)
    setContent {
        CompositionLocalProvider(LocalSystemTheme provides SystemTheme.Light, LocalSaveableStateRegistry provides controls.registry) {
            if (controls.alive) with(change) { controls.scene() }
        }
    }
    waitForIdle()
    if (change.live) {
        change.prepare(controls)
        waitForIdle()
        mainClock.autoAdvance = false
    } else {
        mainClock.autoAdvance = false
        change.prepare(controls)
    }
    mainClock.advanceTimeBy(PREPARE_MS)
    controls
}

internal fun ComposeUiTest.runStateChange(change: StateChange) {
    val controls = showScene(change)
    val optOut = NoPopOptOuts[change.name]
    val tags = (change.region as? WatchedRegion.Tagged)?.let { listOf(it.tag) }.orEmpty()
    val problem = runCatching {
        traceFrames(CHANGE_FRAMES, pixels = true, tags = tags) { frame -> if (frame == 0) change.change(controls) }.assertNoPopOn(change)
    }.exceptionOrNull()
    when {
        optOut == null && problem != null -> throw problem
        optOut != null && problem == null ->
            fail("\"${change.name}\" is opted out of assertNoPop (\"$optOut\") but does not pop: remove the opt-out")
    }
}

internal fun ComposeUiTest.runRecreation(change: StateChange) {
    val check = checkNotNull(change.survivesRecreation) { "\"${change.name}\" declares no end state to check after recreation" }
    val controls = showScene(change)
    change.change(controls)
    mainClock.advanceTimeBy(PREPARE_MS)
    mainClock.autoAdvance = true
    waitForIdle()
    runOnIdle {
        controls.registry = SaveableStateRegistry(controls.registry.performSave()) { true }
        controls.alive = false
    }
    waitForIdle()
    controls.alive = true
    waitForIdle()
    check()
}

private fun FrameTrace.regionOf(change: StateChange): Rect = when (val region = change.region) {
    is WatchedRegion.Tagged -> regionOf(region.tag)
    WatchedRegion.Window -> Rect(0f, 0f, size.first.toFloat(), size.second.toFloat())
}

private fun FrameTrace.assertNoPopOn(change: StateChange) = when (val region = change.region) {
    is WatchedRegion.Tagged -> assertNoPop(region.tag)
    WatchedRegion.Window -> assertNoPop(change.name, regionOf(change))
}
