package app.fresence.ui.connection

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import app.fresence.demo.DemoClock
import app.fresence.model.ClientError
import app.fresence.model.Connection
import app.fresence.model.MediaId
import app.fresence.model.NoticeId
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.ServerNoticeView
import app.fresence.model.UploadId
import app.fresence.ui.RoomPanelWidth
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runEagerOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Runner
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.update
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class ConnectionPanelTest : MainClockTest() {
    private val clock = DemoClock()
    private val stage = Stage(clock)
    private val photo = PendingWrite(PendingKind.Photo, PendingTarget.Upload(UploadId("u1"), setOf(Sample.friends)), PendingState.Waiting)
    private val delete = PendingWrite(PendingKind.Delete, PendingTarget.Media(MediaId(ByteArray(16) { 1 }.toByteString())), PendingState.Waiting)
    private lateinit var host: ConnectionPanelHost
    private lateinit var shownRunner: Runner

    private fun ComposeUiTest.advance(by: Duration = Duration.ZERO) {
        mainClock.advanceTimeBy(by.inWholeMilliseconds)
        waitForIdle()
    }

    private fun ComposeUiTest.screen(width: Dp = 400.dp) {
        host = ConnectionPanelHost(closing(ConnectionState(stage, clock, notice = NoticeState(stage))))
        advance()
        setContent {
            MaterialTheme {
                val now = remember { mutableStateOf(clock.now()) }
                val runner = rememberRunner(rememberCoroutineScope()).also { shownRunner = it }
                CompositionLocalProvider(LocalNow provides now, LocalMinute provides rememberMinute(now), LocalRunner provides runner) {
                    Box(Modifier.size(width, 800.dp)) {
                        Row(Modifier.fillMaxWidth().onGloballyPositioned { host.anchor = it }) {
                            ConnectionIcon(host)
                            ServerBell(host)
                        }
                        ConnectionPanelLayer(host)
                    }
                }
            }
        }
        settle()
    }

    private fun ComposeUiTest.settle(by: Duration = Duration.ZERO) {
        advance(by)
        waitForIdle()
    }

    private fun ComposeUiTest.assertIcon(shown: Boolean) = onAllNodesWithTag(CONNECTION_ICON_TAG).assertCountEquals(if (shown) 1 else 0)

    private fun ComposeUiTest.openPanel() {
        onNodeWithTag(CONNECTION_ICON_TAG).performClick()
        waitForIdle()
    }

    @Test
    fun aTwoSecondDropShowsNoIcon() = runEagerOnMainClock {
        screen()
        stage.connection(Connection.NoNetwork)
        settle(2.seconds)
        assertIcon(false)

        stage.connection(Connection.Connected)
        settle(10.seconds)
        assertIcon(false)

        stage.connection(Connection.NoNetwork)
        settle(TroubleGrace + 1.seconds)
        assertIcon(true)

        stage.connection(Connection.Connected)
        settle()
        assertIcon(false)
    }

    @Test
    fun eachConnectionStateNamesItsTrouble() = runEagerOnMainClock {
        screen()
        stage.connection(Connection.Connecting)
        settle(TroubleGrace + 1.seconds)
        openPanel()
        onNodeWithText("Connecting to the server").assertExists()

        stage.connection(Connection.NoNetwork)
        settle()
        onNodeWithText("No internet").assertExists()

        stage.connection(Connection.ServerDown(clock.now()))
        settle()
        onNodeWithText("The server is unreachable").assertExists()
    }

    @Test
    fun theFriendsDataAgeShowsInTheTroubleRow() = runEagerOnMainClock {
        screen()
        stage.state.update { it.copy(syncedAt = clock.now() - 600.seconds) }
        stage.connection(Connection.NoNetwork)
        settle(TroubleGrace + 1.seconds)
        openPanel()

        onNodeWithText("Friends' data is from 10 min ago").assertExists()
    }

    @Test
    fun aFailedWriteKeepsTheIconWithTheNetworkUp() = runEagerOnMainClock {
        screen()
        stage.pending(photo.copy(state = PendingState.Failed(ClientError.Failed("media_rejected"))))
        settle()
        assertIcon(true)

        openPanel()
        onNodeWithText("Photo not sent").assertExists()
        onNodeWithText("Retry").assertExists()

        onNodeWithText("Retry").performClick()
        settle()
        onNodeWithText("Sending").assertExists()
        assertEquals(1, stage.retried.size)
    }

    @Test
    fun anUploadHeldByAFullServerNamesTheReasonAndOffersRetryAndCancel() = runEagerOnMainClock {
        screen()
        stage.pending(photo.copy(state = PendingState.Held(ClientError.Limit("media_server_quota", null))))
        settle(TroubleGrace + 1.seconds)
        openPanel()

        onNodeWithText("The server is full for now, it is not your fault").assertExists()
        onAllNodesWithContentDescription("Cancel").assertCountEquals(1)
        onNodeWithText("Retry").performClick()
        settle()
        assertEquals(1, stage.retried.size)
    }

    @Test
    fun anUnreadableFileOffersCancelButNoRetry() = runEagerOnMainClock {
        screen()
        stage.pending(photo.copy(state = PendingState.Failed(ClientError.Failed("media_unreadable"))))
        settle()
        openPanel()

        onAllNodesWithText("Retry").assertCountEquals(0)
        onAllNodesWithContentDescription("Remove").assertCountEquals(1)

        onAllNodesWithContentDescription("Remove")[0].performClick()
        settle()
        assertIcon(false)
    }

    @Test
    fun aRetryThatFailsSaysWhyUnderItsOwnRowAndNotInAPill() = runEagerOnMainClock {
        screen()
        stage.retryFails = ClientError.Offline
        stage.pending(photo.copy(state = PendingState.Failed(ClientError.Failed("media_rejected"))))
        settle()
        openPanel()
        val row = onNodeWithText("Photo not sent").getBoundsInRoot()

        onNodeWithText("Retry").performClick()
        settle()

        val reason = onNodeWithText("No connection to the server", substring = true).getBoundsInRoot()
        assertTrue(reason.top >= row.bottom, "the reason $reason is not under its row $row")
        onAllNodesWithText("No connection to the server", substring = true).assertCountEquals(1)
        assertNull(shownRunner.notices.shown)
    }

    @Test
    fun aFailedRetryLineLeavesWithItsRowAndAnotherTapClearsIt() = runEagerOnMainClock {
        screen()
        stage.retryFails = ClientError.Offline
        stage.pending(photo.copy(state = PendingState.Failed(ClientError.Failed("media_rejected"))))
        settle()
        openPanel()
        onNodeWithText("Retry").performClick()
        settle()
        onAllNodesWithText("No connection to the server", substring = true).assertCountEquals(1)

        stage.retryFails = null
        onNodeWithText("Retry").performClick()
        settle()
        onAllNodesWithText("No connection to the server", substring = true).assertCountEquals(0)
        onNodeWithText("Sending").assertExists()
    }

    @Test
    fun aDeleteRowSaysFriendsSeeItUntilOnline() = runEagerOnMainClock {
        screen()
        stage.connection(Connection.NoNetwork)
        stage.pending(photo, delete)
        settle(TroubleGrace + 1.seconds)
        openPanel()

        onNodeWithText("Friends see it until you are online").assertExists()
        onAllNodesWithContentDescription("Cancel").assertCountEquals(1)
    }

    @Test
    fun aPostMovedAndNotifiedOfflineListsAudienceAndNotifyRowsWithoutCancel() = runEagerOnMainClock {
        screen()
        val target = PendingTarget.Media(MediaId(ByteArray(16) { 2 }.toByteString()))
        stage.connection(Connection.NoNetwork)
        stage.pending(PendingWrite(PendingKind.Audience, target, PendingState.Waiting), PendingWrite(PendingKind.Notify, target, PendingState.Waiting))
        settle(TroubleGrace + 1.seconds)
        openPanel()

        onNodeWithText("Post audience").assertExists()
        onNodeWithText("Notify friends").assertExists()
        onAllNodesWithContentDescription("Cancel").assertCountEquals(0)
    }

    @Test
    fun thePanelOnAWideHeaderIsNoWiderThanAPopover() = runEagerOnMainClock {
        val wide = 900.dp
        screen(wide)
        stage.connection(Connection.NoNetwork)
        settle(TroubleGrace + 1.seconds)
        openPanel()

        val bounds = onNodeWithTag(CONNECTION_PANEL_TAG).getBoundsInRoot()
        assertTrue(bounds.width <= RoomPanelWidth, "panel is ${bounds.width} wide")
        assertEquals(wide - 8.dp, bounds.right)
    }

    @Test
    fun thePanelOnAPhoneHeaderTakesTheHeaderWidth() = runEagerOnMainClock {
        screen(400.dp)
        stage.connection(Connection.NoNetwork)
        settle(TroubleGrace + 1.seconds)
        openPanel()

        val bounds = onNodeWithTag(CONNECTION_PANEL_TAG).getBoundsInRoot()
        assertEquals(400.dp - 16.dp, bounds.width)
        assertEquals(400.dp - 8.dp, bounds.right)
    }

    @Test
    fun thePanelClosesWhenEverythingIsStoredAndTheNetworkIsBack() = runEagerOnMainClock {
        screen()
        stage.connection(Connection.NoNetwork)
        stage.pending(photo)
        settle(TroubleGrace + 1.seconds)
        openPanel()
        onNodeWithTag(CONNECTION_PANEL_TAG).assertExists()

        stage.connection(Connection.Connected)
        stage.pending()
        settle()
        assertIcon(false)
        onAllNodesWithTag(CONNECTION_PANEL_TAG).assertCountEquals(0)
    }

    @Test
    fun aRoomErrorShowsTheIconWhileTheConnectionIsFineAndItsRetryClearsIt() = runEagerOnMainClock {
        screen()
        var retried = 0
        host.state.report(ClientError.Offline, retry = { retried++ })
        settle()
        assertIcon(true)

        openPanel()
        onNodeWithText("No connection to the server").assertExists()
        onNodeWithText("Retry").performClick()
        settle()

        assertEquals(1, retried)
        assertIcon(false)
    }

    @Test
    fun anOfflineRoomErrorAndTheNoInternetRowAreOneRowWithTheDataAge() = runEagerOnMainClock {
        screen()
        stage.state.update { it.copy(syncedAt = clock.now() - 600.seconds) }
        stage.connection(Connection.NoNetwork)
        settle(TroubleGrace + 1.seconds)
        host.state.report(ClientError.Offline, retry = {})
        settle()
        openPanel()

        onNodeWithText("No connection to the server").assertExists()
        onAllNodesWithText("No internet").assertCountEquals(0)
        onAllNodesWithText("Retry").assertCountEquals(1)
        onNodeWithText("Friends' data is from 10 min ago").assertExists()
    }

    @Test
    fun anErrorWithoutRetryIsATextRowAndLeavesWhenThePanelIsClosed() = runEagerOnMainClock {
        screen()
        host.state.report(ClientError.Failed("boom"))
        settle()
        assertIcon(true)

        openPanel()
        onNodeWithText("Something went wrong").assertExists()
        onAllNodesWithText("Retry").assertCountEquals(0)

        openPanel()
        settle()
        assertIcon(false)
    }

    @Test
    fun anOfflineRoomErrorLeavesWithTheNextSync() = runEagerOnMainClock {
        screen()
        host.state.report(ClientError.Offline, retry = {})
        settle()
        assertIcon(true)

        stage.state.update { it.copy(syncedAt = clock.now() + 5.seconds) }
        settle()
        assertIcon(false)
    }

    @Test
    fun aRepeatedRoomErrorReplacesTheShownOne() = runEagerOnMainClock {
        screen()
        host.state.report(ClientError.Offline, retry = {})
        host.state.report(ClientError.Failed("boom"))
        settle()
        openPanel()

        onNodeWithText("Something went wrong").assertExists()
        onAllNodesWithText("No connection to the server").assertCountEquals(0)
    }

    private fun notice(id: String, text: String) =
        ServerNoticeView(NoticeId(id.encodeUtf8()), text, clock.now() - 60.seconds, clock.now() + 1.hours, read = false)

    private fun ComposeUiTest.assertBell(shown: Boolean, unread: Boolean = false) {
        onAllNodesWithTag(NOTICE_BELL_TAG).assertCountEquals(if (shown) 1 else 0)
        onAllNodesWithTag(NOTICE_DOT_TAG, useUnmergedTree = true).assertCountEquals(if (unread) 1 else 0)
        onAllNodesWithContentDescription("Unread message from the server owner").assertCountEquals(if (unread) 1 else 0)
        onAllNodesWithContentDescription("Message from the server owner").assertCountEquals(if (shown && !unread) 1 else 0)
    }

    private fun ComposeUiTest.openNotice() {
        onNodeWithTag(NOTICE_BELL_TAG).performClick()
        settle()
    }

    @Test
    fun theBellIsThereOnlyWhileTheServerHasANotice() = runEagerOnMainClock {
        screen()
        assertBell(false)

        stage.notice(notice("a", "Backups tonight"))
        settle()
        assertBell(true, unread = true)

        stage.notice(null)
        settle()
        assertBell(false)
    }

    @Test
    fun openingTheBellMarksTheNoticeReadAndItStaysOpenable() = runEagerOnMainClock {
        screen()
        stage.notice(notice("a", "Backups tonight"))
        settle()

        openNotice()
        onNodeWithText("Backups tonight").assertExists()
        assertEquals(true, stage.state.value.serverNotice?.read)

        host.noticeOpen = false
        settle()
        assertBell(true)
        openNotice()
        onNodeWithText("Backups tonight").assertExists()
    }

    @Test
    fun aNoticeChangedWhileItsPanelIsOpenIsReadToo() = runEagerOnMainClock {
        screen()
        stage.notice(notice("a", "Backups tonight"))
        settle()
        openNotice()

        stage.notice(notice("b", "Backups moved to Sunday"))
        settle()

        onNodeWithText("Backups moved to Sunday").assertExists()
        assertEquals(true, stage.state.value.serverNotice?.read)
    }

    @Test
    fun aClearedNoticeClosesItsPanelAndTheNextOneDoesNotOpenIt() = runEagerOnMainClock {
        screen()
        stage.notice(notice("a", "Backups tonight"))
        settle()
        openNotice()
        onNodeWithTag(NOTICE_PANEL_TAG).assertExists()

        stage.notice(null)
        settle()
        onAllNodesWithTag(NOTICE_PANEL_TAG).assertCountEquals(0)

        stage.notice(notice("b", "Backups moved to Sunday"))
        settle()
        onAllNodesWithTag(NOTICE_PANEL_TAG).assertCountEquals(0)
        assertBell(true, unread = true)
    }

    private fun ComposeUiTest.assertPanels(connection: Boolean = false, notice: Boolean = false) {
        onAllNodesWithTag(CONNECTION_PANEL_TAG).assertCountEquals(if (connection) 1 else 0)
        onAllNodesWithTag(NOTICE_PANEL_TAG).assertCountEquals(if (notice) 1 else 0)
    }

    @Test
    fun oneClickSwitchesBetweenTheTwoHeaderPanels() = runEagerOnMainClock {
        screen()
        stage.notice(notice("a", "Backups tonight"))
        stage.connection(Connection.NoNetwork)
        settle(TroubleGrace + 1.seconds)
        openPanel()
        assertPanels(connection = true)

        openNotice()
        assertPanels(notice = true)

        openPanel()
        settle()
        assertPanels(connection = true)
    }

    @Test
    fun aClickOnTheIconOfTheOpenPanelClosesIt() = runEagerOnMainClock {
        screen()
        stage.notice(notice("a", "Backups tonight"))
        settle()
        openNotice()
        assertPanels(notice = true)

        openNotice()
        assertPanels()
    }
}
