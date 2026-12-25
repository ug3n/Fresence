package app.fresence.desktop.snapshot

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.RoomsHomeHolders
import app.fresence.desktop.roomsHome
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.Connection
import app.fresence.model.MediaId
import app.fresence.model.NoticeId
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.RoomName
import app.fresence.model.ServerNoticeView
import app.fresence.model.UploadId
import app.fresence.ui.connection.ConnectionPanelHost
import app.fresence.ui.connection.ConnectionPanelLayer
import app.fresence.ui.connection.ConnectionState
import app.fresence.ui.connection.NoticeState
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.uikit.assertInsideWindow
import app.fresence.uikit.assertTextsLaidOut
import kotlinx.coroutines.CoroutineScope
import okio.ByteString.Companion.encodeUtf8
import org.junit.Rule
import java.util.Locale
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

private const val WIDTH = 360
private const val HEIGHT = 760
private const val LARGE_FONT = 1.3f
private const val DESKTOP_WIDTH = 1280
private const val DESKTOP_HEIGHT = 800
private const val OPENED_MS = 1_000L
private const val LONG_ROOM = "The quarterly planning and offsite logistics working group of the whole Lisbon office"
private const val PANEL_TAG = "connection_panel"
private const val ICON_TAG = "connection_icon"
private const val BELL_TAG = "notice_bell"
private const val NOTICE_PANEL_TAG = "notice_panel"
private const val NOTICE_SPEC = "server-notice"
private const val NOTICE_LIMIT = 280
private const val ICON_SPEC = "client-offline#connection-trouble-shows-in-the-header/offline-with-pending-edits"
private const val PANEL_SPEC = "client-offline#connection-trouble-shows-in-the-header/offline-with-pending-edits"
private const val FAILED_SPEC = "client-offline#pending-writes-can-be-retried-or-cancelled/refused-write"

private val Notice = ServerNoticeView(
    NoticeId("n".encodeUtf8()),
    "The server restarts tonight at 23:00 for a backup, about ten minutes.",
    DEMO_START - 5.minutes,
    DEMO_START + 1.hours,
    read = false,
)
private val LongNotice = Notice.copy(
    text = "The server moves to a new machine on Friday evening. Photos and clips sent during the move wait on your phone and go out once it is back. "
        .repeat(3)
        .take(NOTICE_LIMIT),
)

private val Friends = Sample.friends
private val UploadA = PendingTarget.Upload(UploadId("a"), setOf(Friends))
private val UploadB = PendingTarget.Upload(UploadId("b"), setOf(Friends, Sample.bookClub))
private val MediaA = PendingTarget.Media(MediaId("m".encodeUtf8()))
private val StickerA = PendingTarget.Sticker(Friends, null)
private val Rejected = ClientError.Failed("media_rejected")
private val TooBig = ClientError.Limit("media_too_large", null)
private val Waiting = PendingState.Waiting

private fun pending(kind: PendingKind, target: PendingTarget, state: PendingState = Waiting) = PendingWrite(kind, target, state)

private val Few = listOf(
    pending(PendingKind.Photo, UploadA),
    pending(PendingKind.Sticker, StickerA),
    pending(PendingKind.Delete, MediaA),
    pending(PendingKind.Account, PendingTarget.Account),
)
private val PostChange = listOf(
    pending(PendingKind.Audience, MediaA),
    pending(PendingKind.Notify, MediaA),
    pending(PendingKind.Delete, PendingTarget.Media(MediaId("n".encodeUtf8()))),
)
private val Sending = listOf(
    pending(PendingKind.Photo, UploadA, PendingState.Sending(0.6f)),
    pending(PendingKind.Clip, UploadB),
    pending(PendingKind.Account, PendingTarget.Account, PendingState.Sending(0f)),
)
private val Failed = listOf(
    pending(PendingKind.Photo, UploadA, PendingState.Failed(Rejected)),
    pending(PendingKind.Clip, UploadB, PendingState.Failed(TooBig)),
    pending(PendingKind.Account, PendingTarget.Account, PendingState.Failed(ClientError.Limit("too_large", null))),
)
private val OwnStorageFull = listOf(
    pending(PendingKind.Photo, UploadA, PendingState.Held(ClientError.Limit("media_quota", null))),
)
private val Many = listOf(
    pending(PendingKind.Photo, UploadA, PendingState.Sending(0.6f)),
    pending(PendingKind.Photo, UploadB, PendingState.Failed(Rejected)),
    pending(PendingKind.Clip, UploadB),
    pending(PendingKind.Sticker, StickerA),
    pending(PendingKind.Delete, MediaA),
    pending(PendingKind.Account, PendingTarget.Account),
    pending(PendingKind.StickerRemoval, StickerA),
    pending(PendingKind.Avatar, PendingTarget.Avatar("avatar".encodeUtf8())),
    pending(PendingKind.Join, PendingTarget.Join("https://fresence.example.com/j#abc", Sample.weekend, RoomName("Lisbon trip"), DEMO_START - 5.minutes)),
)
private val Long = listOf(
    pending(PendingKind.Delete, MediaA),
    pending(PendingKind.Account, PendingTarget.Account),
    pending(PendingKind.Join, PendingTarget.Join("https://fresence.example.com/j#abc", Sample.weekend, RoomName(LONG_ROOM), DEMO_START - 5.minutes)),
    pending(PendingKind.Photo, UploadA, PendingState.Failed(Rejected)),
)

internal class Holders(val home: RoomsHomeHolders, val host: ConnectionPanelHost) : AutoCloseable {
    override fun close() {
        home.close()
        host.state.close()
    }
}

@OptIn(ExperimentalTestApi::class)
abstract class ConnectionSnapshotBase {
    @get:Rule
    val rule = SnapshotRule("ConnectionSnapshotTest")

    internal val platform = SnapshotPlatform()
    internal val down = Connection.ServerDown(DEMO_START - 40.minutes)

    internal fun holders(retryFails: Boolean, edit: (AppModel) -> AppModel): (CoroutineScope) -> Holders = { scope ->
        val clock = DemoClock()
        val sample = SampleAgent(clock, edit(sampleModel(clock.now())))
        val agent = object : Agent by sample {
            override suspend fun retryPending(write: PendingWrite) = if (retryFails) throw ClientError.Offline else sample.retryPending(write)
        }
        val host = ConnectionPanelHost(ConnectionState(agent, clock, grace = Duration.ZERO, notice = NoticeState(agent)))
        Holders(roomsHome(Friends, edit = edit)(scope), host)
    }

    internal fun shot(
        dark: Boolean,
        open: Boolean = false,
        connection: Connection = Connection.Connected,
        pending: List<PendingWrite> = emptyList(),
        longName: Boolean = false,
        retryFails: Boolean = false,
        fontScale: Float = 1f,
        locale: String = "en-US",
        problem: ClientError? = null,
        width: Int = WIDTH,
        height: Int = HEIGHT,
        notice: ServerNoticeView? = null,
        bell: Boolean = false,
    ) {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(locale))
        try {
            rule.screen(
                width,
                height,
                dark = dark,
                make = holders(retryFails) { model ->
                    val longRoom = RoomName(LONG_ROOM)
                    val named = if (longName) model.copy(rooms = model.rooms.map { if (it.id == Friends) it.copy(name = longRoom) else it }) else model
                    named.copy(connection = connection, pending = pending, syncedAt = DEMO_START - 10.minutes, serverNotice = notice)
                },
                act = { holders ->
                    mainClock.advanceTimeBy(OPENED_MS)
                    problem?.let { holders.host.state.report(it, retry = if (it == ClientError.Offline) ({}) else null) }
                    mainClock.advanceTimeBy(OPENED_MS)
                    if (open) {
                        holders.host.open = true
                        mainClock.advanceTimeBy(OPENED_MS)
                    }
                    if (retryFails) {
                        onAllNodesWithText("Retry")[0].performClick()
                        mainClock.advanceTimeBy(OPENED_MS)
                    }
                    if (bell) {
                        onNodeWithTag(BELL_TAG).performClick()
                        mainClock.advanceTimeBy(OPENED_MS)
                    }
                    assertLaidOut(open, bell)
                    if (notice != null && !open && !bell) assertInsideWindow(hasTestTag(BELL_TAG))
                },
                fontScale = fontScale,
            ) { holders ->
                Box {
                    RoomsScreen(holders.home.rooms, platform, {}, {}, holders.home.status, {}, {}, connection = holders.host)
                    ConnectionPanelLayer(holders.host)
                }
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    private fun DesktopComposeUiTest.assertLaidOut(open: Boolean, bell: Boolean) {
        if (open || bell) {
            val panel = hasTestTag(if (bell) NOTICE_PANEL_TAG else PANEL_TAG)
            assertInsideWindow(panel)
            assertTextsLaidOut(scope = panel)
        } else {
            if (onAllNodes(hasTestTag(ICON_TAG)).fetchSemanticsNodes().isNotEmpty()) assertInsideWindow(hasTestTag(ICON_TAG))
            assertTextsLaidOut()
        }
    }

    internal fun russianLong(dark: Boolean) = shot(dark, open = true, connection = Connection.NoNetwork, pending = Long, longName = true, locale = "ru")
}

@OptIn(ExperimentalTestApi::class)
class ConnectionIconSnapshotTest : ConnectionSnapshotBase() {
    @Test
    @Snapshot(ICON_SPEC)
    fun iconConnecting() = shot(true, connection = Connection.Connecting)

    @Test
    @Snapshot(ICON_SPEC)
    fun iconConnectingLight() = shot(false, connection = Connection.Connecting)

    @Test
    @Snapshot(ICON_SPEC)
    fun iconNoNetwork() = shot(true, connection = Connection.NoNetwork, pending = Few)

    @Test
    @Snapshot(ICON_SPEC)
    fun iconNoNetworkLight() = shot(false, connection = Connection.NoNetwork, pending = Few)

    @Test
    @Snapshot(ICON_SPEC)
    fun iconServerDown() = shot(true, connection = down, pending = Few)

    @Test
    @Snapshot(ICON_SPEC)
    fun iconServerDownLight() = shot(false, connection = down, pending = Few)

    @Test
    @Snapshot(ICON_SPEC)
    fun iconWaiting() = shot(true, pending = Few)

    @Test
    @Snapshot(ICON_SPEC)
    fun iconWaitingLight() = shot(false, pending = Few)

    @Test
    @Snapshot(ICON_SPEC)
    fun iconSending() = shot(true, pending = Sending)

    @Test
    @Snapshot(ICON_SPEC)
    fun iconSendingLight() = shot(false, pending = Sending)

    @Test
    @Snapshot(FAILED_SPEC)
    fun iconFailed() = shot(true, pending = Failed)

    @Test
    @Snapshot(FAILED_SPEC)
    fun iconFailedLight() = shot(false, pending = Failed)

    @Test
    @Snapshot(FAILED_SPEC)
    fun iconOwnStorageFull() = shot(true, pending = OwnStorageFull)

    @Test
    @Snapshot(FAILED_SPEC)
    fun iconOwnStorageFullLight() = shot(false, pending = OwnStorageFull)

    @Test
    @Snapshot(ICON_SPEC)
    fun iconLongRoomName() = shot(true, connection = Connection.NoNetwork, pending = Few, longName = true)

    @Test
    @Snapshot(ICON_SPEC)
    fun iconLongRoomNameLight() = shot(false, connection = Connection.NoNetwork, pending = Few, longName = true)

    @Test
    @Snapshot(ICON_SPEC)
    fun iconRoomErrorWhileConnected() = shot(true, problem = ClientError.Offline)

    @Test
    @Snapshot(ICON_SPEC)
    fun iconRoomErrorWhileConnectedLight() = shot(false, problem = ClientError.Offline)
}

@OptIn(ExperimentalTestApi::class)
class ConnectionPanelSnapshotTest : ConnectionSnapshotBase() {
    @Test
    @Snapshot(PANEL_SPEC)
    fun panelNoNetworkWithPendingRows() = shot(true, open = true, connection = Connection.NoNetwork, pending = Few)

    @Test
    @Snapshot(PANEL_SPEC)
    fun panelNoNetworkWithPendingRowsLight() = shot(false, open = true, connection = Connection.NoNetwork, pending = Few)

    @Test
    @Snapshot(PANEL_SPEC)
    fun panelPostChangeRows() = shot(true, open = true, connection = Connection.NoNetwork, pending = PostChange)

    @Test
    @Snapshot(PANEL_SPEC)
    fun panelPostChangeRowsLight() = shot(false, open = true, connection = Connection.NoNetwork, pending = PostChange)

    @Test
    @Snapshot(PANEL_SPEC)
    fun panelServerDown() = shot(true, open = true, connection = down, pending = Few.take(1))

    @Test
    @Snapshot(PANEL_SPEC)
    fun panelConnecting() = shot(true, open = true, connection = Connection.Connecting)

    @Test
    @Snapshot(PANEL_SPEC)
    fun panelConnectingLight() = shot(false, open = true, connection = Connection.Connecting)

    @Test
    @Snapshot(PANEL_SPEC)
    fun panelSending() = shot(true, open = true, pending = Sending)

    @Test
    @Snapshot(PANEL_SPEC)
    fun panelSendingLight() = shot(false, open = true, pending = Sending)

    @Test
    @Snapshot(FAILED_SPEC)
    fun panelFailedWithRetry() = shot(true, open = true, pending = Failed)

    @Test
    @Snapshot(FAILED_SPEC)
    fun panelFailedWithRetryLight() = shot(false, open = true, pending = Failed)

    @Test
    @Snapshot(FAILED_SPEC)
    fun panelRetryFailed() = shot(true, open = true, pending = Failed, retryFails = true)

    @Test
    @Snapshot(FAILED_SPEC)
    fun panelRetryFailedLight() = shot(false, open = true, pending = Failed, retryFails = true)

    @Test
    @Snapshot(FAILED_SPEC)
    fun panelRetryFailedLargeFont() = shot(true, open = true, pending = Failed, retryFails = true, fontScale = 1.3f)
}

@OptIn(ExperimentalTestApi::class)
class ConnectionPanelEdgeSnapshotTest : ConnectionSnapshotBase() {
    @Test
    @Snapshot(PANEL_SPEC)
    fun panelManyRows() = shot(true, open = true, connection = Connection.NoNetwork, pending = Many)

    @Test
    @Snapshot(PANEL_SPEC)
    fun panelManyRowsLight() = shot(false, open = true, connection = Connection.NoNetwork, pending = Many)

    @Test
    @Snapshot(PANEL_SPEC)
    fun desktopPanelIsCapped() =
        shot(true, open = true, connection = Connection.NoNetwork, pending = Few.take(1), width = DESKTOP_WIDTH, height = DESKTOP_HEIGHT)

    @Test
    @Snapshot(PANEL_SPEC)
    fun panelRoomErrorWhileConnected() = shot(true, open = true, problem = ClientError.Offline)

    @Test
    @Snapshot(PANEL_SPEC)
    fun panelRoomErrorMergedWithNoInternet() = shot(true, open = true, connection = Connection.NoNetwork, problem = ClientError.Offline)

    @Test
    @Snapshot(PANEL_SPEC)
    fun panelRoomErrorMergedWithNoInternetLight() = shot(false, open = true, connection = Connection.NoNetwork, problem = ClientError.Offline)

    @Test
    @Snapshot(PANEL_SPEC)
    fun panelRoomErrorWithoutRetry() = shot(true, open = true, problem = ClientError.Failed("boom"))

    @Test
    @Snapshot(PANEL_SPEC)
    fun panelRoomErrorWithPendingRows() = shot(true, open = true, connection = Connection.NoNetwork, pending = Few.take(2), problem = ClientError.Offline)

    @Test
    @Snapshot(PANEL_SPEC)
    fun panelRoomErrorLargeFont() = shot(true, open = true, connection = Connection.NoNetwork, problem = ClientError.Offline, fontScale = LARGE_FONT)

    @Test
    @Snapshot(PANEL_SPEC)
    fun panelRoomErrorRussianLargeFont() =
        shot(true, open = true, connection = Connection.NoNetwork, problem = ClientError.Offline, fontScale = LARGE_FONT, locale = "ru")

    @Test
    @Snapshot(PANEL_SPEC)
    fun panelRussianLongText() = russianLong(dark = true)

    @Test
    @Snapshot(PANEL_SPEC)
    fun panelRussianLongTextLight() = russianLong(dark = false)
}

@OptIn(ExperimentalTestApi::class)
class ServerNoticeSnapshotTest : ConnectionSnapshotBase() {
    @Test
    @Snapshot(NOTICE_SPEC)
    fun noticeUnread() = shot(true, notice = Notice)

    @Test
    @Snapshot(NOTICE_SPEC)
    fun noticeUnreadLight() = shot(false, notice = Notice)

    @Test
    @Snapshot(NOTICE_SPEC)
    fun noticeOpen() = shot(true, notice = Notice, bell = true)

    @Test
    @Snapshot(NOTICE_SPEC)
    fun noticeOpenLight() = shot(false, notice = Notice, bell = true)

    @Test
    @Snapshot(NOTICE_SPEC)
    fun noticeRead() = shot(true, notice = Notice.copy(read = true))

    @Test
    @Snapshot(NOTICE_SPEC)
    fun noticeReadLight() = shot(false, notice = Notice.copy(read = true))

    @Test
    @Snapshot(NOTICE_SPEC)
    fun noticeLongLargeFont() = shot(true, notice = LongNotice, bell = true, fontScale = LARGE_FONT)

    @Test
    @Snapshot(NOTICE_SPEC)
    fun noticeBesideTroubleIcon() = shot(true, notice = Notice, connection = Connection.NoNetwork, pending = Few, longName = true)

    @Test
    @Snapshot(NOTICE_SPEC)
    fun desktopNoticePanel() = shot(true, notice = Notice, bell = true, width = DESKTOP_WIDTH, height = DESKTOP_HEIGHT)
}
