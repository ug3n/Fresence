package app.fresence.card.tile

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import app.fresence.card.grid.CARD_RESIZE_MS
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import fresence.content.v1.Layout
import kotlinx.coroutines.CoroutineScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
abstract class ClipCardHitBase : MainClockTest() {
    internal lateinit var owner: String
    internal val now = Instant.parse("2026-10-06T12:00:00Z")

    internal fun runBare(block: ComposeUiTest.() -> Unit) = runSkikoOnMainClock(PixelWindow) { block() }

    internal inner class Posted {
        val clock = DemoClock(now)
        val base = sampleModel(now)
        val first = base.rooms.first()
        val poster = first.members.first { member ->
            base.cards[first.id]?.get(member.account)?.elements?.values?.any { byId -> byId.values.any { it.clip != null } } == true
        }
        val original = base.cards.getValue(first.id).getValue(poster.account)
        val clip = original.elements.values.flatMap { it.values }.first { it.clip != null }.clip!!
        val tile = (original.card.layout!!.row + original.card.layout!!.detail).first { it.photos != null }.let {
            it.copy(place = it.place!!.copy(col = 0, row = 0))
        }
        val card = original.copy(
            card = original.card.copy(layout = Layout(detail = listOf(tile))),
            elements = original.elements.mapValues { (_, byId) -> byId.filterValues { it.clip?.media_id == clip.media_id } },
        )
        val model = base.copy(
            rooms = listOf(first.copy(members = listOf(poster))),
            cards = mapOf(first.id to mapOf(poster.account to card)),
        )
        val agent = SampleAgent(clock, model)
        val owner = card.card.name
    }

    internal inner class Nora {
        val clock = DemoClock(now)
        val base = sampleModel(now)
        val room = base.rooms.first { room -> room.members.any { it.account == Sample.nora } }
        val nora = room.members.first { it.account == Sample.nora }
        val model = base.copy(
            rooms = listOf(room.copy(members = listOf(nora))),
            cards = mapOf(room.id to mapOf(nora.account to base.cards.getValue(room.id).getValue(nora.account))),
        )
        val agent = SampleAgent(clock, model)
    }

    internal fun ComposeUiTest.showExpandedCard(posted: Posted) = showExpandedCard(posted.agent, posted.clock)

    internal fun ComposeUiTest.showExpandedCard(agent: SampleAgent, clock: DemoClock) {
        owner = agent.model.value.cards.values.first().values.single().card.name
        val decoder = FakeClipDecoder(playhead = 20.seconds, length = 60.seconds, mutedShows = true)
        val cards = CardAmbient(decoder)
        lateinit var actions: CoroutineScope
        setContent {
            actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            CompositionLocalProvider(*LocalCardAmbient providesWithMedia cards, LocalDensity provides Density(1f)) {
                TestShell(state, BarePlatform(), actions, computer = false, clock = clock)
            }
        }
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)
        waitForIdle()
        onAllNodesWithText(owner).onLast().performScrollTo().performClick()
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)
        waitForIdle()
    }

    internal fun ComposeUiTest.openAndCloseAtEveryPace(media: String, steps: IntRange = 1..SCAN_STEPS) {
        fun phoneTap(description: String) {
            onNodeWithContentDescription(description).assertExists().performTouchInput {
                down(center)
                advanceEventTime(PHONE_TAP_MS)
                up()
            }
        }
        fun shown(description: String) = onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
        fun wait(ms: Long) {
            mainClock.advanceTimeBy(ms)
            waitForIdle()
        }
        val lost = mutableListOf<String>()
        val settle = CARD_RESIZE_MS * 2L
        fun recover() {
            if (shown("Close")) phoneTap("Close")
            wait(settle)
            if (!shown(media)) {
                onAllNodesWithText(owner).onLast().performClick()
                wait(settle)
            }
        }
        waitUntil(timeoutMillis = MEDIA_LOAD_MS) {
            mainClock.advanceTimeByFrame()
            shown(media)
        }
        for (step in steps) {
            val after = step * SCAN_STEP_MS
            phoneTap(media)
            wait(after)
            phoneTap("Close")
            wait(settle)
            if (!shown(media)) lost += "Close $after ms after the open: ${if (shown("Close")) "the $media stays open" else "the card collapsed"}"
            recover()
            phoneTap(media)
            wait(settle)
            phoneTap("Close")
            wait(after)
            phoneTap(media)
            wait(settle)
            if (!shown("Close")) lost += "a tap on the $media $after ms after Close: ${if (shown(media)) "it stays shut" else "the card collapsed"}"
            recover()
        }
        assertEquals(emptyList(), lost, "$media taps lost to the card")
    }

    internal companion object {
        val PixelWindow = Size(411f, 891f)
        const val PHONE_TAP_MS = 100L
        const val SCAN_STEPS = 16
        const val SCAN_STEP_MS = 50L
        const val MEDIA_LOAD_MS = 10_000L
    }
}

@OptIn(ExperimentalTestApi::class)
class ClipCardHitTest : ClipCardHitBase() {
    @Test
    fun tappingTheCentreOfAFreshClipOpensItAndKeepsItsCardExpanded() = runBare {
        val posted = Posted()
        showExpandedCard(posted)
        onNodeWithContentDescription("Clip").performTouchInput { click(center) }
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)
        waitForIdle()
        onNodeWithContentDescription("Close").assertExists()
    }

    @Test
    fun tappingTheCardHeaderOutsideItsTilesStillCollapsesIt() = runBare {
        val posted = Posted()
        showExpandedCard(posted)
        onNodeWithContentDescription("Clip").assertExists()
        onAllNodesWithText(posted.owner, useUnmergedTree = true).onFirst().performTouchInput { click(center) }
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)
        waitForIdle()
        onNodeWithContentDescription("Clip").assertDoesNotExist()
    }

    @Test
    fun tappingOutsideTheCloverFaceInItsCornerStillCollapsesTheCard() = runBare {
        val posted = Posted()
        showExpandedCard(posted)
        onNodeWithContentDescription("Clip").performTouchInput { click(Offset(1f, 1f)) }
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)
        waitForIdle()
        onNodeWithContentDescription("Clip").assertDoesNotExist()
        onNodeWithContentDescription("Close").assertDoesNotExist()
    }
}

@OptIn(ExperimentalTestApi::class)
abstract class ClipCardClipCloseBase(private val steps: IntRange) : ClipCardHitBase() {
    @Test
    fun closeShrinksTheClipBackIntoItsTileAndTheTileOpensAgainWhileTheCardStaysExpanded() = runBare {
        val posted = Posted()
        showExpandedCard(posted)
        openAndCloseAtEveryPace("Clip", steps)
    }
}

class ClipCardClipCloseHitTest : ClipCardClipCloseBase(1..4)

class ClipCardClipCloseFrom250HitTest : ClipCardClipCloseBase(5..8)

class ClipCardClipCloseFrom450HitTest : ClipCardClipCloseBase(9..12)

class ClipCardClipCloseFrom650HitTest : ClipCardClipCloseBase(13..16)

@OptIn(ExperimentalTestApi::class)
class ClipCardPhotoCloseHitTest : ClipCardHitBase() {
    @Test
    fun closeShrinksTheCookiePhotoBackIntoItsTileAndTheTileOpensAgainWhileTheCardStaysExpanded() = runBare {
        val nora = Nora()
        showExpandedCard(nora.agent, nora.clock)
        openAndCloseAtEveryPace("Photo")
    }
}
