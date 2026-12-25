package app.fresence.ui.rooms

import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.fresence.card.tile.withLocale
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.RoomId
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.assertEases
import app.fresence.ui.app.closing
import app.fresence.ui.app.heightsAfter
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.Platform
import app.fresence.uikit.SHEET_HANDLE_TAG
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration

private val Phone = Size(360f, 520f)
private val DefaultWindow = Size(784f, 561f)
private val WideWindow = Size(1000f, 700f)
private const val SETTLE_MS = 2000L

private object Desktop : BarePlatform() {
    override val hasHover = true
}

@OptIn(ExperimentalTestApi::class)
class InviteLinkSheetTest : MainClockTest() {
    private fun ComposeUiTest.sheet(platform: Platform = BarePlatform()) {
        val clock = DemoClock()
        val agent = SampleAgent(clock)
        setContent {
            val state = remember { closing(InviteState(agent, Sample.friends, InviteShelf(clock))) }
            WithRunner { InviteLinkSheet(state, platform, onDismiss = {}) }
        }
        settle()
    }

    private fun ComposeUiTest.settle() {
        waitForIdle()
        mainClock.advanceTimeBy(SETTLE_MS)
        waitForIdle()
    }

    @Test
    fun anOfflineInviteKeepsTheTicketAndRetriesFromTheQrPlate() = runSkikoOnMainClock(Phone) {
        val clock = DemoClock()
        val sample = SampleAgent(clock)
        var offline = true
        var calls = 0
        val agent = object : Agent by sample {
            override suspend fun invite(room: RoomId, maxUses: Int, ttl: Duration): String {
                calls++
                if (offline) throw ClientError.Offline
                return sample.invite(room, maxUses, ttl)
            }
        }
        setContent {
            val state = remember { closing(InviteState(agent, Sample.friends, InviteShelf(clock))) }
            WithRunner { InviteLinkSheet(state, BarePlatform(), onDismiss = {}) }
        }
        settle()
        onNodeWithText("Join", substring = true).assertIsDisplayed()
        onNodeWithText("No connection").assertIsDisplayed()

        offline = false
        onNodeWithText("Retry").performClick()
        settle()
        assertEquals(2, calls)
        onAllNodesWithText("No connection").assertCountEquals(0)
        onNodeWithText("Join", substring = true).assertIsDisplayed()
    }

    @Test
    fun theDesktopDialogHasNoCloseButtonSinceEscapeAndAClickOutsideCloseIt() = runSkikoOnMainClock(WideWindow) {
        sheet(Desktop)
        onAllNodesWithTag(SHEET_HANDLE_TAG).assertCountEquals(0)
        onNodeWithText("Copy link").assertIsDisplayed()
        onAllNodesWithText("Close").assertCountEquals(0)
    }

    @Test
    fun theDefaultDesktopWindowShowsTheLinkAndTheChoicesWithoutAScroll() = runSkikoOnMainClock(DefaultWindow) {
        sheet(Desktop)
        assertAllInView()
        onAllNodesWithText("Other")[0].performClick()
        settle()
        assertAllInView()
        onNodeWithContentDescription("More").assertIsDisplayed()
    }

    @Test
    fun theDialogOfAWideWindowShowsTheLinkAndTheChoicesWithoutAScroll() = runSkikoOnMainClock(WideWindow) {
        sheet(Desktop)
        assertAllInView()
    }

    @Test
    fun russianChoicesOfTheDefaultWindowStandInOneRow() = withLocale(Locale.forLanguageTag("ru")) {
        runSkikoOnMainClock(DefaultWindow) {
            sheet(Desktop)
            val preset = onNodeWithText("10").fetchSemanticsNode().boundsInRoot
            repeat(2) { assertEquals(preset.top, onAllNodesWithText("Другое")[it].fetchSemanticsNode().boundsInRoot.top) }
        }
    }

    private fun ComposeUiTest.assertAllInView() {
        onNodeWithText("Join", substring = true).assertIsDisplayed()
        onNodeWithText("Copy link").assertIsDisplayed()
        onNodeWithText("People").assertIsDisplayed()
        onNodeWithText("Days").assertIsDisplayed()
        repeat(2) { onAllNodesWithText("Other")[it].assertIsDisplayed() }
    }

    @Test
    fun theOptionsOpenAndCloseOverFramesInsteadOfAtOnce() = runSkikoOnMainClock(Phone) {
        sheet()
        val chevron = onNodeWithContentDescription("Invite options").performScrollTo()
        assertEases(heightsAfter(INVITE_OPTIONS_TAG) { chevron.performClick() })
        settle()
        assertEases(heightsAfter(INVITE_OPTIONS_TAG) { chevron.performClick() })
    }

    @Test
    fun otherEasesItsStepperInAndAPresetEasesItOut() = runSkikoOnMainClock(Phone) {
        sheet()
        onNodeWithContentDescription("Invite options").performScrollTo().performClick()
        settle()
        assertEases(heightsAfter(INVITE_OPTIONS_TAG) { onAllNodesWithText("Other")[0].performClick() })
        settle()
        assertEases(heightsAfter(INVITE_OPTIONS_TAG) { onAllNodesWithText("10")[0].performClick() })
    }

    @Test
    fun otherForPeopleScrollsTheNewStepperAndTheDaysChoicesIntoView() = runSkikoOnMainClock(Phone) {
        sheet()
        onNodeWithContentDescription("Invite options").performScrollTo().performClick()
        settle()
        onAllNodesWithText("Other")[0].performClick()
        settle()
        onAllNodesWithText("Other")[1].assertIsDisplayed()
    }

    @Test
    fun aStepKeepsTheSheetWhereItIsWhileTheNewLinkIsMade() = runSkikoOnMainClock(Phone) {
        sheet()
        onNodeWithContentDescription("Invite options").performScrollTo().performClick()
        settle()
        onAllNodesWithText("Other")[0].performClick()
        settle()
        val before = onNodeWithText("Days").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top

        mainClock.autoAdvance = false
        onNodeWithContentDescription("More").performClick()
        mainClock.advanceTimeBy(OPTIONS_SETTLE_HALF_MS)
        waitForIdle()

        assertEquals(before, onNodeWithText("Days").fetchSemanticsNode().boundsInRoot.top)
        onNodeWithText("Copy link").assertIsNotEnabled()

        mainClock.autoAdvance = true
        settle()
        onNodeWithText("Copy link").assertIsEnabled()
        assertEquals(before, onNodeWithText("Days").fetchSemanticsNode().boundsInRoot.top)
    }
}

private const val OPTIONS_SETTLE_HALF_MS = 200L
