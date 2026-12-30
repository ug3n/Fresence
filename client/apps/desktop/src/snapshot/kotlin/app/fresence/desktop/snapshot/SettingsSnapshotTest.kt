package app.fresence.desktop.snapshot

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.Platform
import app.fresence.ui.settings.AppContent
import app.fresence.ui.settings.AppLinks
import app.fresence.ui.settings.DeviceSheet
import app.fresence.ui.settings.DevicesContent
import app.fresence.ui.settings.DevicesEvents
import app.fresence.ui.settings.DevicesUiState
import app.fresence.ui.settings.ProfileContent
import app.fresence.ui.settings.Reconnect
import app.fresence.ui.settings.SettingsContent
import app.fresence.ui.settings.SettingsEvents
import app.fresence.ui.settings.SettingsUiState
import app.fresence.uikit.assertTextsLaidOut
import org.junit.Rule
import kotlin.test.Test

private const val PHONE_WIDTH = 360
private const val PHONE_HEIGHT = 760
private const val FULL_SCROLL = 3
private const val FULL_REACH = 0.6f
private const val NAME = "Name"

@OptIn(ExperimentalTestApi::class)
class SettingsSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    private val platform = SnapshotPlatform()

    @Test
    @Snapshot("client-settings#settings-separate-account-and-device/top-of-settings")
    fun topOfSettings() = settings()

    @Test
    @Snapshot("client-settings#settings-separate-account-and-device/profile-page")
    fun profilePage() = profile(SettingsUi)

    private fun profile(ui: SettingsUiState, check: DesktopComposeUiTest.() -> Unit = TextsLaidOut) =
        rule.screen(PHONE_WIDTH, PHONE_HEIGHT, dark = true, make = { ui }, check = check) { state ->
            ProfileContent(state, SettingsEvents(), platform, onBack = {})
        }

    @Test
    @Snapshot("client-settings#settings-separate-account-and-device/end-of-settings")
    fun endOfSettings() = settings(swipes = FULL_SCROLL)

    @Test
    @Snapshot("wake-up-push#a-sender-asks-for-a-wake")
    fun notificationsDisabled() = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = true,
        make = { SettingsUi.copy(view = checkNotNull(SettingsUi.view).copy(wakeFriends = false)) },
        act = { with(rule) { swipeScroll(FULL_REACH) } },
        check = TextsLaidOut,
    ) { state ->
        AppContent(state, SettingsEvents(), platform, AppLinks(onEnergy = {}, onIntegrations = {}), onBack = {})
    }

    @Test
    @Snapshot("client-settings#settings-separate-account-and-device/rename-from-the-name-row")
    fun renameFromTheNameRow() = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = true,
        make = { SettingsUi },
        act = {
            onNodeWithText(NAME).performClick()
            waitForIdle()
        },
        check = TextsLaidOut,
    ) { initial ->
        var state by remember { mutableStateOf(initial) }
        ProfileContent(state, SettingsEvents(startRename = { state = state.copy(renaming = true) }), platform, onBack = {})
    }

    @Test
    @Snapshot("client-settings#deleting-the-account-says-what-it-does/delete-dialog")
    fun deleteDialog() = profile(SettingsUi.copy(deleting = true), DialogTextsLaidOut)

    @Test
    @Snapshot("client-settings#devices-list-and-device-sheet/devices-list")
    fun devicesList() = devices(DevicesUiWithLaptop)

    @Test
    @Snapshot("client-settings#devices-list-and-device-sheet/another-device")
    fun anotherDevice() = devices(DevicesUiWithLaptop.copy(sheet = DeviceSheet.Shown(Sample.phone)), DialogTextsLaidOut)

    @Test
    @Snapshot("client-settings#devices-list-and-device-sheet/reconnect-a-device")
    fun deviceReconnecting() = reconnect(Reconnect.RUNNING)

    @Test
    @Snapshot("client-settings#devices-list-and-device-sheet/reconnect-a-device")
    fun deviceReconnected() = reconnect(Reconnect.DONE)

    private fun reconnect(step: Reconnect) =
        devices(DevicesUiWithLaptop.copy(sheet = DeviceSheet.Shown(Sample.phone), reconnects = mapOf(Sample.phone to step)), DialogTextsLaidOut)

    @Test
    @Snapshot("client-settings#devices-list-and-device-sheet")
    fun removeDeviceDialog() = devices(DevicesUiWithLaptop.copy(sheet = DeviceSheet.Removing(DevicesUiWithLaptop.view.rows.first { it.id == Sample.phone }))) {
        assertTextsLaidOut(scope = isDialog() and hasAnyDescendant(hasText("Remove Pixel?")))
    }

    @Test
    @Snapshot("client-settings#devices-list-and-device-sheet")
    fun renameInTheDeviceSheet() = devices(DevicesUiWithLaptop.copy(sheet = DeviceSheet.Renaming(Sample.phone)), DialogTextsLaidOut)

    @Test
    @Snapshot("client-settings#devices-list-and-device-sheet/this-device")
    fun thisDevice() = devices(DevicesUiWithLaptop.copy(sheet = DeviceSheet.Shown(Sample.desktop)))

    @Test
    @Snapshot("client-settings#settings-separate-account-and-device/top-of-settings")
    fun dayOneSettings() = settings(
        ui = SettingsUi.copy(view = checkNotNull(SettingsUi.view).copy(rooms = 0, hasFriends = false, deviceNames = listOf("Pixel"))),
        on = object : Platform by platform {
            override val hasHover = false
        },
    )

    private fun settings(swipes: Int = 0, ui: SettingsUiState = SettingsUi, on: Platform = platform) = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = true,
        make = { ui },
        act = { repeat(swipes) { with(rule) { swipeScroll(FULL_REACH) } } },
        check = TextsLaidOut,
    ) { state ->
        SettingsContent(
            state,
            SettingsEvents(),
            on,
            onBack = {},
            onRooms = {},
            onDevices = {},
            onMedia = {},
            onApp = {},
            onProfile = {},
            onAbout = {},
            onWidgets = {},
            onHide = {},
            onView = {},
            hideIsFriendsSee = true,
        )
    }

    private fun devices(ui: DevicesUiState, check: DesktopComposeUiTest.() -> Unit = TextsLaidOut) =
        rule.screen(PHONE_WIDTH, PHONE_HEIGHT, dark = true, make = { ui }, check = check) { state ->
            DevicesContent(state, DevicesEvents(), platform, asDialog = false, onBack = {})
        }
}
