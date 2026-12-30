package app.fresence.desktop.snapshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.platform.Platform
import app.fresence.ui.settings.AppContent
import app.fresence.ui.settings.AppLinks
import app.fresence.ui.settings.AvatarEditUiState
import app.fresence.ui.settings.AvatarPhase
import app.fresence.ui.settings.AvatarPickFailure
import app.fresence.ui.settings.DeviceAct
import app.fresence.ui.settings.DeviceSheet
import app.fresence.ui.settings.DevicesContent
import app.fresence.ui.settings.DevicesEvents
import app.fresence.ui.settings.HideContent
import app.fresence.ui.settings.HideEvents
import app.fresence.ui.settings.HideRow
import app.fresence.ui.settings.IntegrationKeysEvents
import app.fresence.ui.settings.IntegrationsContent
import app.fresence.ui.settings.LifetimesContent
import app.fresence.ui.settings.ProfileContent
import app.fresence.ui.settings.SettingsEvents
import app.fresence.ui.settings.SettingsRow
import app.fresence.ui.settings.SettingsUiState
import org.junit.Rule
import kotlin.test.Test

private const val W = 360
private const val H = 760
private const val TALL = 1000
private const val LARGE_FONT = 1.3f
private const val REQUIREMENT = "client-settings#settings-separate-account-and-device"

@OptIn(ExperimentalTestApi::class)
class SettingsNoticeSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    private val platform = SnapshotPlatform()
    private val avatarPlatform = object : Platform by SnapshotPlatform() {
        override val photoSources = object : PhotoSources {
            override val sources = listOf(PhotoSource.CAMERA, PhotoSource.GALLERY)
            override suspend fun pick(source: PhotoSource) = "portrait.jpg"
        }
    }

    private fun settings(ui: SettingsUiState, fontScale: Float = 1f, height: Int = H, page: @Composable (SettingsUiState) -> Unit) =
        rule.screen(W, height, dark = true, fontScale = fontScale, make = { ui }, check = TextsLaidOut) { page(it) }

    private fun failed(row: SettingsRow) = SettingsUiOffline.failed(row)

    private val photoUnreadable = SettingsUiOffline.copy(
        avatar = AvatarEditUiState(AvatarPhase.Page(pickFailure = AvatarPickFailure(PhotoSource.GALLERY, unreadable = true))),
    )

    @Composable
    private fun Profile(ui: SettingsUiState, platform: Platform = this.platform) = ProfileContent(ui, SettingsEvents(), platform, onBack = {})

    @Composable
    private fun Lifetimes(ui: SettingsUiState) = LifetimesContent(ui, SettingsEvents(), onBack = {})

    @Composable
    private fun Advanced(ui: SettingsUiState) = AppContent(ui, SettingsEvents(), platform, AppLinks(onEnergy = {}, onIntegrations = {}), onBack = {})

    @Test
    @Snapshot(REQUIREMENT)
    fun profileNameFailed() = settings(failed(SettingsRow.NAME)) { Profile(it) }

    @Test
    @Snapshot(REQUIREMENT)
    fun profileNameFailedLargeFont() = settings(failed(SettingsRow.NAME), LARGE_FONT) { Profile(it) }

    @Test
    @Snapshot(REQUIREMENT)
    fun profileDeleteFailed() = settings(failed(SettingsRow.DELETE)) { Profile(it) }

    @Test
    @Snapshot(REQUIREMENT)
    fun lifetimesFailed() = settings(failed(SettingsRow.LIFETIME)) { Lifetimes(it) }

    @Test
    @Snapshot(REQUIREMENT)
    fun lifetimesFailedLargeFont() = settings(failed(SettingsRow.LIFETIME), LARGE_FONT) { Lifetimes(it) }

    @Test
    @Snapshot(REQUIREMENT)
    fun advancedWakeFailed() = settings(failed(SettingsRow.WAKE)) { Advanced(it) }

    @Test
    @Snapshot(REQUIREMENT)
    fun advancedUpdateFailed() = settings(failed(SettingsRow.UPDATE)) { Advanced(it) }

    @Test
    @Snapshot(REQUIREMENT)
    fun advancedUpdateFailedLargeFont() = settings(failed(SettingsRow.UPDATE), LARGE_FONT) { Advanced(it) }

    @Test
    @Snapshot(REQUIREMENT)
    fun integrationsRemoveFailed() = rule.screen(W, H, dark = true, make = { IntegrationsOwn.removeFailed() }, check = TextsLaidOut) {
        IntegrationsContent(it, IntegrationKeysEvents(), onBack = {})
    }

    @Test
    @Snapshot(REQUIREMENT)
    fun devicesRemoveFailed() = rule.screen(W, H, dark = true, make = { DevicesUi.failed(Sample.phone, DeviceAct.REMOVE) }, check = TextsLaidOut) {
        DevicesContent(it, DevicesEvents(), platform, asDialog = false, onBack = {})
    }

    @Test
    @Snapshot(REQUIREMENT)
    fun devicesRenameFailed() = rule.screen(
        W,
        H,
        dark = true,
        make = { DevicesUi.copy(sheet = DeviceSheet.Shown(Sample.phone)).failed(Sample.phone, DeviceAct.RENAME) },
        check = TextsLaidOut,
    ) { DevicesContent(it, DevicesEvents(), platform, asDialog = false, onBack = {}) }

    @Test
    @Snapshot(REQUIREMENT)
    fun devicesReconnectFailed() = rule.screen(
        W,
        H,
        dark = true,
        make = { DevicesUi.copy(sheet = DeviceSheet.Shown(Sample.phone)).failed(Sample.phone, DeviceAct.RECONNECT) },
        check = DialogTextsLaidOut,
    ) { DevicesContent(it, DevicesEvents(), platform, asDialog = false, onBack = {}) }

    @Test
    @Snapshot(REQUIREMENT)
    fun hideRuleFailed() = rule.screen(W, TALL, dark = true, make = { HideUi.failed(HideRow.WORDS) }, check = TextsLaidOut) {
        HideContent(it, HideEvents(), platform, onBack = {})
    }

    @Test
    @Snapshot(REQUIREMENT)
    fun hideAppsFailed() = rule.screen(W, TALL, dark = true, make = { HideUi.failed(HideRow.HIDDEN_APPS) }, check = TextsLaidOut) {
        HideContent(it, HideEvents(), platform, onBack = {})
    }

    @Test
    @Snapshot(REQUIREMENT)
    fun hideAppsFailedLargeFont() = rule.screen(
        W,
        TALL,
        dark = true,
        fontScale = LARGE_FONT,
        make = { HideUi.failed(HideRow.HIDDEN_APPS) },
        check = TextsLaidOut,
    ) { HideContent(it, HideEvents(), platform, onBack = {}) }

    @Test
    @Snapshot(REQUIREMENT)
    fun avatarPhotoUnreadable() = settings(photoUnreadable) { Profile(it, avatarPlatform) }

    @Test
    @Snapshot(REQUIREMENT)
    fun avatarPhotoUnreadableLargeFont() = settings(photoUnreadable, LARGE_FONT) { Profile(it, avatarPlatform) }
}
