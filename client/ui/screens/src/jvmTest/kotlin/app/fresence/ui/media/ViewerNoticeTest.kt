package app.fresence.ui.media

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.fresence.card.grid.CARD_RESIZE_MS
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.MediaShare
import app.fresence.ui.platform.MediaShared
import app.fresence.uikit.assertNoticeOnScreen
import fresence.content.v1.Layout
import kotlin.test.Test
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class ViewerNoticeTest : MainClockTest() {
    private val now = Instant.parse("2026-10-06T12:00:00Z")

    private class FailingShare : MediaShare {
        override suspend fun share(file: String, mime: String): MediaShared = error("no sharing here")
    }

    private class SharingPlatform : BarePlatform() {
        override val mediaShare: MediaShare = FailingShare()
    }

    private fun photoAgent(clock: DemoClock): SampleAgent {
        val base = sampleModel(now)
        val first = base.rooms.first()
        val poster = first.members.first { member ->
            base.cards[first.id]?.get(member.account)?.elements?.values?.any { byId -> byId.values.any { it.clip != null } } == true
        }
        val original = base.cards.getValue(first.id).getValue(poster.account)
        val tile = (original.card.layout!!.row + original.card.layout!!.detail).first { it.photos != null }.let {
            it.copy(place = it.place!!.copy(col = 0, row = 0))
        }
        val card = original.copy(card = original.card.copy(layout = Layout(detail = listOf(tile))))
        return SampleAgent(
            clock,
            base.copy(rooms = listOf(first.copy(members = listOf(poster))), cards = mapOf(first.id to mapOf(poster.account to card))),
        )
    }

    @Test
    fun aNoticeToldFromTheOpenViewerShowsAboveIt() = runSkikoOnMainClock(Size(360f, 1000f)) {
        val clock = DemoClock(now)
        val agent = photoAgent(clock)
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, SharingPlatform(), actions, computer = false, clock = clock)
        }
        settle()
        val owner = agent.model.value.cards.values.first().values.single().card.name
        onNodeWithText(owner).performScrollTo().performClick()
        settle()
        onNodeWithContentDescription("Photo").performClick()
        settle()
        mainClock.autoAdvance = false
        onNodeWithContentDescription("Share").performClick()
        advance()

        onNodeWithText("Copy").performClick()
        advance()

        onNodeWithText("Copied").assertExists()
        assertNoticeOnScreen()
        onNodeWithContentDescription("Close").assertExists()
    }

    private fun ComposeUiTest.advance() = mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)

    private fun ComposeUiTest.settle() {
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)
        waitForIdle()
    }
}
