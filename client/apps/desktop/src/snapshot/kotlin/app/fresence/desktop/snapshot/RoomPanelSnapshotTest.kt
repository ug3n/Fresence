package app.fresence.desktop.snapshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.RenderNow
import app.fresence.desktop.RoomsHomeHolders
import app.fresence.desktop.roomsHome
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.QrScanner
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.status.StatusState
import kotlinx.coroutines.CoroutineScope
import kotlinx.datetime.TimeZone
import org.junit.Rule
import java.util.Locale
import kotlin.test.Test
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalTestApi::class)
class RoomPanelSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    private val platform = SnapshotPlatform()

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-menu")
    fun roomPanelWithInvite() = opened(Sample.weekend, dark = true)

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-menu")
    fun roomPanelWithInviteLight() = opened(Sample.weekend, dark = false)

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-menu")
    fun roomPanelMember() = opened(Sample.office, dark = true)

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-menu")
    fun roomPanelMemberLight() = opened(Sample.office, dark = false)

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-menu")
    fun roomPanelInTheOnlyRoom() = opened(Sample.weekend, dark = true, only = true)

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-menu")
    fun roomPanelMemberInTheOnlyRoom() = opened(Sample.office, dark = true, only = true)

    @Test
    @Snapshot("client-rooms-home#a-join-opened-offline-is-remembered/join-on-the-subway")
    fun roomPanelWithAJoinRow() = opened(Sample.weekend, dark = true, pending = listOf(join("Lisbon trip")))

    @Test
    @Snapshot("client-rooms-home#a-join-opened-offline-is-remembered/join-on-the-subway")
    fun roomPanelWithAJoinRowLight() = opened(Sample.weekend, dark = false, pending = listOf(join("Lisbon trip")))

    @Test
    @Snapshot("client-rooms-home#a-join-opened-offline-is-remembered/join-on-the-subway")
    fun roomPanelWithALongNamedJoinRow() = opened(Sample.weekend, dark = true, pending = listOf(join(LONG_ROOM), join("Lisbon trip")))

    @Test
    @Snapshot("client-rooms-home#a-join-opened-offline-is-remembered/join-on-the-subway")
    fun roomPanelWithALongNamedJoinRowLight() = opened(Sample.weekend, dark = false, pending = listOf(join(LONG_ROOM), join("Lisbon trip")))

    @Test
    @Snapshot("client-rooms-home#a-join-opened-offline-is-remembered/join-on-the-subway")
    fun roomPanelWithAJoinRowRu() = opened(Sample.weekend, dark = true, pending = listOf(join("Lisbon trip")), locale = "ru-RU")

    @Test
    @Snapshot("client-rooms-home#a-join-opened-offline-is-remembered/join-on-the-subway")
    fun roomPanelWithAJoinRowRuLight() = opened(Sample.weekend, dark = false, pending = listOf(join("Lisbon trip")), locale = "ru-RU")

    @Test
    @Snapshot("client-rooms-home#a-join-opened-offline-is-remembered/invite-expired-meanwhile")
    fun roomPanelWithARefusedJoinRow() = opened(Sample.weekend, dark = true, pending = listOf(refusedJoin("Lisbon trip"), join("Lisbon trip")))

    @Test
    @Snapshot("client-rooms-home#a-join-opened-offline-is-remembered/invite-expired-meanwhile")
    fun roomPanelWithARefusedJoinRowLight() = opened(Sample.weekend, dark = false, pending = listOf(refusedJoin("Lisbon trip"), join("Lisbon trip")))

    @Test
    @Snapshot("client-rooms-home#a-join-opened-offline-is-remembered/invite-expired-meanwhile")
    fun roomPanelWithARefusedJoinRowRu() = opened(Sample.weekend, dark = true, pending = listOf(refusedJoin("Lisbon trip")), locale = "ru-RU")

    @Test
    @Snapshot("client-rooms-home#a-join-opened-offline-is-remembered/invite-expired-meanwhile")
    fun roomPanelWithARefusedJoinRowRuLight() = opened(Sample.weekend, dark = false, pending = listOf(refusedJoin("Lisbon trip")), locale = "ru-RU")

    private fun join(name: String, state: PendingState = PendingState.Waiting) = PendingWrite(
        PendingKind.Join,
        PendingTarget.Join("https://fresence.example.com/j#$name", Sample.weekend, RoomName(name), RenderNow - 5.minutes),
        state,
    )

    private fun refusedJoin(name: String) = join(name, PendingState.Failed(ClientError.NotAllowed("invite_proof_rejected")))

    private fun opened(room: RoomId, dark: Boolean, only: Boolean = false, pending: List<PendingWrite> = emptyList(), locale: String = "en-US") {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(locale))
        try {
            rule.screen(
                360,
                760,
                dark = dark,
                make = roomsHome(
                    room,
                    edit = { model -> (if (only) model.copy(rooms = model.rooms.filter { it.id == room }) else model).copy(pending = pending) },
                ),
                act = {
                    onNodeWithTag("room_title").performClick()
                    mainClock.advanceTimeBy(1_000)
                },
                check = DialogTextsLaidOut,
            ) { home ->
                RoomsScreen(home.rooms, platform, {}, {}, home.status, {}, {})
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    @Snapshot(SPEC)
    fun roomPanelNewRoomRu() = newRoom(locale = "ru-RU", only = false)

    @Test
    @Snapshot(SPEC)
    fun roomPanelNewRoomInTheOnlyRoomRuLight() = newRoom(locale = "ru-RU", dark = false)

    @Test
    @Snapshot(SPEC)
    fun roomPanelNewRoomComputer() = newRoom(wide = true, only = false)

    @Test
    @Snapshot(SPEC)
    fun roomPanelNewRoomComputerLight() = newRoom(wide = true, dark = false, only = false)

    @Test
    @Snapshot(SPEC)
    fun newRoomDialog() = newRoom(tap = "room_panel_new")

    @Test
    @Snapshot(SPEC)
    fun newRoomDialogLight() = newRoom(tap = "room_panel_new", dark = false)

    @Test
    @Snapshot(SPEC)
    fun newRoomDialogRu() = newRoom(tap = "room_panel_new", locale = "ru-RU")

    @Test
    @Snapshot(SPEC)
    fun newRoomDialogComputer() = newRoom(tap = "room_panel_new", wide = true)

    @Test
    @Snapshot(SPEC)
    fun newRoomDialogOfflineRu() = newRoom(tap = "room_panel_new", typed = "Поездка в Лиссабон", locale = "ru-RU")

    @Test
    @Snapshot(SPEC)
    fun newRoomDialogOfflineComputerLight() = newRoom(tap = "room_panel_new", typed = "Lisbon trip", wide = true, dark = false)

    @Test
    @Snapshot(SPEC)
    fun joinRoomDialog() = joinRoom()

    @Test
    @Snapshot(SPEC)
    fun joinRoomDialogRu() = joinRoom(locale = "ru-RU")

    @Test
    @Snapshot(SPEC)
    fun joinRoomDialogComputer() = joinRoom(wide = true)

    @Test
    @Snapshot(SPEC)
    fun joinRoomDialogWrongTextRu() = joinRoom(locale = "ru-RU", scan = "Сканировать QR")

    @Test
    @Snapshot(SPEC)
    fun joinRoomDialogWrongTextLight() = joinRoom(dark = false, scan = "Scan QR")

    private fun joinRoom(dark: Boolean = true, locale: String = "en-US", wide: Boolean = false, scan: String? = null) = newRoom(
        dark = dark,
        only = false,
        locale = locale,
        wide = wide,
        tap = "room_panel_join",
        scan = scan,
        on = when {
            wide -> platform
            scan != null -> ProseScannerPlatform()
            else -> RoomsHomeSnapshotBase.ScannerPlatform()
        },
    )

    private fun newRoom(
        dark: Boolean = true,
        only: Boolean = true,
        locale: String = "en-US",
        wide: Boolean = false,
        tap: String? = null,
        typed: String? = null,
        scan: String? = null,
        on: Platform = platform,
    ) {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(locale))
        try {
            rule.screen(
                if (wide) 1200 else 360,
                760,
                dark = dark,
                make = { _: CoroutineScope -> offlineHome(only) },
                act = {
                    onNodeWithTag("room_title").performClick()
                    mainClock.advanceTimeBy(1_000)
                    tap?.let {
                        onNodeWithTag(it).performClick()
                        mainClock.advanceTimeBy(1_000)
                    }
                    typed?.let {
                        onNodeWithTag("new_room_name").performTextInput(it)
                        onNodeWithTag("new_room_create").performClick()
                        mainClock.advanceTimeBy(1_000)
                    }
                    scan?.let {
                        onNode(hasContentDescription(it) and hasAnyAncestor(isDialog())).performClick()
                        mainClock.advanceTimeBy(1_000)
                    }
                },
                check = DialogTextsLaidOut,
            ) { home ->
                RoomsScreen(home.rooms, on, {}, {}, home.status, {}, {}, layout = if (wide) LayoutClass.DESKTOP else LayoutClass.PHONE)
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    private fun offlineHome(only: Boolean): RoomsHomeHolders {
        val clock = DemoClock()
        val model = sampleModel(clock.now())
        val sample = SampleAgent(clock, if (only) model.copy(rooms = model.rooms.filter { it.id == Sample.weekend }) else model)
        val offline = object : Agent by sample {
            override suspend fun createRoom(name: String): RoomId = throw ClientError.Offline
        }
        val rooms = RoomsState(offline, clock, awaitedJoin = AwaitedJoin()).also { it.select(Sample.weekend) }
        return RoomsHomeHolders(rooms, StatusState(offline, clock, TimeZone.UTC))
    }
}

private const val SPEC = "client-rooms-home#home-shows-the-current-room/room-menu"

private class ProseScannerPlatform : Platform by SnapshotPlatform() {
    override val qrScanner: QrScanner = object : QrScanner {
        override suspend fun scan(): String = "see you at 8"

        @Composable
        override fun Viewfinder(onText: (String) -> Unit, onUnavailable: () -> Unit, modifier: Modifier) = Unit
    }
}

private const val LONG_ROOM = "The quarterly planning and offsite logistics working group of the whole Lisbon office"
