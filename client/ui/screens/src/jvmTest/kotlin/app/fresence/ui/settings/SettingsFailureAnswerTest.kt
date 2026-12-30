package app.fresence.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountContent
import app.fresence.model.AccountLeaving
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.IQAIR
import app.fresence.model.UpdateDownload
import app.fresence.model.Updater
import app.fresence.ui.LeavingAgent
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.InstalledApp
import app.fresence.ui.platform.InstalledApps
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.platform.Platform
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Runner
import app.fresence.uikit.assertInsideWindow
import app.fresence.uikit.assertTextsLaidOut
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val UNREACHABLE = "no connection"
private const val RETRY = "Retry"
private const val LARGE_FONT = 1.3f
private const val SETTLE = 12
private const val NARROW_PHONE = 320

private object AvatarFiles : PhotoSources {
    override val sources = listOf(PhotoSource.GALLERY)

    override suspend fun pick(source: PhotoSource): String? = "/tmp/avatar.png"
}

@OptIn(ExperimentalTestApi::class)
class SettingsFailureAnswerTest : MainClockTest() {
    private val sample = SampleAgent(DemoClock())
    private var failing = true
    private var attempts = 0
    private val offline = object : Agent by sample {
        override val updater = object : Updater {
            override val download = MutableStateFlow<UpdateDownload?>(null)

            override suspend fun update(): String {
                attempts++
                if (failing) throw ClientError.Offline
                return "9.9.9"
            }
        }

        override suspend fun editAccount(basedOn: AccountContent?, edit: (AccountContent) -> AccountContent) {
            if (failing) throw ClientError.Offline
            sample.editAccount(basedOn, edit)
        }

        override suspend fun rename(name: String) {
            if (failing) throw ClientError.Offline
            sample.rename(name)
        }

        override suspend fun editConfig(edit: (fresence.local.v1.Config) -> fresence.local.v1.Config) {
            if (failing) throw ClientError.Offline
            sample.editConfig(edit)
        }

        override suspend fun deleteAccountOnceOnline(code: String?): Unit = throw ClientError.Failed("refused")

        override suspend fun revokeDevice(device: DeviceId) {
            if (failing) throw ClientError.Offline
            sample.revokeDevice(device)
        }

        override suspend fun removeIntegrationKey(provider: String) {
            if (failing) throw ClientError.Offline
            sample.removeIntegrationKey(provider)
        }

        override suspend fun addIntegrationKey(provider: String, key: String) {
            if (failing) throw ClientError.Offline
            sample.addIntegrationKey(provider, key)
        }

        override suspend fun avatarPreview(path: String): ByteArray = throw ClientError.Failed("photo_unreadable")
    }
    private lateinit var runner: Runner
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private fun ComposeUiTest.page(fontScale: Float = 1f, content: @androidx.compose.runtime.Composable () -> Unit) = setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            MaterialTheme {
                WithRunner {
                    runner = LocalRunner.current
                    CompositionLocalProvider(LocalNow provides rememberUpdatedState(DemoClock().now())) { content() }
                }
            }
        }
    }

    private fun settings() = closing(SettingsState(offline, "0.9.0"))

    private fun noPill() = assertNull(runner.notices.shown)

    @Test
    fun copyingTheTagTurnsItsIconIntoACheckInsteadOfACopiedPill() = runOnMainClock {
        val state = settings()
        page { ProfilePage(state, BarePlatform(), onBack = {}) }
        onNodeWithText("Tag").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription("Copied").fetchSemanticsNodes().isNotEmpty() }

        noPill()
    }

    @Test
    fun aFailedRenameTurnsTheNameRowRedWithTheReasonAndRetryAndNoPill() = runOnMainClock {
        val state = settings()
        page { ProfilePage(state, BarePlatform(), onBack = {}) }
        runOnIdle { state.rename("Nika Two") }
        waitForIdle()

        onNode(hasText("Name") and hasText(UNREACHABLE, substring = true)).assertExists()
        onNodeWithText(RETRY).assertExists()
        noPill()
    }

    @Test
    fun retryOnTheNameRowSavesTheNameAndClearsTheRow() = runOnMainClock {
        val state = settings()
        page { ProfilePage(state, BarePlatform(), onBack = {}) }
        runOnIdle { state.rename("Nika Two") }
        waitForIdle()
        failing = false
        onNodeWithText(RETRY).performClick()
        waitForIdle()

        onAllNodesWithText(UNREACHABLE, substring = true).assertCountEquals(0)
        onNodeWithText("Nika Two").assertExists()
    }

    @Test
    fun aFailedDeleteTurnsTheDeleteAccountRowRedWithNoRetryAndTheDialogStaysClosed() = runOnMainClock {
        val state = settings()
        page { ProfilePage(state, BarePlatform(), onBack = {}) }
        runOnIdle {
            state.askDelete()
            state.confirmDelete()
        }
        waitForIdle()

        onNode(hasText("Delete account") and hasText("something went wrong", substring = true)).assertExists()
        onAllNodesWithText(RETRY).assertCountEquals(0)
        onAllNodesWithText("Delete account").assertCountEquals(1)
        noPill()
    }

    @Test
    fun theDeleteAccountRowTellsHowFarTheDeletionIsAndCancelsItWhileItWaits() = runOnMainClock {
        val leaving = LeavingAgent(sample)
        val state = closing(SettingsState(leaving, "0.9.0"))
        page { ProfilePage(state, BarePlatform(), onBack = {}) }

        shows(leaving, AccountLeaving.SENT)
        onNodeWithText("Deleting, waiting for the server").assertExists()
        onAllNodesWithText("Cancel").assertCountEquals(0)
        onAllNodes(hasText("Delete account") and hasClickAction()).assertCountEquals(0)

        shows(leaving, AccountLeaving.WAITING)
        onNodeWithText("Deletes when you're back online. Closing the app cancels it").assertExists()
        onAllNodes(hasText("Delete account") and hasClickAction()).assertCountEquals(0)
        onNodeWithText("Cancel").performClick()
        repeat(SETTLE) { mainClock.advanceTimeByFrame() }
        waitForIdle()

        onNode(hasText("Delete account") and hasText("Leaves every room", substring = true) and hasClickAction()).assertExists()
        noPill()
    }

    private fun ComposeUiTest.shows(agent: LeavingAgent, step: AccountLeaving) {
        runOnIdle { agent.moves(step) }
        repeat(SETTLE) { mainClock.advanceTimeByFrame() }
        waitForIdle()
    }

    @Test
    fun theRussianDeletionStatesFitANarrowPhone() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("ru"))
        try {
            runOnMainClock {
                val leaving = LeavingAgent(sample)
                val state = closing(SettingsState(leaving, "0.9.0"))
                page(LARGE_FONT) { Box(Modifier.width(NARROW_PHONE.dp)) { ProfilePage(state, BarePlatform(), onBack = {}) } }

                AccountLeaving.entries.forEach { step ->
                    shows(leaving, step)
                    val text = if (step == AccountLeaving.WAITING) "Удалим, когда" else "Удаляем, ждем"
                    onNodeWithText(text, substring = true).assertExists()
                    assertTextsLaidOut()
                }
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun aFailedLifetimePickReplacesTheHintWithTheReasonAndRetryThatSendsItAgain() = runOnMainClock {
        val state = settings()
        val pick = app.fresence.ui.room.Lifetime.entries.first { it != state.ui.view?.photo }
        page { LifetimesPage(state, onBack = {}) }
        runOnIdle { state.setLifetime(app.fresence.model.MediaKind.KIND_PHOTO, pick) }
        waitForIdle()

        onNodeWithText(UNREACHABLE, substring = true).assertExists()
        onAllNodesWithText(RETRY).assertCountEquals(1)
        failing = false
        onNodeWithText(RETRY).performClick()
        waitForIdle()

        assertEquals(pick, state.ui.view?.photo)
        onAllNodesWithText(RETRY).assertCountEquals(0)
        onAllNodesWithText(UNREACHABLE, substring = true).assertCountEquals(0)
        noPill()
    }

    @Test
    fun aFailedSharedAppsRowKeepsItsTitleAndRetryWritesTheSameChange() = runOnMainClock {
        val state = closing(HideState(offline))
        page { FriendsSeePage(state, BarePlatform(), onBack = {}) }
        runOnIdle { state.setShownApps(listOf("slack"), true) }
        repeat(SETTLE) { mainClock.advanceTimeByFrame() }
        waitForIdle()

        onNode(hasText("Apps") and hasText("No connection to the server")).assertExists()
        onAllNodesWithText(RETRY).assertCountEquals(1)
        failing = false
        onNodeWithText(RETRY).performClick()
        waitForIdle()

        assertTrue("slack" in state.ui.view.shownApps)
        onAllNodesWithText(RETRY).assertCountEquals(0)
        onAllNodesWithText("No connection to the server").assertCountEquals(0)
    }

    @Test
    fun aFailedSharedMusicRowKeepsItsTitleAndRetryWritesTheSameChange() = runOnMainClock {
        val state = closing(HideState(offline))
        page { FriendsSeePage(state, BarePlatform(), onBack = {}) }
        runOnIdle { state.setPlayers(listOf("custom.player"), true) }
        repeat(SETTLE) { mainClock.advanceTimeByFrame() }
        waitForIdle()

        onNode(hasText("Music") and hasText("No connection to the server")).assertExists()
        onAllNodesWithText(RETRY).assertCountEquals(1)
        failing = false
        onNodeWithText(RETRY).performClick()
        waitForIdle()

        assertTrue("custom.player" in state.ui.view.players)
        onAllNodesWithText(RETRY).assertCountEquals(0)
    }

    @Test
    fun aFailedHiddenAppsRowKeepsItsTitleAndRetryWritesTheSameChange() = runOnMainClock {
        val state = closing(HideState(offline))
        val installed = object : BarePlatform() {
            override val installedApps = object : InstalledApps {
                override suspend fun list() = listOf(InstalledApp("slack", "Slack", null))
            }
        }
        page { HidePage(state, installed, onBack = {}) }
        runOnIdle { state.setApps(listOf("slack"), true) }
        repeat(SETTLE) { mainClock.advanceTimeByFrame() }
        waitForIdle()

        onNode(hasText("Apps") and hasText("No connection to the server")).assertExists()
        onAllNodesWithText(RETRY).assertCountEquals(1)
        failing = false
        onNodeWithText(RETRY).performClick()
        waitForIdle()

        assertTrue("slack" in state.ui.view.apps)
        onAllNodesWithText(RETRY).assertCountEquals(0)
    }

    @Test
    fun aFailedWakeFriendsSwitchTurnsItsRowRedWithTheReason() = runOnMainClock {
        val state = settings()
        page { AdvancedPage(state, BarePlatform(), onBack = {}, onHide = {}, onIntegrations = {}, onView = {}) }
        repeat(SETTLE) { mainClock.advanceTimeByFrame() }
        runOnIdle { state.setWakeFriends(false) }
        waitForIdle()

        onNodeWithText(UNREACHABLE, substring = true).assertExists()
        onAllNodesWithText("Let your notified posts", substring = true).assertCountEquals(0)
        noPill()
    }

    @Test
    fun aFailedUpdateTurnsTheUpdatesRowRedWithRetryThatRunsItAgain() = runOnMainClock {
        val state = settings()
        page { AdvancedPage(state, BarePlatform(), onBack = {}, onHide = {}, onIntegrations = {}, onView = {}) }
        repeat(SETTLE) { mainClock.advanceTimeByFrame() }
        runOnIdle { state.update() }
        waitForIdle()

        onNodeWithText(UNREACHABLE, substring = true).assertExists()
        onNodeWithText(RETRY).performClick()
        waitForIdle()
        assertEquals(2, attempts)
        noPill()
    }

    @Test
    fun theNextSettingsChangeClearsTheFailedRow() = runOnMainClock {
        val state = settings()
        page { AdvancedPage(state, BarePlatform(), onBack = {}, onHide = {}, onIntegrations = {}, onView = {}) }
        repeat(SETTLE) { mainClock.advanceTimeByFrame() }
        runOnIdle { state.setWakeFriends(false) }
        waitForIdle()
        failing = false
        runOnIdle { state.setWakeFriends(false) }
        waitForIdle()

        onAllNodesWithText(UNREACHABLE, substring = true).assertCountEquals(0)
    }

    @Test
    fun leavingThePageForgetsTheFailedRow() = runOnMainClock {
        val state = settings()
        var shown by mutableStateOf(true)
        page { if (shown) ProfilePage(state, BarePlatform(), onBack = {}) }
        runOnIdle { state.rename("Nika Two") }
        waitForIdle()
        runOnIdle { shown = false }
        waitForIdle()

        assertEquals(emptyMap(), state.ui.failed)
    }

    @Test
    fun aFailedProviderRemoveTurnsTheProviderRowRedWithNoRetry() = runOnMainClock {
        val state = closing(IntegrationKeysState(offline))
        page { IntegrationsPage(state, onBack = {}) }
        runOnIdle {
            state.askRemove(IQAIR)
            state.confirmRemove()
        }
        waitForIdle()

        onNodeWithText(UNREACHABLE, substring = true).assertExists()
        onAllNodesWithText(RETRY).assertCountEquals(0)
        noPill()
    }

    @Test
    fun aKeyThatCouldNotBeSavedSaysWhyInTheKeyDialogAndNoPill() = runOnMainClock {
        val state = closing(IntegrationKeysState(offline))
        page { IntegrationsPage(state, onBack = {}) }
        runOnIdle {
            state.connect(IQAIR)
            state.typed("abc123")
            state.save()
        }
        waitForIdle()

        onNodeWithText("No connection to the server", substring = true).assertExists()
        noPill()
    }

    @Test
    fun aFailedDeviceRemoveTurnsThatDeviceRowRedWithNoRetry() = runOnMainClock {
        val state = closing(DevicesState(offline))
        page { DevicesPage(state, BarePlatform(), asDialog = false, onBack = {}) }
        runOnIdle {
            state.open(Sample.phone)
            state.askRemove()
            state.remove()
        }
        waitForIdle()

        onNode(hasText("Pixel") and hasText(UNREACHABLE, substring = true)).assertExists()
        onAllNodesWithText(RETRY).assertCountEquals(0)
        noPill()
    }

    @Test
    fun aFailedDeviceRenameSaysItInTheOpenSheetUnderTheName() = runOnMainClock {
        val state = closing(DevicesState(offline))
        page { DevicesPage(state, BarePlatform(), asDialog = false, onBack = {}) }
        runOnIdle {
            state.open(Sample.phone)
            state.startRename()
            state.rename("Pixel Two")
        }
        waitForIdle()

        onNodeWithText(UNREACHABLE, substring = true).assertExists()
        assertEquals(Sample.phone, state.ui.sheet?.device)
        noPill()
    }

    @Test
    fun aFailedHiddenWordSaysItUnderTheWordsField() = runOnMainClock {
        val state = closing(HideState(offline))
        page { HidePage(state, BarePlatform(), onBack = {}) }
        runOnIdle { state.addRule("payroll") }
        repeat(SETTLE) { mainClock.advanceTimeByFrame() }
        waitForIdle()

        onNodeWithText(UNREACHABLE, substring = true).assertExists()
        noPill()
    }

    @Test
    fun aFailedAppsReasonFitsTheWindowAtTheLargestFontScale() = runOnMainClock {
        val state = closing(HideState(offline))
        val installed = object : BarePlatform() {
            override val installedApps = object : InstalledApps {
                override suspend fun list() = listOf(InstalledApp("slack", "Slack", null))
            }
        }
        page(LARGE_FONT) { HidePage(state, installed, onBack = {}) }
        runOnIdle { state.setApps(listOf("slack"), true) }
        repeat(SETTLE) { mainClock.advanceTimeByFrame() }
        waitForIdle()

        assertInsideWindow(hasText("No connection to the server"))
        assertTextsLaidOut(hasText("No connection to the server"))
    }

    @Test
    fun anUnreadablePhotoTurnsThePickButtonRedNotReadableAndStaysTappable() = runOnMainClock {
        val state = closing(AvatarEditState(offline))
        val picking = object : Platform by BarePlatform() {
            override val photoSources = AvatarFiles
        }
        page { AvatarEdit(state, picking, "Nika", avatar = null, removable = false) }
        runOnIdle {
            state.start()
            state.pick(AvatarFiles, PhotoSource.GALLERY)
        }
        waitForIdle()

        onNode(hasText("Not readable") and androidx.compose.ui.test.hasClickAction()).assertExists()
        onAllNodesWithText("Gallery").assertCountEquals(0)
        assertEquals(emptyList(), state.ui.failures)
        noPill()
    }

    @Test
    fun aFailedWakeFriendsSwitchKeepsItsTitleAndRetryWritesTheSameChange() = runOnMainClock {
        val state = settings()
        page { AdvancedPage(state, BarePlatform(), onBack = {}, onHide = {}, onIntegrations = {}, onView = {}) }
        repeat(SETTLE) { mainClock.advanceTimeByFrame() }
        runOnIdle { state.setWakeFriends(false) }
        waitForIdle()

        onNodeWithText("Wake friends' phones").assertExists()
        onNodeWithText(UNREACHABLE, substring = true).assertExists()
        onNodeWithText(RETRY).assertExists()
        failing = false
        onNodeWithText(RETRY).performClick()
        waitForIdle()

        assertEquals(true, sample.model.value.config.wake_friends_off)
        onAllNodesWithText(RETRY).assertCountEquals(0)
        onAllNodesWithText(UNREACHABLE, substring = true).assertCountEquals(0)
        noPill()
    }

    @Test
    fun aFailedDoNotDisturbSwitchKeepsItsTitleAndRetryWritesTheSameChange() = runOnMainClock {
        val state = closing(HideState(offline))
        val detecting = object : BarePlatform() {
            override val detectsDnd = true
        }
        page { HidePage(state, detecting, onBack = {}) }
        runOnIdle { state.setDetectDnd(false) }
        repeat(SETTLE) { mainClock.advanceTimeByFrame() }
        waitForIdle()

        onNodeWithText("Do not disturb").assertExists()
        onNodeWithText("No connection to the server").assertExists()
        failing = false
        onNodeWithText(RETRY).performClick()
        waitForIdle()

        assertEquals(false, sample.model.value.config.detect_dnd)
        onAllNodesWithText(RETRY).assertCountEquals(0)
        noPill()
    }

    @Test
    fun aFailedViewSwitchOffersRetryOnlyOnItsOwnRowAndRetryWritesTheSameChange() = runOnMainClock {
        val state = closing(ViewState(offline))
        page { ViewPage(state, BarePlatform(), onBack = {}) }
        runOnIdle { state.setSeason(false) }
        repeat(SETTLE) { mainClock.advanceTimeByFrame() }
        waitForIdle()

        onNodeWithText("Holiday").assertExists()
        onNodeWithText("No connection to the server").assertExists()
        onAllNodesWithText("No connection to the server").assertCountEquals(1)
        onAllNodesWithText(RETRY).assertCountEquals(1)
        failing = false
        onNodeWithText(RETRY).performClick()
        waitForIdle()

        assertEquals(false, state.ui.view.season)
        onAllNodesWithText(RETRY).assertCountEquals(0)
        noPill()
    }

    @Test
    fun aFailedSwitchThatIsNotOfflineKeepsTheReasonWithoutRetry() = runOnMainClock {
        val denying = object : Agent by sample {
            override suspend fun editConfig(edit: (fresence.local.v1.Config) -> fresence.local.v1.Config) = throw ClientError.Failed("broken")
        }
        val state = closing(ViewState(denying))
        page { ViewPage(state, BarePlatform(), onBack = {}) }
        runOnIdle { state.setSeason(!state.ui.view.season) }
        repeat(SETTLE) { mainClock.advanceTimeByFrame() }
        waitForIdle()

        onNodeWithText("Holiday").assertExists()
        onNodeWithText("Something went wrong", substring = true).assertExists()
        onAllNodesWithText(RETRY).assertCountEquals(0)
    }
}
