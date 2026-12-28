package app.fresence.ui.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import app.fresence.card.media.VIEWER_HEADER
import app.fresence.card.sky.CloudSprites
import app.fresence.card.sky.LocalCloudSprites
import app.fresence.card.tile.PhoneWindow
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.Connection
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.ui.connection.CONNECTION_ICON_TAG
import app.fresence.ui.connection.Stage
import app.fresence.ui.connection.TroubleGrace
import app.fresence.ui.editor.GRID_TILE_TAG
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.platform.Platform
import app.fresence.ui.rooms.FRESH_PILL_TAG
import app.fresence.uikit.Recompositions
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val SETTLE_MS = 1_500L
private const val IDLE_MS = 3_000L
private val FILES_LIMIT = 10.seconds
private const val FRAME_MS = 16L
private const val MOVES = 10
private const val HOME_IDLE = 12
private const val HOME_OBSERVERS = 49
private const val SWITCH_WITH_TILES_WHEEL = 943
private const val SWITCH_WITH_TILES_OPEN = 794
private const val FRAMES_TO_BUILD_THE_TOUCHED_DETAIL = 20
private const val FINGER_WITH_TILES_SCROLL = 4
private const val FINGER_WITH_TILES_PULL = 13
private const val ROOM_PAGE_OPEN = 1220
private const val SETTINGS_OPEN = 490
private const val SETTINGS_PANE_OPEN = 289
private const val CONNECTION_OPEN = 207
private const val CONNECTION_CHANGE = 87
private const val CARD_OPEN = 380
private const val CARD_IDLE = 12
private const val CARD_FINGER = 77
private const val FRIEND_BATTERY = 135
private const val HIDDEN_ROOM_BATTERY = 9
private const val POST_SEEN = 134
private const val STRANGE_POST_SEEN = 7
private const val PILL_POST_OPEN = 700
private const val PILL_POST_PASSES = 63
private const val POST_SWIPE = 1420
private const val POST_CLOSE = 450
private const val POST_CLOSE_PASSES = 65
private const val EDITOR_OPEN = 1210
private const val EDITOR_IDLE = 0
private const val EDITOR_FINGER = 5
private const val EDITOR_MOVES = 12
private const val MOVE_FRAMES = 40
private const val MOUNT_FRAMES = 12
private const val EDITOR_MOUNT_FRAMES = 8
private const val UNDER_WAY_FRAMES = 6
private const val CARRIED_NODES = 40

private object PostingPlatform : BarePlatform() {
    override val photoSources = object : PhotoSources {
        override val sources = listOf(PhotoSource.FILE)

        override suspend fun pick(source: PhotoSource): String? = null
    }
}

@OptIn(ExperimentalTestApi::class)
class RecompositionBudgetTest : MainClockTest() {
    private val roomOpens = MutableSharedFlow<RoomId>(extraBufferCapacity = 1)
    private val editRequests = Channel<Unit>(Channel.CONFLATED)
    private val counts = Recompositions()
    private val sprites = CloudSprites(inline = true)

    private fun runBare(block: ComposeUiTest.() -> Unit) = runSkikoOnMainClock { block() }

    private fun ComposeUiTest.shell(agent: Agent, platform: Platform = BarePlatform()) {
        val clock = DemoClock()
        mainClock.autoAdvance = false
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            counts.Observe()
            CompositionLocalProvider(LocalCloudSprites provides sprites) {
                TestShell(state, platform, actions, computer = false, clock = clock, roomOpens = roomOpens, editCards = editRequests.receiveAsFlow())
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    private fun ComposeUiTest.measure(label: String, budget: Int, window: Long = SETTLE_MS, gesture: () -> Unit) {
        counts.start()
        gesture()
        mainClock.advanceTimeBy(window)
        counts.stop()
        counts.report(label, "budget-${label.replace(' ', '-')}.txt", budget)
        assertTrue(counts.scopeRuns <= budget, "$label: " + counts.line(label, budget))
    }

    @Test
    fun roomsHomeIdle() = runBare {
        shell(SampleAgent(DemoClock()))
        measure("rooms home idle", HOME_IDLE, IDLE_MS) {}
    }

    private fun applyObservers(): Int {
        val field = Class.forName("androidx.compose.runtime.snapshots.SnapshotKt").getDeclaredField("applyObservers")
        field.isAccessible = true
        return (field.get(null) as List<*>).size
    }

    @Test
    fun aTileAddsNoObserverToEveryFrame() = runBare {
        val before = applyObservers()
        shell(SampleAgent(DemoClock()))
        val observers = applyObservers() - before
        assertTrue(observers <= HOME_OBSERVERS, "the home adds $observers apply observers, $HOME_OBSERVERS allowed: 1 for our flows, 1 per AnimatedContent")
    }

    @Test
    fun roomSwitchByWheel() = runBare {
        shell(SampleAgent(DemoClock()))
        measure("room switch wheel", SWITCH_WITH_TILES_WHEEL) {
            onAllNodesWithText("Friends").onFirst().performMouseInput {
                moveTo(center)
                scroll(1f)
            }
        }
    }

    @Test
    fun roomSwitchByOpen() = runBare {
        val agent = SampleAgent(DemoClock())
        shell(agent)
        roomOpens.tryEmit(agent.model.value.rooms.last().id)
        mainClock.advanceTimeBy(SETTLE_MS)
        measure("room switch open", SWITCH_WITH_TILES_OPEN) { roomOpens.tryEmit(agent.model.value.rooms.first().id) }
    }

    private fun ComposeUiTest.fingerMoves(label: String, budget: Int, dy: Float, lastRoom: Boolean) {
        val agent = SampleAgent(DemoClock())
        shell(agent)
        if (lastRoom) {
            roomOpens.tryEmit(agent.model.value.rooms.last().id)
            mainClock.advanceTimeBy(SETTLE_MS)
        }
        val page = onNodeWithTag("room_page")
        page.performTouchInput { down(center) }
        mainClock.advanceTimeBy(FRAME_MS * FRAMES_TO_BUILD_THE_TOUCHED_DETAIL)
        measure(label, budget, FRAME_MS) {
            repeat(MOVES) {
                page.performTouchInput { moveBy(Offset(0f, dy)) }
                mainClock.advanceTimeBy(FRAME_MS)
            }
        }
        page.performTouchInput { up() }
    }

    @Test
    fun roomPageFingerScroll() = runBare { fingerMoves("room page finger scroll", FINGER_WITH_TILES_SCROLL, -12f, lastRoom = false) }

    @Test
    fun roomPageFingerPull() = runBare { fingerMoves("room page finger pull", FINGER_WITH_TILES_PULL, 12f, lastRoom = true) }

    @Test
    fun roomPageOpen() = runBare {
        shell(SampleAgent(DemoClock()))
        measure("room page open", ROOM_PAGE_OPEN) {
            onNodeWithTag("room_title").performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            onNodeWithText("Members").performClick()
        }
    }

    @Test
    fun settingsOpen() = runBare {
        shell(SampleAgent(DemoClock()))
        measure("settings open", SETTINGS_OPEN) { onNodeWithContentDescription("Settings").performClick() }
    }

    @Test
    fun settingsPaneOpen() = runBare {
        shell(SampleAgent(DemoClock()))
        onNodeWithContentDescription("Settings").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        measure("settings pane open", SETTINGS_PANE_OPEN) { onNodeWithText("Devices").performClick() }
    }

    @Test
    fun settingsIdle() = runBare {
        shell(SampleAgent(DemoClock()))
        onNodeWithContentDescription("Settings").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        measure("settings idle", 0, IDLE_MS) {}
    }

    private fun ComposeUiTest.troubleShell(): Stage {
        val stage = Stage(DemoClock())
        shell(stage)
        stage.connection(Connection.NoNetwork)
        mainClock.advanceTimeBy(TroubleGrace.inWholeMilliseconds + SETTLE_MS)
        return stage
    }

    private fun ComposeUiTest.openCard() {
        shell(SampleAgent(DemoClock()))
        onAllNodesWithText("Maya").onFirst().performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    @Test
    fun cardOpen() = runBare {
        shell(SampleAgent(DemoClock()))
        measure("card open", CARD_OPEN) { onAllNodesWithText("Maya").onFirst().performClick() }
    }

    @Test
    fun cardIdle() = runBare {
        openCard()
        measure("card idle", CARD_IDLE, IDLE_MS) {}
    }

    private class ReadingAgent(sample: SampleAgent) : Agent by sample {
        override val model = MutableStateFlow(sample.model.value)

        val roomsWithBattery get() = model.value.rooms.map { it.id }.filter { batteryOwner(it) != null }

        private fun batteryOwner(room: RoomId) = model.value.cards[room].orEmpty().entries.firstOrNull { (account, card) ->
            account != model.value.me?.account && card.elements.values.any { byId -> byId.values.any { it.battery != null } }
        }

        fun changeBattery(room: RoomId) = model.update { model ->
            val members = model.cards.getValue(room)
            val (friend, card) = checkNotNull(batteryOwner(room))
            val elements = card.elements.mapValues { (_, byId) ->
                byId.mapValues { (_, element) -> element.copy(battery = element.battery?.let { it.copy(level = it.level / 2) }) }
            }
            model.copy(cards = model.cards + (room to members + (friend to card.copy(elements = elements))))
        }
    }

    @Test
    fun aFriendsBatteryChanges() = runBare {
        val agent = ReadingAgent(SampleAgent(DemoClock()))
        shell(agent)
        measure("friend battery", FRIEND_BATTERY) { agent.changeBattery(agent.roomsWithBattery.first()) }
        assertEquals(1, counts.composed("ui.rooms.PersonCard"), "only the friend's own card is composed")
        assertEquals(0, counts.composed("ui.rooms.SwitchableRooms"), "the home around the card is left alone")
    }

    @Test
    fun aBatteryChangesInARoomOutOfSight() = runBare {
        val agent = ReadingAgent(SampleAgent(DemoClock()))
        shell(agent)
        measure("hidden room battery", HIDDEN_ROOM_BATTERY) { agent.changeBattery(agent.roomsWithBattery.last()) }
    }

    private class SeenPlatform : BarePlatform() {
        override val seenMedia = MemorySeenMedia()

        fun mark(post: String) = runBlocking { seenMedia.update { it + (post to Instant.DISTANT_FUTURE) } }
    }

    @Test
    fun aPostSeenOnOneCardLeavesTheOtherCardsAlone() = runBare {
        val agent = SampleAgent(DemoClock())
        val platform = SeenPlatform()
        shell(agent, platform)
        val model = agent.model.value
        val photosByRoom = model.cards.mapValues { (_, members) ->
            (members - checkNotNull(model.me).account).values.flatMap { it.elements.values }.flatMap { it.values }.mapNotNull { it.photo?.media_id?.hex() }
        }
        val post = photosByRoom.getValue(model.rooms.first().id).first()
        measure("post seen", POST_SEEN) { platform.mark(post) }
        val cardsWithThePost = photosByRoom.values.count { post in it }
        assertEquals(cardsWithThePost, counts.composed("ui.rooms.PersonCard"), counts.line("post seen"))
        measure("strange post seen", STRANGE_POST_SEEN) { platform.mark("ff") }
        assertEquals(0, counts.composed("ui.rooms.PersonCard"), "a post no card shows composes none")
    }

    // The sample files come from a real thread, and a pill opens a post only once its file is there.
    private fun ComposeUiTest.awaitPosts(agent: SampleAgent) {
        val model = agent.model.value
        val friends = model.cards.getValue(model.rooms.first().id) - checkNotNull(model.me).account
        val posts = friends.values.flatMap { it.elements.values }.flatMap { it.values }.mapNotNull { it.photo?.media_id }.map(::MediaId)
        runBlocking { withTimeout(FILES_LIMIT) { agent.model.first { it.media.files.keys.containsAll(posts) } } }
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    @Test
    fun aPostOpensFromThePillAndClosesWithoutComposingOnEveryFrame() = runSkikoOnMainClock(PhoneWindow) {
        val agent = SampleAgent(DemoClock())
        shell(agent)
        awaitPosts(agent)
        measure("pill post open", PILL_POST_OPEN) { onAllNodesWithTag(FRESH_PILL_TAG, useUnmergedTree = true).onFirst().performClick() }
        onNodeWithTag(VIEWER_HEADER, useUnmergedTree = true).assertExists()
        assertTrue(counts.passes <= PILL_POST_PASSES, counts.line("pill post open"))
        assertEquals(0, counts.composed("ui.rooms.PersonCard"), counts.line("the card under an opening viewer"))
        measure("post swipe", POST_SWIPE) { onRoot().performTouchInput { swipe(center, center - Offset(width * 0.4f, 0f), durationMillis = 80) } }
        measure("post close", POST_CLOSE) { onRoot().performTouchInput { swipe(center, center + Offset(0f, height * 0.4f), durationMillis = 120) } }
        assertTrue(counts.passes <= POST_CLOSE_PASSES, counts.line("post close"))
        assertEquals(0, counts.composed("ui.rooms.PersonCard"), counts.line("the card under a closing viewer"))
    }

    @Test
    fun cardFingerMoves() = runBare {
        openCard()
        onRoot().performTouchInput { down(center) }
        mainClock.advanceTimeBy(FRAME_MS * 3)
        measure("card finger moves", CARD_FINGER, FRAME_MS) {
            repeat(MOVES) {
                onRoot().performTouchInput { moveBy(Offset(0f, -12f)) }
                mainClock.advanceTimeBy(FRAME_MS)
            }
        }
        onRoot().performTouchInput { up() }
    }

    private fun ComposeUiTest.openEditor() {
        shell(SampleAgent(DemoClock()))
        editRequests.trySend(Unit)
        mainClock.advanceTimeBy(SETTLE_MS)
        onNodeWithText("All rooms").assertExists()
    }

    @Test
    fun cardEditorOpen() = runBare {
        shell(SampleAgent(DemoClock()))
        measure("card editor open", EDITOR_OPEN) {
            editRequests.trySend(Unit)
            mainClock.advanceTimeBy(SETTLE_MS)
        }
    }

    @Test
    fun cardEditorIdle() = runBare {
        openEditor()
        measure("card editor idle", EDITOR_IDLE, IDLE_MS) {}
    }

    @Test
    fun cardEditorTileDrag() = runBare {
        openEditor()
        val start = onAllNodes(hasTestTag(GRID_TILE_TAG)).fetchSemanticsNodes().first().boundsInRoot.center
        onRoot().performTouchInput { down(start) }
        mainClock.advanceTimeBy(800)
        measure("card editor tile drag", EDITOR_FINGER, FRAME_MS) {
            repeat(EDITOR_MOVES) { step ->
                onRoot().performTouchInput { moveTo(start + Offset(step * 8f, step * 6f)) }
                mainClock.advanceTimeBy(FRAME_MS)
            }
        }
        onRoot().performTouchInput { up() }
    }

    @Test
    fun connectionPanelOpen() = runBare {
        troubleShell()
        measure("connection panel open", CONNECTION_OPEN) { onNodeWithTag(CONNECTION_ICON_TAG).performClick() }
    }

    @Test
    fun connectionTroubleChange() = runBare {
        val stage = troubleShell()
        onNodeWithTag(CONNECTION_ICON_TAG).performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        measure("connection trouble change", CONNECTION_CHANGE) { stage.connection(Connection.Connecting) }
    }

    private fun ComposeUiTest.assertMovesByPlacement(what: String, frames: Int = MOVE_FRAMES, step: (frame: Int) -> Unit = {}) {
        val carried = CarriedNodes(this)
        carried.next()
        val nodes = List(frames) { frame ->
            step(frame)
            mainClock.advanceTimeBy(FRAME_MS)
            carried.next().size
        }
        assertTrue(nodes.max() <= CARRIED_NODES, "$what: a layer carries more than $CARRIED_NODES nodes in a frame, move them with movedTo: $nodes")
    }

    @Test
    fun aPageMovesWithoutAWalkOverItsNodes() = runBare {
        shell(SampleAgent(DemoClock()))
        onNodeWithContentDescription("Settings").performClick()
        assertMovesByPlacement("settings open")
        onNodeWithText("Devices").performClick()
        assertMovesByPlacement("settings pane open")
    }

    private fun ComposeUiTest.assertMovesWithoutRecomposing(what: String) {
        mainClock.advanceTimeBy(FRAME_MS * MOUNT_FRAMES)
        counts.start()
        mainClock.advanceTimeBy(FRAME_MS * UNDER_WAY_FRAMES)
        counts.stop()
        assertEquals(0, counts.functionRuns, counts.line("$what under way"))
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    @Test
    fun aPageMovesWithoutRecomposing() = runBare {
        shell(SampleAgent(DemoClock()), PostingPlatform)
        onNodeWithContentDescription("Settings").performClick()
        assertMovesWithoutRecomposing("settings open")
        onNodeWithContentDescription("Back").performClick()
        assertMovesWithoutRecomposing("settings close")
    }

    private fun ComposeUiTest.writesUnderWay(): Map<String, Int> {
        mainClock.advanceTimeBy(FRAME_MS * MOUNT_FRAMES)
        val writes = mutableMapOf<String, Int>()
        val observer = Snapshot.registerGlobalWriteObserver { writes.merge(writer(), 1, Int::plus) }
        mainClock.advanceTimeBy(FRAME_MS * UNDER_WAY_FRAMES)
        observer.dispose()
        mainClock.advanceTimeBy(SETTLE_MS)
        return writes
    }

    private fun writer(): String = Throwable().stackTrace
        .firstOrNull { it.className.startsWith("app.fresence.") && it.className != javaClass.name && !it.methodName.startsWith("set") }
        ?.let { "${it.fileName}:${it.lineNumber}" } ?: "framework"

    @Test
    fun aPageMovesWithoutWritingWhereEveryCardStands() = runBare {
        shell(SampleAgent(DemoClock()), PostingPlatform)
        onNodeWithContentDescription("Settings").performClick()
        val open = writesUnderWay()
        onNodeWithContentDescription("Back").performClick()
        val close = writesUnderWay()
        assertTrue((open.values + close.values).all { it <= UNDER_WAY_FRAMES }, "more than one write a frame: open $open, close $close")
    }

    @Test
    fun theEditorOpensWithoutRecomposingOnceItIsMounted() = runBare {
        shell(SampleAgent(DemoClock()))
        editRequests.trySend(Unit)
        mainClock.advanceTimeBy(FRAME_MS * EDITOR_MOUNT_FRAMES)
        assertMovesWithoutRecomposing("card editor open")
    }

    @Test
    fun theEditorOpensWithoutAWalkOverItsNodes() = runBare {
        shell(SampleAgent(DemoClock()))
        editRequests.trySend(Unit)
        assertMovesByPlacement("card editor open")
    }

    @Test
    fun aRoomFollowsTheFingerWithoutAWalkOverItsNodes() = runBare {
        val agent = SampleAgent(DemoClock())
        shell(agent)
        roomOpens.tryEmit(agent.model.value.rooms.last().id)
        assertMovesByPlacement("room switch")
        val page = onNodeWithTag("room_page")
        page.performTouchInput { down(center) }
        assertMovesByPlacement("room pull") { if (it < MOVES) page.performTouchInput { moveBy(Offset(0f, 30f)) } }
        page.performTouchInput { up() }
        assertMovesByPlacement("room pull released")
    }
}
