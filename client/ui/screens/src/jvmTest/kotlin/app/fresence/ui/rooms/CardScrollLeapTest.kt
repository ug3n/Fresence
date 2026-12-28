package app.fresence.ui.rooms

import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.uikit.theme.Settle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val VIEWPORT = 1000f
private const val CARD_GROWTH = 400
private const val FRAME_NANOS = 16_000_000L
private const val LEAP_NANOS = 300_000_000_000L
private const val SETTLE_FRAMES = 120

@OptIn(ExperimentalCoroutinesApi::class)
class CardScrollLeapTest {
    private class Frames(private val test: TestScope) {
        val clock = BroadcastFrameClock()
        private var now = 0L

        fun next(after: Long = FRAME_NANOS) {
            now += after
            clock.sendFrame(now)
            test.runCurrent()
        }
    }

    private class Card(test: TestScope, cardFrames: Frames) {
        val section = Section(Settle(0f, CoroutineScope(test.backgroundScope.coroutineContext + cardFrames.clock), spring()))
        val scroll = ScrollState(0)
        private val cardScroll = CardScroll(section, { error("no dock") }) {}

        fun follow(test: TestScope, listFrames: Frames) {
            section.full = CARD_GROWTH
            scroll.dispatchRawDelta(section.fraction.value * CARD_GROWTH)
            layOut()
            val list = ExpandFollow(scroll, { Rect(0f, 0f, 1f, VIEWPORT) }, 0.dp)
            cardScroll.shown("account", list, expanded = true, hasDetail = true, incomingSticker = false, Density(1f))
            test.backgroundScope.launch(listFrames.clock) { cardScroll.run() }
            test.runCurrent()
        }

        fun layOut() {
            section.laid = section.fraction.value.coerceIn(0f, 1f)
            cardScroll.placed(Rect(0f, 0f, 1f, VIEWPORT + section.laid * CARD_GROWTH - scroll.value))
        }
    }

    @Test
    fun aListFollowingAnOpeningCardMovesOneStepAtMostWhenTheFrameClockLeaps() = runTest {
        val cardFrames = Frames(this)
        val listFrames = Frames(this)
        val card = Card(this, cardFrames)
        card.section.settle(true)
        runCurrent()
        repeat(4) { cardFrames.next() }
        card.follow(this, listFrames)
        val velocity = card.section.fraction.velocity
        assertTrue(velocity > 0f, "the card is not mid-motion: velocity $velocity")
        listFrames.next()
        val before = card.scroll.value

        listFrames.next(LEAP_NANOS)

        val moved = card.scroll.value - before
        val oneStep = (velocity * 0.1f * CARD_GROWTH).roundToInt()
        assertTrue(moved in 1..oneStep + 1, "the list moved ${moved}px, one step is ${oneStep}px")
    }

    @Test
    fun aListStillFollowsACardThatStartsOpeningAfterTheFrameClockLeapt() = runTest {
        val frames = Frames(this)
        val card = Card(this, frames)
        card.follow(this, frames)
        frames.next()
        frames.next(LEAP_NANOS)

        card.section.settle(true)
        runCurrent()
        repeat(SETTLE_FRAMES) {
            frames.next()
            card.layOut()
        }

        assertEquals(CARD_GROWTH, card.scroll.value)
    }

    @Test
    fun aCardThatFinishesOpeningAcrossALeapLeavesTheListAtItsBottom() = runTest {
        val frames = Frames(this)
        val card = Card(this, frames)
        card.section.settle(true)
        runCurrent()
        card.follow(this, frames)
        repeat(4) {
            frames.next()
            card.layOut()
        }

        frames.next(LEAP_NANOS)

        assertEquals(CARD_GROWTH, card.scroll.value)
    }
}
