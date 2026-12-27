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
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val NOT_AN_INVITE = "The link is cut off or not an invite"
private const val SETTLE_MS = 1_000L

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class RoomPanelJoinTest : MainClockTest() {
    private class Pasted(var text: String = "") : Clipboard {
        var reads = 0

        override val nativeClipboard: NativeClipboard get() = error("only the shared entry is read")

        override suspend fun getClipEntry(): ClipEntry {
            reads++
            return clipEntryOf(text)
        }

        override suspend fun setClipEntry(clipEntry: ClipEntry?) = Unit
    }

    private val clock = DemoClock()
    private var model = sampleModel(clock.now())
    private val agent by lazy { SampleAgent(clock, model) }
    private val rooms by lazy { closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin())) }
    private val clipboard = Pasted()
    private val links = mutableListOf<String>()
    private val back = TestBack()

    private class Computer : BarePlatform() {
        override val hasHover = true
    }

    private fun invite() = demoInviteLink(Sample.SERVER, "lisbon".encodeUtf8(), 1, "Lisbon trip", "Zora")

    private fun ComposeUiTest.desktop(hover: Boolean = true) {
        val platform = if (hover) Computer() else BarePlatform()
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
                                    rooms, page = null, platform, onSettings = {}, onRoomPage = {}, status = status, onEditCard = {},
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
        onNodeWithContentDescription("Paste invite").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    private fun ComposeUiTest.type(text: String) {
        onNodeWithTag(JOIN_LINK_TAG).performTextInput(text)
        waitForIdle()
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
    fun aCopiedInviteOpensItsTicketAtOnceOnAComputer() = runSkikoOnMainClock {
        clipboard.text = " ${invite()}\n"
        desktop()
        openJoin()

        onNodeWithTag(JOIN_LINK_TAG).assertDoesNotExist()
        onNodeWithText("Zora").assertIsDisplayed()
        onNodeWithText("Join").assertIsEnabled()
        assertEquals(1, dialogs())
    }

    @Test
    fun aPhoneLeavesTheClipboardUnreadUntilThePasteIsPressed() = runSkikoOnMainClock {
        clipboard.text = invite()
        desktop(hover = false)
        openJoin()

        assertEquals(0, clipboard.reads)
        onNodeWithTag(JOIN_LINK_TAG).assertIsDisplayed()

        paste(clipboard.text)

        onNodeWithText("Zora").assertIsDisplayed()
        onNodeWithTag(JOIN_LINK_TAG).assertDoesNotExist()
    }

    @Test
    fun aCopiedInviteToMyOwnRoomOpensTheEmptyTicket() = runSkikoOnMainClock {
        clipboard.text = demoInviteLink(Sample.SERVER, Sample.office.bytes, 1, "Office", "Me")
        desktop()
        openJoin()

        onNodeWithTag(JOIN_LINK_TAG).assertIsDisplayed()
        onNodeWithText("Join").assertIsNotEnabled()
        onNodeWithText(NOT_AN_INVITE).assertDoesNotExist()
    }

    @Test
    fun aFriendTakesThePlaceOfTheFieldInTheSameDialog() = runSkikoOnMainClock {
        desktop()
        openJoin()
        onNodeWithText("Join").assertIsNotEnabled()

        type(invite())

        onNodeWithTag(JOIN_LINK_TAG).assertDoesNotExist()
        onNodeWithText("Zora").assertIsDisplayed()
        onNodeWithText("Join").assertIsEnabled()
        assertEquals(1, dialogs())
        assertEquals(emptyList<String>(), links)

        goBack()
        assertEquals(0, dialogs(), "back closes the ticket after the focused field is gone")
    }

    @Test
    fun aWrongTextIsExplainedInTheTicketAndCanBeReplaced() = runSkikoOnMainClock {
        desktop()
        openJoin()

        type("see you on Saturday ".repeat(20))

        assertEquals(1, dialogs())
        onNode(hasText(NOT_AN_INVITE) and hasAnyAncestor(isDialog())).assertIsDisplayed()
        onAllNodesWithTag(NOTICE_TAG).assertCountEquals(0)
        onNodeWithText("Join").assertIsNotEnabled()

        paste(invite())

        onNodeWithText("Zora").assertIsDisplayed()
        onNodeWithText(NOT_AN_INVITE).assertDoesNotExist()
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
