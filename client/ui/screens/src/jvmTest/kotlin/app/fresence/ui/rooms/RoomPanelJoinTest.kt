package app.fresence.ui.rooms

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.demo.demoInviteLink
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.room.ROOM_PANEL_TAG
import app.fresence.ui.status.StatusState
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.NOTICE_TAG
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.clipEntryOf
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val NOT_AN_INVITE = "The link is cut off or not an invite"
private const val SETTLE_MS = 1_000L

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class RoomPanelJoinTest : MainClockTest() {
    private class Pasted(var text: String = "") : Clipboard {
        override val nativeClipboard: NativeClipboard get() = error("only the shared entry is read")

        override suspend fun getClipEntry(): ClipEntry = clipEntryOf(text)

        override suspend fun setClipEntry(clipEntry: ClipEntry?) = Unit
    }

    private val clock = DemoClock()
    private var model = sampleModel(clock.now())
    private val agent by lazy { SampleAgent(clock, model) }
    private val rooms by lazy { closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin())) }
    private val clipboard = Pasted()
    private val links = mutableListOf<String>()
    private val back = TestBack()

    private fun ComposeUiTest.desktop() {
        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalClipboard provides clipboard) {
                    val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
                    DisposableEffect(dispatcher) {
                        dispatcher.addInput(back)
                        onDispose { dispatcher.removeInput(back) }
                    }
                    val actions = rememberCoroutineScope()
                    val runner = rememberRunner(actions)
                    val zone = LocalZone.current
                    val status = remember { closing(StatusState(agent, clock, zone)) }
                    val now = remember { mutableStateOf(clock.now()) }
                    TileTime(
                        now,
                        LocalRunner provides runner,
                        LocalMinute provides rememberMinute(now),
                        LocalTileMotion provides false,
                        LocalSeenMedia provides MemorySeenMedia(),
                    ) {
                        MediaScreenLayout {
                            Box {
                                RoomsWithPanel(
                                    rooms, page = null, BarePlatform(), onSettings = {}, onRoomPage = {}, status = status, onEditCard = {},
                                    onClosePage = {}, onUpdate = {}, onLink = links::add, layout = LayoutClass.DESKTOP,
                                )
                                NoticeHost(runner.notices)
                            }
                        }
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.openPanel() {
        onNodeWithTag("room_title").performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.openJoin() {
        openPanel()
        onNodeWithTag("room_panel_join").performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.paste(text: String) {
        clipboard.text = text
        mainClock.autoAdvance = false
        onNodeWithText("Paste invite").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    private fun ComposeUiTest.dialogs() = onAllNodes(isDialog()).fetchSemanticsNodes().size

    @Test
    fun aLongRoomNameStaysInsideTheOpenPanel() = runSkikoOnMainClock {
        runBlocking { model.rooms.forEach { agent.setRoomName(it.id, "A room with a very long name ".repeat(3).trim()) } }
        desktop()

        openPanel()

        val panel = onNodeWithTag(ROOM_PANEL_TAG).fetchSemanticsNode().boundsInRoot
        val title = onAllNodesWithTag("room_title").fetchSemanticsNodes().minOf { it.boundsInRoot.right }
        assertTrue(title < panel.right, "$title past ${panel.right}")
    }

    private fun ComposeUiTest.panelRows() = onAllNodes(hasText("Join a room")).fetchSemanticsNodes().size

    @Test
    fun theRoomPanelOffersJoinWithOneRoom() = runSkikoOnMainClock {
        model = model.copy(rooms = model.rooms.filter { it.id == Sample.office })
        desktop()
        openPanel()

        onNodeWithTag("room_panel_join").assertIsDisplayed()
    }

    @Test
    fun theRoomPanelOffersJoinWithManyRooms() = runSkikoOnMainClock {
        assertTrue(model.rooms.size > 1)
        desktop()
        openPanel()

        onNodeWithTag("room_panel_join").assertIsDisplayed()
    }

    @Test
    fun aPastedInviteReachesTheLinkAndClosesTheDialog() = runSkikoOnMainClock {
        val link = demoInviteLink(Sample.SERVER, Sample.weekend.bytes, 1, "Lisbon trip", "Maya")
        desktop()
        openJoin()

        paste(link)

        assertEquals(listOf(link), links)
        assertEquals(0, dialogs())
    }

    @Test
    fun aWrongTextKeepsTheJoinDialogAndSaysWhyOverIt() = runSkikoOnMainClock {
        desktop()
        openJoin()

        paste("see you on Saturday")

        assertEquals(1, dialogs())
        assertEquals(emptyList<String>(), links)
        onNodeWithText(NOT_AN_INVITE).assertIsDisplayed()
        val notice = onNodeWithTag(NOTICE_TAG).fetchSemanticsNode().boundsInWindow
        val title = onNode(hasText("Join a room") and hasAnyAncestor(isDialog())).fetchSemanticsNode().boundsInWindow
        assertTrue(notice.bottom <= title.top, "the notice $notice belongs above the dialog titled at $title, not under its scrim")
        assertTrue(title.top - notice.bottom <= notice.height, "the notice $notice hangs on the dialog titled at $title")
    }

    @Test
    fun backClosesTheJoinDialogAndLeavesThePanelClosed() = runSkikoOnMainClock {
        desktop()
        openPanel()
        onNodeWithTag("room_panel_new").performClick()
        waitForIdle()
        goBack()
        assertEquals(0, dialogs(), "back closes New room")
        assertEquals(0, panelRows(), "the panel stays closed after New room")

        openJoin()
        goBack()

        assertEquals(0, dialogs(), "back closes Join")
        assertEquals(0, panelRows(), "the panel stays closed after Join")
    }

    private fun ComposeUiTest.goBack() {
        back.back()
        waitForIdle()
    }
}
