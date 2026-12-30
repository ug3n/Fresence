package app.fresence.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.CropRect
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.offer.OfferTicket
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.AppOnly
import app.fresence.ui.platform.InstalledApp
import app.fresence.ui.platform.InstalledApps
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Runner
import app.fresence.uikit.assertInsideWindow
import app.fresence.uikit.assertTextsLaidOut
import fresence.content.v1.DeviceKind
import fresence.local.v1.Config
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import okio.ByteString
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val UNREACHABLE = "No connection to the server"
private const val RETRY = "Retry"
private const val SEASON_HINT = "Snow, holiday stickers and the wreath icon around New Year"
private const val DND_HINT = "Shown while the phone is silent"
private const val NOT_SAVED = "Not saved"
private const val PHOTO_TOO_LARGE = "Photo too large"
private const val APP_ONLY = "In the app only"
private const val LARGE_FONT = 1.3f

private class Dnd : BarePlatform() {
    override val detectsDnd = true
}

private object Demo : BarePlatform() {
    override val appOnly = AppOnly.entries.toSet()
}

private object Files : PhotoSources {
    override val sources = listOf(PhotoSource.FILE)

    override suspend fun pick(source: PhotoSource): String? = "/tmp/avatar.png"
}

@OptIn(ExperimentalTestApi::class)
class SettingsAnswerTest : MainClockTest() {
    private val sample = SampleAgent(DemoClock())
    private var failing = true
    private var avatarFails = true
    private var avatarError: ClientError = ClientError.Offline
    private val agent = object : Agent by sample {
        override suspend fun editConfig(edit: (Config) -> Config) {
            if (failing) throw ClientError.Offline
            sample.editConfig(edit)
        }

        override suspend fun setAvatar(room: app.fresence.model.RoomId?, image: ByteString) {
            if (avatarFails) throw avatarError
            sample.setAvatar(room, image)
        }
    }
    private lateinit var runner: Runner

    private fun ComposeUiTest.page(fontScale: Float = 1f, content: @Composable () -> Unit) = setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            MaterialTheme {
                WithRunner {
                    runner = LocalRunner.current
                    content()
                }
            }
        }
    }

    @Test
    fun aFailedHolidayLookChangeShowsItsReasonInPlaceOfTheRowHintWithNoPill() = runOnMainClock {
        val state = closing(ViewState(agent))
        page { ViewPage(state, BarePlatform(), onBack = {}) }
        onAllNodes(isToggleable())[0].performClick()
        waitForIdle()

        onNodeWithText(UNREACHABLE, substring = true).assertExists()
        onAllNodesWithText(SEASON_HINT).assertCountEquals(0)
        assertNull(runner.notices.shown)
    }

    @Test
    fun aRetriedHolidayLookChangeClearsTheFailedRow() = runOnMainClock {
        val state = closing(ViewState(agent))
        page { ViewPage(state, BarePlatform(), onBack = {}) }
        onAllNodes(isToggleable())[0].performClick()
        waitForIdle()
        failing = false
        onNodeWithText(RETRY).performClick()
        waitForIdle()

        onAllNodesWithText(UNREACHABLE, substring = true).assertCountEquals(0)
        onNodeWithText(SEASON_HINT).assertExists()
    }

    @Test
    fun aFailedMusicChangeMarksTheMusicRowOnly() = runOnMainClock {
        val state = closing(HideState(agent))
        page { FriendsSeePage(state, Dnd(), onBack = {}) }
        runOnIdle { state.setPlayers(listOf("com.spotify.music"), false) }
        mainClock.advanceTimeByFrame()
        waitForIdle()

        onNode(hasText("Music") and hasText(UNREACHABLE, substring = true)).assertExists()
        onAllNodes(hasText("Apps") and hasText(UNREACHABLE, substring = true)).assertCountEquals(0)
        onAllNodesWithText(UNREACHABLE, substring = true).assertCountEquals(1)
        onNodeWithText(DND_HINT, substring = true).assertExists()
        assertNull(runner.notices.shown)
    }

    @Test
    fun aFailedAppsChangeMarksTheAppsRowOnly() = runOnMainClock {
        val state = closing(HideState(agent))
        page { FriendsSeePage(state, Dnd(), onBack = {}) }
        runOnIdle { state.setShownApps(listOf("com.strava"), true) }
        mainClock.advanceTimeByFrame()
        waitForIdle()

        onNode(hasText("Apps") and hasText(UNREACHABLE, substring = true)).assertExists()
        onAllNodes(hasText("Music") and hasText(UNREACHABLE, substring = true)).assertCountEquals(0)
        onAllNodesWithText(UNREACHABLE, substring = true).assertCountEquals(1)
        assertNull(runner.notices.shown)
    }

    @Test
    fun aFailedDoNotDisturbChangeReplacesItsHint() = runOnMainClock {
        val state = closing(HideState(agent))
        page { FriendsSeePage(state, Dnd(), onBack = {}) }
        runOnIdle { state.setDetectDnd(true) }
        mainClock.advanceTimeByFrame()
        waitForIdle()

        onNodeWithText(UNREACHABLE, substring = true).assertExists()
        onAllNodesWithText(DND_HINT, substring = true).assertCountEquals(0)
        assertNull(runner.notices.shown)
    }

    @Test
    fun anAppAddedFromTheAppsZoneOfWhatFriendsSeeIsShared() = runOnMainClock {
        failing = false
        val state = closing(HideState(agent))
        val installed = object : BarePlatform() {
            override val installedApps = object : InstalledApps {
                override suspend fun list() = listOf(InstalledApp("com.strava", "Strava", icon = null))
            }
        }
        page { FriendsSeePage(state, installed, onBack = {}) }
        waitForIdle()
        onAllNodesWithText("Strava").assertCountEquals(0)

        onNodeWithContentDescription("Add an app").performClick()
        waitForIdle()
        onNodeWithText("Strava").performClick()
        waitForIdle()

        assertTrue("com.strava" in state.ui.view.shownApps)
    }

    @Test
    fun theRussianRemoveDeviceSheetSaysOneWordInItsTitleAndOnItsButton() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("ru"))
        try {
            runOnMainClock {
                val phone = DeviceRow(Sample.phone, "Pixel", DeviceKind.DEVICE_KIND_PHONE, DevicePresence.Unknown)
                val removing = DevicesUiState(DevicesView(emptyList(), emptyMap()), sheet = DeviceSheet.Removing(phone))
                page { DevicesContent(removing, DevicesEvents(), BarePlatform(), asDialog = false, onBack = {}) }
                waitForIdle()

                onNodeWithText("Убрать Pixel?").assertExists()
                onNodeWithText("Убрать").assertExists()
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun aFailedRowReasonFitsTheWindowAtTheLargestFontScale() = runOnMainClock {
        val state = closing(HideState(agent))
        page(LARGE_FONT) { FriendsSeePage(state, Dnd(), onBack = {}) }
        runOnIdle { state.setPlayers(listOf("com.spotify.music"), false) }
        mainClock.advanceTimeByFrame()
        waitForIdle()

        assertInsideWindow(hasText(UNREACHABLE, substring = true))
        assertTextsLaidOut(hasText(UNREACHABLE, substring = true))
    }

    @Test
    fun aFailedSaveSaysNotSavedWithRetryInTheRowAndKeepsTheSaveButton() = runOnMainClock {
        val saved = mutableListOf<CropRect>()
        page { AvatarCropScreen(ImageBitmap(64, 64), 1f, onSave = { saved += it }, onCancel = {}, saveFailure = AvatarSaveFailure.RETRY) }

        onNodeWithText(NOT_SAVED).assertExists()
        onAllNodes(hasText("Retry") and hasClickAction()).assertCountEquals(1)
        onNode(hasText("Save") and hasClickAction()).assertExists()
        val retryTop = onNode(hasText("Retry")).fetchSemanticsNode().boundsInRoot.top
        val saveTop = onNode(hasText("Save")).fetchSemanticsNode().boundsInRoot.top
        assertTrue(retryTop < saveTop, "Retry sits in the preview row, not in the wide button")
        onNode(hasText("Retry") and hasClickAction()).performClick()
        waitForIdle()
        assertEquals(1, saved.size)
    }

    @Test
    fun theNotSavedRowFitsTheCropBarWithRetryAtTheLargestFontScale() = runOnMainClock {
        page(LARGE_FONT) { AvatarCropScreen(ImageBitmap(64, 64), 1f, onSave = {}, onCancel = {}, saveFailure = AvatarSaveFailure.RETRY) }

        assertInsideWindow(hasText(NOT_SAVED))
        assertTextsLaidOut(hasText(NOT_SAVED))
        assertInsideWindow(hasText("Retry"))
    }

    @Test
    fun aTooLargeAvatarSaveSaysWhyInsteadOfTryAgain() = runTestOnMain {
        avatarError = ClientError.Limit("avatar_too_large", null)
        val state = cropping()

        state.save(CropRect(0, 0, 10))
        runCurrent()

        assertEquals(AvatarSaveFailure.TOO_LARGE, state.ui.saveFailure)
        assertEquals(emptyList(), state.ui.failures)
    }

    @Test
    fun aTooLargeAvatarReadsTheReasonWithNoRetryAndFitsAtTheLargestFontScale() = runOnMainClock {
        page(LARGE_FONT) {
            AvatarCropScreen(ImageBitmap(64, 64), 1f, onSave = {}, onCancel = {}, saveFailure = AvatarSaveFailure.TOO_LARGE)
        }

        onAllNodesWithText(NOT_SAVED).assertCountEquals(0)
        onAllNodesWithText("Retry").assertCountEquals(0)
        assertInsideWindow(hasText(PHOTO_TOO_LARGE))
        assertTextsLaidOut(hasText(PHOTO_TOO_LARGE))
    }

    private fun TestScope.cropping(): AvatarEditState {
        val state = closing(AvatarEditState(agent))
        state.start()
        state.pick(Files, PhotoSource.FILE)
        runCurrent()
        return state
    }

    @Test
    fun aFailedAvatarSaveKeepsTheCropOpenAndMarksSaveWithoutAFailureToTell() = runTestOnMain {
        val state = cropping()
        assertNotNull(state.ui.preview)

        state.save(CropRect(0, 0, 10))
        runCurrent()

        assertEquals(AvatarSaveFailure.RETRY, state.ui.saveFailure)
        assertTrue(state.ui.open)
        assertNotNull(state.ui.preview)
        assertEquals(emptyList(), state.ui.failures)
    }

    @Test
    fun theNextAvatarSaveClearsTheMarkAndClosesTheCropWhenItWorks() = runTestOnMain {
        val state = cropping()
        state.save(CropRect(0, 0, 10))
        runCurrent()
        assertEquals(AvatarSaveFailure.RETRY, state.ui.saveFailure)

        avatarFails = false
        state.save(CropRect(0, 0, 10))
        runCurrent()

        assertNull(state.ui.saveFailure)
        assertFalse(state.ui.open)
    }

    @Test
    fun goingBackFromAFailedSaveClearsTheMark() = runTestOnMain {
        val state = cropping()
        state.save(CropRect(0, 0, 10))
        runCurrent()

        state.back()

        assertNull(state.ui.saveFailure)
    }

    @Test
    fun aFailedAvatarRemoveStillTellsItsFailure() = runTestOnMain {
        val state = closing(AvatarEditState(agent))
        state.start()
        state.remove()
        runCurrent()

        assertNull(state.ui.saveFailure)
        assertEquals(listOf<ClientError>(ClientError.Offline), state.ui.failures)
    }

    @Test
    fun aLockedAccountDeletionSaysItIsInTheAppAndAsksNothing() = runOnMainClock {
        val state = closing(SettingsState(sample, version = "1"))
        page { ProfilePage(state, Demo, onBack = {}) }
        onNodeWithText("Delete account").performClick()
        waitForIdle()

        onNodeWithText(APP_ONLY).assertExists()
        assertFalse(state.ui.deleting)
    }

    @Test
    fun aComputerLinksAPhoneInTheDialogAndSaysItIsDone() = runOnMainClock {
        val state = closing(DevicesState(sample))
        page { DevicesPage(state, BarePlatform(), asDialog = true, onBack = null) }
        onNodeWithText("Link a device").performClick()
        waitForIdle()

        onNodeWithText("Link").performClick()
        waitForIdle()

        onNodeWithText("Your phone is linked").assertExists()
    }

    @Test
    fun aLockedDeviceLinkSaysItIsInTheAppAndOpensNoCodeField() = runOnMainClock {
        val state = closing(DevicesState(sample))
        page { DevicesPage(state, Demo, asDialog = false, onBack = {}) }
        onNodeWithText("Link a device").performClick()
        waitForIdle()

        onNodeWithText(APP_ONLY).assertExists()
        assertNull(state.linking)
    }

    @Test
    fun aLockedInviteTicketOffersNoLinkToCopy() = runOnMainClock {
        page { OfferTicket("https://fresence.example/join#x", Demo, "Invite", "Join Friends", locked = true) {} }

        onNodeWithText(APP_ONLY).assertIsNotEnabled()
        onAllNodesWithText("Copy link").assertCountEquals(0)
    }
}
