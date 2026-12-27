package app.fresence.ui.rooms

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.rightClick
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountContent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.ownAvatar
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.Recreation
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.editor.EDITOR_SAVE_DELAY_MS
import app.fresence.ui.editor.GRID_TILE_TAG
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.platform.Platform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val NOTICE_SETTLE_MS = 1_000L
private const val PHOTO_WAIT_MS = 10_000L
private const val NOTE = "Back at six"

private class RefusingAgent(sample: SampleAgent) : Agent by sample {
    override suspend fun editAccount(basedOn: AccountContent?, edit: (AccountContent) -> AccountContent): Unit = throw ClientError.Offline
}

private class OnePhotoPlatform : BarePlatform() {
    var picks = 0
        private set

    override val photoSources: PhotoSources = object : PhotoSources {
        override val sources = listOf(PhotoSource.FILE)

        override suspend fun pick(source: PhotoSource): String {
            picks++
            return "portrait.jpg"
        }
    }
}

@OptIn(ExperimentalTestApi::class)
class HomeEditorTest : MainClockTest() {
    private val actions = CoroutineScope(Dispatchers.Unconfined)

    private fun ComposeUiTest.home(agent: Agent = SampleAgent(DemoClock()), platform: Platform = BarePlatform()) {
        val state = AppState(agent, "0.30.1", actions) {}
        setContent { TestShell(state, platform, actions, computer = false) }
        waitForIdle()
    }

    private fun ComposeUiTest.homeWithEditCardRequests(requests: Channel<Unit>) {
        val state = AppState(SampleAgent(DemoClock()), "0.30.1", actions) {}
        setContent { TestShell(state, BarePlatform(), actions, computer = true, editCards = requests.receiveAsFlow()) }
        waitForIdle()
    }

    private fun ComposeUiTest.nextRoom() {
        onAllNodesWithText("Friends").onFirst().performMouseInput {
            moveTo(center)
            scroll(1f)
        }
        waitForIdle()
    }

    private fun ComposeUiTest.holdOwnCard() {
        onAllNodesWithText(Sample.ME_NAME).onFirst().performMouseInput { rightClick() }
        waitForIdle()
    }

    private fun ComposeUiTest.editOwnCard() {
        holdOwnCard()
        onNodeWithText("Edit card").performClick()
        waitForIdle()
    }

    @Test
    fun renameInTheHoldMenuTurnsTheNameOnThatCardIntoAFieldAndDoneSavesIt() = runSkikoOnMainClock {
        val agent = SampleAgent(DemoClock())
        home(agent)
        holdOwnCard()

        onNodeWithContentDescription("Rename").performClick()
        waitForIdle()

        onNodeWithText("Edit card").assertDoesNotExist()
        onNodeWithTag("own_name_field").assertIsFocused().performTextReplacement("Nora")
        onNodeWithTag("own_name_field").performImeAction()
        waitForIdle()

        onNodeWithTag("own_name_field").assertDoesNotExist()
        assertEquals("Nora", agent.model.value.me?.content?.main_card?.name)
        onNodeWithContentDescription("Settings").assertExists()
    }

    @Test
    fun changePhotoInTheHoldMenuGoesFromThePickerToTheCropAndSaveReturnsToTheCards() = runSkikoOnMainClock {
        val agent = SampleAgent(DemoClock())
        val platform = OnePhotoPlatform()
        home(agent, platform)
        holdOwnCard()

        onNodeWithContentDescription("Change photo").performClick()
        mainClock.advanceTimeUntil(PHOTO_WAIT_MS) { onAllNodesWithText("Crop photo").fetchSemanticsNodes().isNotEmpty() }

        assertEquals(1, platform.picks)
        onNodeWithText("Profile photo").assertDoesNotExist()
        onNodeWithText("Save").performClick()
        mainClock.advanceTimeUntil(PHOTO_WAIT_MS) { onAllNodesWithText("Crop photo").fetchSemanticsNodes().isEmpty() }

        assertTrue(checkNotNull(agent.model.value.me).content.ownAvatar().size > 0)
        onNodeWithContentDescription("Settings").assertExists()
    }

    @Test
    fun editCardInARoomOnTheMainCardOpensTheMainCardWithThatRoomBesideItAndBackReturnsHome() = runSkikoOnMainClock {
        home()

        editOwnCard()

        onNodeWithText("All rooms").assertIsSelected()
        onAllNodesWithText("Friends").onFirst().assertExists()

        onNodeWithContentDescription("Back").performClick()
        waitForIdle()

        onNodeWithText("All rooms").assertDoesNotExist()
        onNodeWithContentDescription("Settings").assertExists()
    }

    @Test
    fun editCardLaunchRequestOpensEditor() = runSkikoOnMainClock {
        val requests = Channel<Unit>(Channel.CONFLATED)
        homeWithEditCardRequests(requests)
        onNodeWithText("All rooms").assertDoesNotExist()

        requests.trySend(Unit)
        waitForIdle()

        onNodeWithText("All rooms").assertExists()
    }

    @Test
    fun editCardLaunchRequestRepeatedOrWithTheEditorOpenKeepsOneEditorAndBackReturnsHome() = runSkikoOnMainClock {
        val requests = Channel<Unit>(Channel.CONFLATED)
        homeWithEditCardRequests(requests)

        requests.trySend(Unit)
        requests.trySend(Unit)
        waitForIdle()
        requests.trySend(Unit)
        waitForIdle()
        onNodeWithText("All rooms").assertExists()

        onNodeWithContentDescription("Back").performClick()
        waitForIdle()

        onNodeWithText("All rooms").assertDoesNotExist()
        onNodeWithContentDescription("Settings").assertExists()
    }

    @Test
    fun aRoomWithItsOwnCardOpensTheEditorOnThatCard() = runSkikoOnMainClock {
        home()
        nextRoom()
        onAllNodesWithText("Weekend").onFirst().assertExists()

        editOwnCard()

        onNodeWithText("All rooms").assertIsNotSelected()
        onNode(hasText("Weekend") and isSelectable()).assertIsSelected()
    }

    @Test
    fun editCardOverATileOpensTheEditorWithThatTileSelected() = runSkikoOnMainClock {
        val agent = SampleAgent(DemoClock())
        home(agent)
        fun tiles() = checkNotNull(agent.model.value.me?.content?.main_card?.layout).detail
        val before = tiles()
        onAllNodesWithText("Online", useUnmergedTree = true).onFirst().performClick()
        waitForIdle()

        onNodeWithText(NOTE, useUnmergedTree = true).performMouseInput { rightClick() }
        waitForIdle()
        onNodeWithText("Edit card").performClick()
        waitForIdle()
        onNodeWithContentDescription("Remove").performClick()
        mainClock.advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        waitForIdle()

        assertEquals(before.filterNot { it.text?.text == NOTE }, tiles())
    }

    private fun ComposeUiTest.editorThatCannotSave(screen: Recreation) {
        val state = AppState(RefusingAgent(SampleAgent(DemoClock())), "0.30.1", actions) {}
        val requests = Channel<Unit>(Channel.CONFLATED)
        setContent { screen.Host { TestShell(state, BarePlatform(), actions, computer = false, editCards = requests.receiveAsFlow()) } }
        waitForIdle()
        requests.trySend(Unit)
        waitForIdle()
    }

    private fun ComposeUiTest.runNoticeFrames() {
        mainClock.advanceTimeBy(NOTICE_SETTLE_MS)
        waitForIdle()
    }

    private fun ComposeUiTest.removeATileAndLeave() {
        onAllNodesWithTag(GRID_TILE_TAG).onFirst().performClick()
        waitForIdle()
        onNodeWithContentDescription("Remove").performClick()
        mainClock.advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        waitForIdle()
        mainClock.autoAdvance = false
        onNodeWithContentDescription("Back").performClick()
        runNoticeFrames()
        onNodeWithText("Some changes were not saved").assertExists()
    }

    @Test
    fun openEditorOnTheNotSavedNoticeWorksAfterTheActivityIsRecreated() = runSkikoOnMainClock {
        val screen = Recreation()
        editorThatCannotSave(screen)
        screen.recreate(this)
        removeATileAndLeave()

        onNodeWithText("Open editor").performClick()
        runNoticeFrames()

        onNodeWithText("All rooms").assertExists()
    }

    @Test
    fun theNotSavedNoticeShownBeforeARecreationStillOpensTheEditorAndThenStaysGone() = runSkikoOnMainClock {
        val screen = Recreation()
        editorThatCannotSave(screen)
        removeATileAndLeave()
        screen.recreate(this) { runNoticeFrames() }

        onNodeWithText("Open editor").performClick()
        runNoticeFrames()

        onNodeWithText("All rooms").assertExists()
        screen.recreate(this) { runNoticeFrames() }
        onNodeWithText("Some changes were not saved").assertDoesNotExist()
    }
}
