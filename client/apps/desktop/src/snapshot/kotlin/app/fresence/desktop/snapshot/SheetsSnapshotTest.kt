package app.fresence.desktop.snapshot

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.devicesState
import app.fresence.desktop.invalidJoinState
import app.fresence.desktop.joinState
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.ui.media.PostState
import app.fresence.ui.media.SendSheet
import app.fresence.ui.onboarding.LinkDeviceSheet
import app.fresence.ui.onboarding.LinkDeviceState
import app.fresence.ui.onboarding.LinkRole
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.SampleImages
import app.fresence.ui.rooms.InviteLinkSheet
import app.fresence.ui.rooms.InviteShelf
import app.fresence.ui.rooms.InviteState
import app.fresence.ui.rooms.JoinSheet
import app.fresence.ui.settings.DevicesPage
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DESKTOP_WIDTH = 1920
private const val DESKTOP_HEIGHT = 1080
private const val SMALL_WIDTH = 1366
private const val SMALL_HEIGHT = 768
private const val PHONE_WIDTH = 390
private const val PHONE_HEIGHT = 844
private const val SPEC = "client-desktop#sheets-open-as-dialogs/other-sheets-on-a-desktop"
private const val SEND_SPEC = "client-desktop#sheets-open-as-dialogs/send-photo-on-a-desktop"
private const val DEFAULT_WINDOW_WIDTH = 784
private const val DEFAULT_WINDOW_HEIGHT = 561
private const val INVITE_SPEC = "client-desktop#sheets-open-as-dialogs/invite-on-a-desktop"
private const val REFUSED_SPEC = "client-rooms-home#invite-link-opens-a-join-preview/refused-invite"
private const val DEVICE_LINK_SPEC = "client-settings#a-device-link-opens-a-confirm-sheet/phone-camera-opens-the-link"

@OptIn(ExperimentalTestApi::class)
class SheetsSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    @Test
    @Snapshot(SPEC)
    fun joinOnDesktop() = join(DESKTOP_WIDTH, DESKTOP_HEIGHT)

    @Test
    @Snapshot(SPEC)
    fun joinOnSmallDesktop() = join(SMALL_WIDTH, SMALL_HEIGHT)

    @Test
    @Snapshot(SPEC)
    fun joinWithLongNamesOnDesktop() = rule.screen(
        DESKTOP_WIDTH,
        DESKTOP_HEIGHT,
        dark = true,
        make = joinState("Saturday football and beers with everyone from the old office", "Bartholomew Montgomery-Featherstonehaugh"),
        check = TextsLaidOut,
    ) { JoinSheet(it, rule.platform, onLeave = {}) }

    @Test
    @Snapshot(REFUSED_SPEC)
    fun joinThatFailedOffersRetry() = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = true,
        make = joinState("Weekend", "Theo", ClientError.Failed("internal")),
        check = TextsLaidOut,
    ) { JoinSheet(it, rule.platform, onLeave = {}) }

    @Test
    @Snapshot(REFUSED_SPEC)
    fun joinWithAnExpiredInviteOnlyCloses() = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = false,
        make = joinState("Weekend", "Theo", ClientError.NotAllowed("invite_expired")),
        check = TextsLaidOut,
    ) { JoinSheet(it, rule.platform, onLeave = {}) }

    @Test
    @Snapshot(REFUSED_SPEC)
    fun joinFromALinkThatIsNotAnInvite() = rule.screen(PHONE_WIDTH, PHONE_HEIGHT, dark = true, make = invalidJoinState(), check = TextsLaidOut) {
        JoinSheet(it, rule.platform, onLeave = {})
    }

    @Test
    @Snapshot(SPEC)
    fun deviceOnDesktop() = rule.screen(
        DESKTOP_WIDTH,
        DESKTOP_HEIGHT,
        dark = true,
        make = { scope -> devicesState()(scope).also { it.open(it.ui.view.rows.first().id) } },
        check = TextsLaidOut,
    ) { state -> DevicesPage(state, rule.platform, asDialog = true, onBack = null) }

    @Test
    @Snapshot(SPEC)
    fun theDeviceDialogHasNoCloseButtonAndClosesOnEscape() = rule.screen(
        DESKTOP_WIDTH,
        DESKTOP_HEIGHT,
        dark = true,
        make = { scope -> devicesState()(scope).also { it.open(it.ui.view.rows.first().id) } },
        act = { state ->
            onAllNodesWithText("Close").assertCountEquals(0)
            onNodeWithContentDescription("Rename").performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
            assertNull(state.ui.sheet)
        },
        capture = false,
    ) { state -> DevicesPage(state, rule.platform, asDialog = true, onBack = null) }

    @Test
    @Snapshot(SEND_SPEC)
    fun sendPhotoDialogOnDesktop() =
        rule.screen(DESKTOP_WIDTH, DESKTOP_HEIGHT, dark = true, make = ::sendState, check = TextsLaidOut) { SendSheet(it, it.ui, desktop = true) }

    @Test
    @Snapshot(SEND_SPEC)
    fun theSendPhotoDialogClosesByItsOwnControl() = rule.screen(
        DESKTOP_WIDTH,
        DESKTOP_HEIGHT,
        dark = true,
        make = ::sendState,
        act = { post ->
            onNodeWithText("Cancel").performClick()
            waitForIdle()
            assertNull(post.ui.pending)
        },
        capture = false,
    ) { SendSheet(it, it.ui, desktop = true) }

    @Test
    @Snapshot(INVITE_SPEC)
    fun inviteDialogOnDesktop() = rule.screen(
        DESKTOP_WIDTH,
        DESKTOP_HEIGHT,
        dark = true,
        make = ::inviteState,
        check = TextsLaidOut,
    ) { InviteLinkSheet(it, rule.platform, onDismiss = {}) }

    @Test
    @Snapshot(INVITE_SPEC)
    fun inviteInTheDefaultWindow() = rule.screen(
        DEFAULT_WINDOW_WIDTH,
        DEFAULT_WINDOW_HEIGHT,
        dark = true,
        make = ::inviteState,
        act = { onAllNodesWithText("Other")[0].performClick() },
        check = TextsLaidOut,
    ) { InviteLinkSheet(it, rule.platform, onDismiss = {}) }

    @Test
    @Snapshot(INVITE_SPEC)
    fun theInviteDialogHasNoCloseButtonAndClosesOnEscape() {
        var dismissed = false
        rule.screen(
            DESKTOP_WIDTH,
            DESKTOP_HEIGHT,
            dark = true,
            make = ::inviteState,
            act = {
                onAllNodesWithText("Close").assertCountEquals(0)
                onNodeWithText("Copy link").performKeyInput { pressKey(Key.Escape) }
                waitForIdle()
                assertTrue(dismissed)
            },
            capture = false,
        ) { InviteLinkSheet(it, rule.platform, onDismiss = { dismissed = true }) }
    }

    private fun sendState(scope: CoroutineScope): PostState {
        val clock = DemoClock()
        val agent = SampleAgent(clock)
        runBlocking { agent.setRoomName(Sample.weekend, "Saturday football and beers") }
        return PostState(agent, Sample.friends, clock, rule.platform.photoSources).also { post ->
            post.prepare(LocalFile(SampleImages.ferrisWheel.uri), Kind.KIND_PHOTO)
            post.toggle(Sample.weekend)
        }
    }

    private fun inviteState(scope: CoroutineScope): InviteState {
        val clock = DemoClock()
        return InviteState(SampleAgent(clock), Sample.friends, InviteShelf(clock))
    }

    @Test
    @Snapshot(DEVICE_LINK_SPEC)
    fun deviceLinkOnPhone() = deviceLink(PHONE_WIDTH, PHONE_HEIGHT, dark = true)

    @Test
    @Snapshot(DEVICE_LINK_SPEC)
    fun deviceLinkOnPhoneLight() = deviceLink(PHONE_WIDTH, PHONE_HEIGHT, dark = false)

    @Test
    @Snapshot(SPEC)
    fun deviceLinkOnDesktop() = deviceLink(SMALL_WIDTH, SMALL_HEIGHT, dark = true)

    @Test
    @Snapshot(DEVICE_LINK_SPEC)
    fun deviceLinkThatIsNoCode() = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = true,
        make = { LinkDeviceState(SampleAgent(DemoClock()), LinkRole.ExistingDevice, "https://fresence.ug3n.com/link#AAAA").also { it.add() } },
        check = TextsLaidOut,
    ) { LinkDeviceSheet(it, rule.platform, onDismiss = {}) }

    private fun deviceLink(width: Int, height: Int, dark: Boolean) = rule.screen(
        width,
        height,
        dark = dark,
        make = { LinkDeviceState(SampleAgent(DemoClock()), LinkRole.ExistingDevice, sampleDeviceCode()) },
        check = TextsLaidOut,
    ) { LinkDeviceSheet(it, rule.platform, onDismiss = {}) }

    private fun join(width: Int, height: Int) =
        rule.screen(width, height, dark = true, make = joinState("Weekend", "Theo"), check = TextsLaidOut) { JoinSheet(it, rule.platform, onLeave = {}) }
}
