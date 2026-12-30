package app.fresence.ui.rooms

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.demo.demoInviteLink
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.JoinResult
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.IncomingLink
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.media.PostRequest
import app.fresence.ui.model.MediaTarget
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.QrScanner
import app.fresence.uikit.ConfirmDialog
import app.fresence.uikit.FRAME_SCREEN
import app.fresence.uikit.FRAME_STATE
import app.fresence.uikit.LocalPageBack
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.OpenLayers
import app.fresence.uikit.PageBack
import app.fresence.uikit.StatePart
import app.fresence.uikit.rememberRunner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private const val SETTLE_MS = 2_000L

@OptIn(ExperimentalTestApi::class)
class LateJoinTest : MainClockTest() {
    private val clock = DemoClock()

    private class Unanswered(private val server: Agent) : Agent by server {
        var sent = CompletableDeferred(Unit)
        var returned = 0
            private set
        private val refused = mutableSetOf<RoomId>()
        private val shown = MutableStateFlow(server.model.value)
        override val model: StateFlow<AppModel> = shown
        var roomMade = CompletableDeferred(Unit)

        override suspend fun createRoom(name: String): RoomId {
            roomMade.await()
            return server.createRoom(name).also { publish() }
        }

        override suspend fun join(link: String): JoinResult {
            sent.await()
            returned++
            return JoinResult.Remembered
        }

        override suspend fun addDevice(code: String) {
            sent.await()
            returned++
        }

        suspend fun answer(link: String) {
            server.join(link)
            publish()
        }

        fun refuse(room: RoomId) {
            refused += room
            publish()
        }

        private fun publish() {
            shown.value = server.model.value.let { now -> now.copy(rooms = now.rooms.map { it.copy(refused = it.id in refused) }) }
        }
    }

    private class Marked : BarePlatform() {
        var room: String? = null
        var screen: String? = null
        var scanned: String? = null

        override val qrScanner = object : QrScanner {
            override suspend fun scan() = scanned

            @Composable
            override fun Viewfinder(onText: (String) -> Unit, onUnavailable: () -> Unit, modifier: Modifier) = Unit
        }

        override fun markFrameState(key: String, value: String?) {
            if (key == FRAME_SCREEN) screen = value
            if (key == FRAME_STATE) room = value?.split(';')?.firstOrNull { it.startsWith("${StatePart.ROOM}=") }?.substringAfter('=')
        }
    }

    private class Home(val agent: Unanswered, val mine: RoomId, val other: RoomId) {
        val platform = Marked()
        val back = TestBack()
        val links = MutableSharedFlow<IncomingLink>(extraBufferCapacity = 4)
        val roomOpens = MutableSharedFlow<RoomId>(replay = 1)
        val editCards = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

        var invited = Sample.weekend
            private set
        var link = inviteTo(invited, 1)
            private set
        private var invites = 1

        fun nextInvite() {
            invites++
            invited = RoomId("invite $invites".encodeUtf8().sha256())
            link = inviteTo(invited, invites)
        }

        private fun inviteTo(room: RoomId, seq: Int) = demoInviteLink(Sample.SERVER, room.bytes, seq.toLong(), "Trip $seq", "Maya")
    }

    private fun inWindow(size: Size = Size(420f, 900f), block: suspend ComposeUiTest.() -> Unit) = runSkikoOnMainClock(size, block = block)

    private suspend fun newcomer(): Home {
        val server = OnboardingAgent(clock)
        server.createAccount("Nika")
        val other = server.createRoom("Other")
        val mine = server.createRoom("Mine")
        return Home(Unanswered(server), mine, other)
    }

    private fun ComposeUiTest.show(home: Home, computer: Boolean = false) {
        home.roomOpens.tryEmit(home.mine)
        setContent {
            val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher.addInput(home.back)
                onDispose { dispatcher.removeInput(home.back) }
            }
            val actions = rememberCoroutineScope()
            val app = retain { AppState(home.agent, "test", actions) {} }
            TestShell(
                app,
                home.platform,
                actions,
                computer = computer,
                roomOpens = home.roomOpens,
                editCards = home.editCards,
                clock = clock,
                links = home.links,
            )
        }
        waitForIdle()
        assertCurrent(home, home.mine)
        mainClock.autoAdvance = false
    }

    private fun ComposeUiTest.settle() = mainClock.advanceTimeBy(SETTLE_MS)

    private fun ComposeUiTest.has(text: String) = onAllNodes(hasText(text) and hasClickAction()).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.node(text: String) = onAllNodes(hasText(text) and hasClickAction()).onFirst()

    private fun ComposeUiTest.press(text: String) {
        mainClock.advanceTimeUntil { has(text) }
        settle()
        node(text).performClick()
    }

    private fun ComposeUiTest.backButtons() = onAllNodesWithContentDescription("Back").fetchSemanticsNodes().size

    private fun ComposeUiTest.join(home: Home) {
        home.nextInvite()
        home.links.tryEmit(IncomingLink.Invite(home.link))
        press("Join")
    }

    private fun ComposeUiTest.sheetGone() {
        mainClock.advanceTimeUntil { !has("Not now") }
        settle()
    }

    private fun ComposeUiTest.askAndLetTheSheetClose(home: Home) {
        join(home)
        sheetGone()
    }

    private suspend fun ComposeUiTest.answer(home: Home) {
        home.agent.answer(home.link)
        settle()
    }

    private fun ComposeUiTest.assertCurrent(home: Home, room: RoomId) = assertEquals(room.bytes.hex(), home.platform.room)

    private fun ComposeUiTest.open(home: Home, room: RoomId) {
        home.roomOpens.tryEmit(room)
        settle()
        assertCurrent(home, room)
    }

    private suspend fun ComposeUiTest.opens(home: Home, between: ComposeUiTest.() -> Unit = {}) {
        askAndLetTheSheetClose(home)
        between()
        settle()
        answer(home)
        assertCurrent(home, home.invited)
        open(home, home.mine)
    }

    private suspend fun ComposeUiTest.stays(home: Home, on: RoomId = home.mine, between: ComposeUiTest.() -> Unit) {
        askAndLetTheSheetClose(home)
        between()
        settle()
        answer(home)
        assertCurrent(home, on)
    }

    private suspend fun ComposeUiTest.listedWhileAsking(home: Home, ask: ComposeUiTest.() -> Unit) {
        val sent = CompletableDeferred<Unit>()
        home.agent.sent = sent
        ask()
        settle()
        answer(home)
        sent.complete(Unit)
        sheetGone()
        assertCurrent(home, home.invited)
    }

    private fun ComposeUiTest.dialogs() = onAllNodes(isDialog()).fetchSemanticsNodes().size

    private fun ComposeUiTest.fromTheRoomPanel(row: String) {
        onNodeWithTag("room_title").performClick()
        settle()
        onNodeWithTag(row).performClick()
        settle()
    }

    private fun ComposeUiTest.follow(home: Home, link: IncomingLink) {
        home.links.tryEmit(link)
        settle()
    }

    @Test
    fun aLinkClosesTheNewRoomDialog() = aLinkLeavesOnlyItsSheet("room_panel_new", "Join") { IncomingLink.Invite(it.link) }

    @Test
    fun aLinkClosesTheJoinARoomDialog() = aLinkLeavesOnlyItsSheet("room_panel_join", "Join") { IncomingLink.Invite(it.link) }

    @Test
    fun aDeviceCodeClosesTheNewRoomDialog() = aLinkLeavesOnlyItsSheet("room_panel_new", "Link") {
        IncomingLink.Device(runBlocking { OnboardingAgent(clock).newDeviceCode().first() })
    }

    private fun aLinkLeavesOnlyItsSheet(row: String, confirm: String, link: (Home) -> IncomingLink) = inWindow {
        val home = newcomer()
        show(home)
        fromTheRoomPanel(row)
        assertEquals(1, dialogs())

        follow(home, link(home))

        assertTrue(has(confirm))
        assertEquals(1, dialogs())
    }

    private fun ComposeUiTest.askForARoomThenFollowALink(home: Home) {
        home.agent.roomMade = CompletableDeferred()
        show(home)
        fromTheRoomPanel("room_panel_new")
        onNodeWithTag("new_room_name").performTextInput("Trip")
        settle()
        onNodeWithTag("new_room_create").performClick()
        settle()
        follow(home, IncomingLink.Invite(home.link))
    }

    @Test
    fun aRoomMadeAfterALinkPutsNoSheetOverTheLinks() = inWindow {
        val home = newcomer()
        askForARoomThenFollowALink(home)

        home.agent.roomMade.complete(Unit)
        settle()

        assertTrue(has("Join"))
        assertEquals(1, dialogs())
    }

    @Test
    fun aRoomRefusedAfterALinkClosedTheDialogIsStillReported() = runTestOnMain {
        val home = newcomer()
        val awaited = AwaitedJoin()
        val state = closing(RoomsState(home.agent, clock, awaitedJoin = awaited))
        home.agent.roomMade = CompletableDeferred()
        state.openNewRoom()
        state.createRoom("Trip")
        runCurrent()
        awaited.linkSheetOpened()
        runCurrent()

        home.agent.roomMade.completeExceptionally(ClientError.Failed("no"))
        runCurrent()

        assertEquals(1, state.ui.events.size)
    }

    @Test
    fun aDismissedInviteSheetStopsItsJoin() = stopsWhatItAsked("Join") { IncomingLink.Invite(it.link) }

    private fun stopsWhatItAsked(confirm: String, link: (Home) -> IncomingLink) = inWindow {
        val home = newcomer()
        home.agent.sent = CompletableDeferred()
        show(home)
        home.links.tryEmit(link(home))
        press(confirm)
        settle()
        press("Not now")
        sheetGone()
        home.agent.sent.complete(Unit)
        settle()

        assertEquals(0, home.agent.returned)
    }

    @Test
    fun aRoomListedWhileTheLinkSheetStillAsksIsOpened() = inWindow {
        val home = newcomer()
        show(home)
        listedWhileAsking(home) { join(home) }
    }

    @Test
    fun aRoomListedWhileThePastedSheetStillAsksIsOpened() = inWindow {
        val home = newcomer()
        show(home)
        listedWhileAsking(home) {
            home.nextInvite()
            home.platform.scanned = home.link
            press("I have an invite")
            settle()
            onNodeWithContentDescription("Scan QR").performClick()
            press("Join")
        }
    }

    @Test
    fun onlyAPressOrAKeyOnTheScreenEndsTheWait() = inWindow {
        val home = newcomer()
        show(home)
        opens(home)
        opens(home) { onRoot().performMouseInput { moveTo(center) } }
        stays(home) { onRoot().performKeyInput { pressKey(Key.Escape) } }
        stays(home) { onRoot().performMouseInput { scroll(1f) } }
        stays(home) { onRoot().performTouchInput { click(Offset(1f, 1f)) } }

        press("Invite a friend")
        settle()
        onNodeWithContentDescription("Invite options").assertExists()
        stays(home) { onNodeWithText("Join Mine").performTouchInput { click() } }
    }

    private suspend fun ComposeUiTest.staysWhereTheyAre(home: Home) {
        settle()
        val screen = home.platform.screen
        stays(home) {}
        assertEquals(screen, home.platform.screen)
    }

    @Test
    fun aPageOpenUnderTheInviteSheetStays() = inWindow {
        val home = newcomer()
        show(home)

        home.editCards.tryEmit(Unit)
        staysWhereTheyAre(home)
        home.back.back()
        settle()

        onNodeWithContentDescription("Settings").performClick()
        staysWhereTheyAre(home)
        home.back.back()
        settle()

        press("Mine")
        press("Members")
        staysWhereTheyAre(home)
    }

    @Test
    fun aPanelOrSheetOpenUnderTheInviteSheetStays() = inWindow {
        val home = newcomer()
        show(home)

        press("Mine")
        staysWhereTheyAre(home)
        home.back.back()
        settle()

        press("Invite a friend")
        staysWhereTheyAre(home)
        onNodeWithContentDescription("Invite options").assertExists()
    }

    @Test
    fun aDialogCountsAsOpenOverThePage() = inWindow {
        val layers = OpenLayers()
        var shown by mutableStateOf(true)
        setContent {
            CompositionLocalProvider(LocalPageBack provides PageBack(layers = layers), LocalRunner provides rememberRunner(rememberCoroutineScope())) {
                if (shown) ConfirmDialog("Leave", "Sure?", "Yes", onConfirm = {}, onDismiss = {})
            }
        }
        waitForIdle()
        assertTrue(layers.any)

        shown = false
        waitForIdle()
        assertFalse(layers.any)
    }

    @Test
    fun theDesktopSidePanelStays() = inWindow(Size(1000f, 700f)) {
        val home = newcomer()
        show(home, computer = true)
        press("Mine")
        press("Members")
        settle()
        val beside = backButtons() to onAllNodes(hasText("Mine")).fetchSemanticsNodes().size
        staysWhereTheyAre(home)
        assertEquals(beside, backButtons() to onAllNodes(hasText("Mine")).fetchSemanticsNodes().size)
    }

    @Test
    fun anOpenFromOutsideANoticeAndBackEndTheWait() = inWindow {
        val home = newcomer()
        show(home)
        stays(home) { home.roomOpens.tryEmit(home.mine) }

        stays(home, on = home.other) {
            home.agent.refuse(home.other)
            press("Open")
            settle()
            assertCurrent(home, home.other)
        }
        open(home, home.mine)

        home.editCards.tryEmit(Unit)
        settle()
        stays(home) { home.editCards.tryEmit(Unit) }
        stays(home) {
            val page = home.platform.screen
            home.back.back()
            settle()
            assertNotEquals(page, home.platform.screen)
        }
    }

    @Test
    fun aSheetClosedUnansweredOrRefusedByHandIsNeverForcedOpen() = inWindow {
        val home = newcomer()
        show(home)

        home.agent.sent = CompletableDeferred()
        join(home)
        settle()
        home.back.back()
        sheetGone()
        answer(home)
        assertCurrent(home, home.mine)

        val sent = CompletableDeferred<Unit>()
        home.agent.sent = sent
        join(home)
        settle()
        press("Not now")
        sent.complete(Unit)
        sheetGone()
        answer(home)
        assertCurrent(home, home.mine)
    }

    @Test
    fun backOnASettingsSubpageKeepsTheRoomFromOpening() = inWindow(Size(1000f, 700f)) {
        val home = newcomer()
        show(home, computer = true)
        onNodeWithContentDescription("Settings").performClick()
        press("App")
        press("Integrations")
        stays(home) {
            val onTheSubpage = backButtons()
            home.back.back()
            settle()
            assertEquals(onTheSubpage - 1, backButtons())
        }
        home.back.back()
        settle()
        assertCurrent(home, home.mine)
    }

    private suspend fun AwaitedJoin.takeListed(model: Flow<AppModel>, taken: (RoomId) -> Unit) {
        listed(model).collect { room -> if (room != null && take(room)) taken(room) }
    }

    // The last hold is of a listed room: it opens at once, so an empty list cannot pass for a wait that ended.
    private fun neverOpened(request: AppState.(Home) -> Unit) = runTestOnMain {
        val home = newcomer()
        val app = AppState(home.agent, "test", backgroundScope) {}
        val shown = mutableListOf<RoomId>()
        backgroundScope.launch { app.awaitedJoin.takeListed(home.agent.model, shown::add) }
        app.awaitedJoin.hold(home.invited)
        runCurrent()

        app.request(home)
        home.agent.answer(home.link)
        runCurrent()
        app.awaitedJoin.hold(home.other)
        runCurrent()

        assertEquals(listOf(home.other), shown)
    }

    @Test
    fun aDeepLinkEndsTheWait() = neverOpened { open(IncomingLink.Pack("not a pack")) }

    @Test
    fun aTappedPostNotificationEndsTheWait() = neverOpened { watch(MediaTarget(it.mine, Sample.maya, MediaId("gone".encodeUtf8()))) }

    @Test
    fun aPostAskedFromOutsideEndsTheWait() = neverOpened { preparePost(PostRequest.TakePhoto) }

    @Test
    fun aRoomListedAsRefusedIsNotOpened() = neverOpened { it.agent.refuse(it.invited) }

    @Test
    fun aPastedInviteWhoseSheetClosedItselfIsOpenedOnceWhenListed() = runTestOnMain {
        val home = newcomer()
        val awaited = AwaitedJoin()
        val state = closing(RoomsState(home.agent, clock, awaitedJoin = awaited))
        val opened = mutableListOf<RoomId>()
        backgroundScope.launch { awaited.takeListed(home.agent.model, opened::add) }
        state.openLink(home.link)
        state.join!!.join()
        runCurrent()
        state.closeJoin()
        runCurrent()
        assertEquals(emptyList<RoomId>(), opened)

        home.agent.answer(home.link)
        runCurrent()
        home.agent.refuse(home.other)
        runCurrent()

        assertEquals(listOf(home.invited), opened)
    }
}
