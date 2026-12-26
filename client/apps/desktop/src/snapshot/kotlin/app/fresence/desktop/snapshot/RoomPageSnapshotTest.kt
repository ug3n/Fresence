package app.fresence.desktop.snapshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.IdleSharing
import app.fresence.desktop.ROOM_NAME
import app.fresence.desktop.roomPageState
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.InviteSeq
import app.fresence.model.RoomId
import app.fresence.model.toWire
import app.fresence.model.withRoomIncognito
import app.fresence.ui.connection.ConnectionState
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.Sharing
import app.fresence.ui.rooms.RoomPagePanel
import app.fresence.ui.rooms.RoomPageScreen
import app.fresence.ui.rooms.RoomPageState
import fresence.content.v1.Incognito
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import java.util.Locale
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

private const val PHONE_WIDTH = 360
private const val PHONE_HEIGHT = 760
private const val PANEL_WIDTH = 420
private const val PANEL_HEIGHT = 700
private const val DESKTOP_WIDTH = 1920
private const val DESKTOP_HEIGHT = 1080
private const val SMALL_WIDTH = 1366
private const val SMALL_HEIGHT = 768
private const val SHORT_REACH = 0.3f
private const val FULL_SCROLL = 3
private const val FULL_REACH = 0.6f
private const val LARGE_FONT = 1.3f
private const val OTHER_NAME = "Porto trip"
private const val SETTLE_MS = 1_000L

private class SharingPhone : Platform by SnapshotPlatform() {
    override val sharing: Sharing = IdleSharing
}

private class Unreachable(private val on: Agent) : Agent by on {
    override suspend fun editConfig(edit: (Config) -> Config) = throw ClientError.Offline

    override suspend fun setRoomName(room: RoomId, name: String) = throw ClientError.Offline

    override suspend fun kick(room: RoomId, account: AccountId) = throw ClientError.Offline

    override suspend fun leave(room: RoomId) = throw ClientError.Offline

    override suspend fun revokeInvite(room: RoomId, invite: InviteSeq) = throw ClientError.Offline

    override suspend fun invite(room: RoomId, maxUses: Int, ttl: Duration): String = throw ClientError.Offline
}

private class FailedPage(val state: RoomPageState, val connection: ConnectionState) : AutoCloseable {
    override fun close() {
        state.close()
        connection.close()
    }
}

private fun RoomPageState.confirmRemoval(account: AccountId) {
    askRemove(account)
    confirmRemove()
}

private fun failedPage(fail: (RoomPageState) -> Unit): (CoroutineScope) -> FailedPage = {
    val clock = DemoClock()
    val sample = SampleAgent(clock)
    runBlocking { sample.setRoomName(Sample.friends, ROOM_NAME) }
    val agent = Unreachable(sample)
    val state = RoomPageState(agent, Sample.friends, clock)
    FailedPage(state, ConnectionState(agent, clock)).also { fail(state) }
}

@OptIn(ExperimentalTestApi::class)
class RoomPageSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    private val platform = SharingPhone()

    @Test
    @Snapshot("client-room-page#room-page-lists-members/admin-opens-the-page")
    fun adminOpensThePage() = phone(roomPageState())

    @Test
    @Snapshot("client-room-page#room-page-lists-members")
    fun renameInTheTitle() = phone(roomPageState { it.startRename() })

    @Test
    @Snapshot("client-room-page#room-page-lists-members")
    fun renameOffline() = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = true,
        make = failedPage {
            it.startRename()
            it.rename("Porto")
        },
        check = TextsLaidOut,
    ) { RoomPageScreen(it.state, platform, onBack = {}, connection = it.connection) }

    @Test
    @Snapshot("client-room-page#room-page-lists-members/scrolled-page")
    fun scrolledPage() = phone(roomPageState(), swipes = 1, reach = SHORT_REACH)

    @Test
    @Snapshot("client-room-page#mute-and-incognito-tiles/tiles-off")
    fun tilesOff() = phone(roomPageState())

    @Test
    @Snapshot("client-room-page#mute-and-incognito-tiles/both-on")
    fun tilesOn() = phone(roomPageState(prepare = ::muteAndHide))

    @Test
    @Snapshot("client-room-page#mute-and-incognito-tiles")
    fun tilesPanel() = rule.screen(PANEL_WIDTH, PANEL_HEIGHT, dark = true, make = roomPageState(prepare = ::muteAndHide), check = TextsLaidOut) { state ->
        RoomPagePanel(state, platform, onBack = {})
    }

    @Test
    @Snapshot("client-room-page#mute-and-incognito-tiles/incognito-sheet")
    fun incognitoSheet() = phone(roomPageState { it.openIncognito() }, check = DialogTextsLaidOut)

    @Test
    @Snapshot("client-room-page#mute-and-incognito-tiles/member-view")
    fun memberTiles() = phone(roomPageState(Sample.office, name = null))

    @Test
    @Snapshot("client-room-page#member-actions-open-from-the-row/member-sheet")
    fun memberSheet() = phone(roomPageState { it.openMember(Sample.theo) }, check = DialogTextsLaidOut)

    @Test
    @Snapshot("client-room-page#member-actions-open-from-the-row/member-sheet")
    fun adminSheetOfAnAdmin() = phone(roomPageState { it.openMember(Sample.maya) }, check = DialogTextsLaidOut)

    @Test
    @Snapshot("client-room-page#member-actions-open-from-the-row/friend-sheet")
    fun friendSheet() = phone(roomPageState(Sample.office, name = null) { it.openMember(Sample.anton) }, check = DialogTextsLaidOut)

    @Test
    @Snapshot("client-room-page#member-actions-open-from-the-row/own-row")
    fun ownRow() = phone(roomPageState(Sample.office, name = null) { it.openMember(Sample.me) }, check = SheetTextsLaidOut)

    @Test
    @Snapshot("client-room-page#remove-can-ban/remove-dialog")
    fun removeDialog() = phone(roomPageState { it.askRemove(Sample.theo) }, check = DialogTextsLaidOut)

    @Test
    @Snapshot("client-room-page#admins-manage-invites-and-removed-accounts")
    fun revokeDialog() = phone(roomPageState { it.askRevoke(it.ui.page!!.invites.first().seq) }, check = DialogTextsLaidOut)

    @Test
    @Snapshot("client-room-page#admins-manage-invites-and-removed-accounts")
    fun leaveDialog() = phone(roomPageState { it.askLeave() }, check = DialogTextsLaidOut)

    @Test
    @Snapshot("client-room-page#admins-manage-invites-and-removed-accounts/admin-sections")
    fun adminSections() = phone(roomPageState(), swipes = FULL_SCROLL)

    @Test
    @Snapshot("client-room-page#admins-manage-invites-and-removed-accounts/member-view")
    fun memberView() = phone(roomPageState(Sample.office, name = null), swipes = FULL_SCROLL)

    @Test
    @Snapshot("client-room-page#invite-sheet-shares-a-link-at-once/default-invite")
    fun defaultInvite() = phone(roomPageState { it.openInvite() }, check = DialogTextsLaidOut)

    @Test
    @Snapshot("client-room-page#invite-sheet-shares-a-link-at-once/options-open")
    fun optionsOpen() = phone(
        roomPageState {
            it.openInvite()
            it.invite?.toggleOptions()
        },
        check = DialogTextsLaidOut,
    )

    @Test
    @Snapshot("client-room-page#invite-sheet-shares-a-link-at-once/custom-options")
    fun customOptions() = phone(
        roomPageState {
            it.openInvite()
            it.invite?.toggleOptions()
            it.invite?.setUses(12, custom = true)
            it.invite?.setDays(14, custom = true)
        },
        check = DialogTextsLaidOut,
    )

    @Test
    @Snapshot("client-desktop#sheets-open-as-dialogs/invite-on-a-desktop")
    fun inviteOnDesktop() = desktop(roomPageState { it.openInvite() })

    @Test
    @Snapshot("client-desktop#sheets-open-as-dialogs/invite-on-a-desktop")
    fun inviteOptionsOnSmallDesktop() = desktop(
        roomPageState {
            it.openInvite()
            it.invite?.setUses(12, custom = true)
        },
        SMALL_WIDTH,
        SMALL_HEIGHT,
    )

    @Test
    @Snapshot("client-desktop#sheets-open-as-dialogs/incognito-durations-on-a-desktop")
    fun incognitoPopoverOnDesktop() = desktop(roomPageState(), act = { onNodeWithText("Incognito").performMouseInput { click() } }, check = DialogTextsLaidOut)

    @Test
    @Snapshot("client-desktop#sheets-open-as-dialogs/incognito-durations-on-a-desktop")
    fun incognitoPopoverWhileHidden() = desktop(
        roomPageState(prepare = ::muteAndHide),
        act = { onNodeWithText("Incognito").performMouseInput { click() } },
        check = DialogTextsLaidOut,
    )

    @Test
    @Snapshot("client-room-page#mute-and-incognito-tiles/tiles-off")
    fun muteTileFailedOffline() = failed({ it.setMuted(true) })

    @Test
    @Snapshot("client-room-page#mute-and-incognito-tiles/tiles-off")
    fun muteTileFailedOfflineLargeFont() = failed({ it.setMuted(true) }, fontScale = LARGE_FONT)

    @Test
    @Snapshot("client-room-page#mute-and-incognito-tiles/tiles-off")
    fun muteTileFailedOfflineRussianLargeFont() = failed({ it.setMuted(true) }, fontScale = LARGE_FONT, locale = "ru")

    @Test
    @Snapshot("client-room-page#member-actions-open-from-the-row/member-sheet")
    fun memberRowFailedOffline() = failed({ it.confirmRemoval(Sample.theo) })

    @Test
    @Snapshot("client-room-page#member-actions-open-from-the-row/member-sheet")
    fun memberRowFailedOfflineLargeFont() = failed({ it.confirmRemoval(Sample.theo) }, fontScale = LARGE_FONT)

    @Test
    @Snapshot("client-room-page#member-actions-open-from-the-row/member-sheet")
    fun memberRowFailedOfflineRussianLargeFont() = failed({ it.confirmRemoval(Sample.theo) }, fontScale = LARGE_FONT, locale = "ru")

    @Test
    @Snapshot("client-room-page#invite-sheet-shares-a-link-at-once/default-invite")
    fun inviteOffline() = failed({ it.openInvite() }, check = DialogTextsLaidOut)

    @Test
    @Snapshot("client-room-page#invite-sheet-shares-a-link-at-once/default-invite")
    fun inviteOfflineRussianLargeFont() = failed({ it.openInvite() }, check = DialogTextsLaidOut, fontScale = LARGE_FONT, locale = "ru")

    @Test
    @Snapshot("client-room-page#room-page-lists-members/admin-opens-the-page")
    fun leaveRowFailedOfflineRussianLargeFont() = failed({ it.leave() }, swipes = FULL_SCROLL, fontScale = LARGE_FONT, locale = "ru")

    @Test
    @Snapshot("client-room-page#room-page-lists-members/admin-opens-the-page")
    fun pageErrorOnTheConnectionIcon() = failed({ it.rename(OTHER_NAME) })

    @Test
    @Snapshot("client-room-page#room-page-lists-members/admin-opens-the-page")
    fun pageErrorPanelOpen() = failed({ it.rename(OTHER_NAME) }, open = true)

    @Test
    @Snapshot("client-room-page#room-page-lists-members/admin-opens-the-page")
    fun pageErrorPanelOpenLargeFont() = failed({ it.rename(OTHER_NAME) }, open = true, fontScale = LARGE_FONT)

    @Test
    @Snapshot("client-room-page#room-page-lists-members/admin-opens-the-page")
    fun pageErrorPanelOpenRussianLargeFont() = failed({ it.rename(OTHER_NAME) }, open = true, fontScale = LARGE_FONT, locale = "ru")

    private fun failed(
        fail: (RoomPageState) -> Unit,
        open: Boolean = false,
        swipes: Int = 0,
        fontScale: Float = 1f,
        locale: String = "en-US",
        check: DesktopComposeUiTest.() -> Unit = if (open) DialogTextsLaidOut else TextsLaidOut,
    ) {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(locale))
        try {
            rule.screen(
                PHONE_WIDTH,
                PHONE_HEIGHT,
                dark = true,
                fontScale = fontScale,
                make = failedPage(fail),
                act = {
                    mainClock.advanceTimeBy(SETTLE_MS)
                    repeat(swipes) { with(rule) { swipeScroll(FULL_REACH) } }
                    if (open) {
                        onNodeWithContentDescription(if (locale == "ru") "Связь и отправка" else "Connection and sending").performClick()
                        mainClock.advanceTimeBy(SETTLE_MS)
                    }
                },
                check = check,
            ) { page ->
                RoomPageScreen(page.state, platform, onBack = {}, connection = page.connection)
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    private suspend fun muteAndHide(agent: SampleAgent) {
        agent.editConfig { it.copy(muted_rooms = listOf(Sample.friends.bytes.hex())) }
        val now = DemoClock().now()
        agent.editAccount(null) { it.withRoomIncognito(Sample.friends, Incognito(until = (now + 1.hours).toWire()), now) }
    }

    private fun desktop(
        make: (CoroutineScope) -> RoomPageState,
        width: Int = DESKTOP_WIDTH,
        height: Int = DESKTOP_HEIGHT,
        act: DesktopComposeUiTest.(RoomPageState) -> Unit = {},
        check: DesktopComposeUiTest.() -> Unit = TextsLaidOut,
    ) = rule.screen(width, height, dark = true, make = make, act = act, check = check) { state ->
        Box(Modifier.fillMaxSize().padding(12.dp), Alignment.CenterEnd) { RoomPagePanel(state, platform, onBack = {}) }
    }

    private fun phone(
        make: (CoroutineScope) -> RoomPageState,
        swipes: Int = 0,
        reach: Float = FULL_REACH,
        check: DesktopComposeUiTest.() -> Unit = TextsLaidOut,
    ) = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = true,
        make = make,
        act = { repeat(swipes) { with(rule) { swipeScroll(reach) } } },
        check = check,
    ) { state ->
        RoomPageScreen(state, platform, onBack = {})
    }
}
