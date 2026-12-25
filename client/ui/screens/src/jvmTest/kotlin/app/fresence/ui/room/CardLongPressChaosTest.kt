package app.fresence.ui.room

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.ui.platform.mark
import app.fresence.uikit.Fingers
import app.fresence.uikit.chaos
import app.fresence.uikit.ignoreSecondFinger
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SEED = 20261122
private const val CANCEL_SEED = 20261215
private const val CANCEL_TOUCHES = 120
private const val TOUCHES = 150
private const val REACH = 320f
private const val CARDS = 4
private const val PRESS_MIN_MS = 300L
private const val PRESS_MAX_MS = 1100L
private const val WAIT_FRAMES = 30
private const val MIN_PLAYED = 3
private const val WINDOW_WIDTH = 400f
private const val WINDOW_HEIGHT = 800f
private const val LIST = "list"
private const val CLICKED = "clicked"
private const val HELD = "held"
private const val RESTED_AWAY = "rested away"
private const val STRETCHED = "stretched"
private const val CANCELLED = "cancelled"

@OptIn(ExperimentalTestApi::class)
class CardLongPressChaosTest {
    private lateinit var list: ScrollState
    private val fingers = Fingers({ now() }) { list.value }
    private var now: () -> Long = { 0L }
    private var holdMs = 0L
    private var clicks = 0
    private val breaches = mutableListOf<String>()

    @Test
    fun twitchyTouchesOnCardsInAListClickOnlyForAShortPressThatStayedWithinTheSlopOnACardThatStayedPut() {
        val touches = twitchyTouches(TOUCHES)
        runSkikoComposeUiTest(Size(WINDOW_WIDTH, WINDOW_HEIGHT), testTimeout = twitchyTimeout(touches)) { twitchyList(touches, SEED, cancels = false) }
    }

    @Test
    fun twitchyTouchesOnCardsInAListCancelledByTheSystemClickNothingAndLeaveNoHold() {
        val touches = twitchyTouches(CANCEL_TOUCHES)
        runSkikoComposeUiTest(Size(WINDOW_WIDTH, WINDOW_HEIGHT), testTimeout = twitchyTimeout(touches)) { twitchyList(touches, CANCEL_SEED, cancels = true) }
    }

    @Test
    fun aQuickSidewaysSwipeOnACardInAListTogglesNothing() = runSkikoComposeUiTest(Size(WINDOW_WIDTH, WINDOW_HEIGHT)) {
        scene()
        onRoot().performTouchInput {
            down(Offset(290f, 330f))
            moveTo(Offset(230f, 331f), delayMillis = 50L)
            moveTo(Offset(166f, 331f), delayMillis = 50L)
            up()
        }
        mainClock.advanceTimeByFrame()
        waitForIdle()
        assertEquals(0, clicks, "a sideways swipe toggled the card")
    }

    private fun clicked() {
        clicks++
        fingers.tapBreach("the card clicked", holdMs)?.let(breaches::add)
    }

    private fun ComposeUiTest.scene() {
        mainClock.autoAdvance = false
        now = { mainClock.currentTime }
        setContent {
            holdMs = LocalViewConfiguration.current.longPressTimeoutMillis
            Box(Modifier.fillMaxSize().then(fingers.recorder)) {
                list = rememberScrollState()
                Column(Modifier.offset(40.dp, 100.dp).size(320.dp, 600.dp).testTag(LIST).ignoreSecondFinger().verticalScroll(list)) {
                    repeat(CARDS) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(200.dp)
                                .clickMovedAway(enabled = true, onClick = ::clicked)
                                .clickable(onClick = ::clicked)
                                .clickOnlyOnTap(),
                        )
                    }
                }
            }
        }
        mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    private fun ComposeUiTest.twitchyList(touches: Int, fixedSeed: Int, cancels: Boolean) {
        scene()
        val column = onNodeWithTag(LIST).fetchSemanticsNode().boundsInRoot
        val kinds = listOf(CLICKED, HELD, RESTED_AWAY, STRETCHED) + listOfNotNull(CANCELLED.takeIf { cancels })
        chaos(fixedSeed, touches, kinds, if (cancels) 0 else MIN_PLAYED, cancels = cancels) {
            val from = clicks
            val press = if (random.nextBoolean()) random.nextLong(PRESS_MIN_MS, PRESS_MAX_MS + 1) else 0L
            val mark = fingers.mark()
            val touch = twitch(onRoot(), REACH, column, press)
            if (touch.cancelled) {
                played(CANCELLED)
                assertEquals(from, clicks, "${what()}: a cancelled touch clicked the card")
            }
            assertTrue(breaches.isEmpty(), "${what()}: ${breaches.joinToString("; ")}")
            if (clicks != from) played(CLICKED)
            if (fingers.restedSince(mark, holdMs)) played(HELD)
            fingers.restAway(mark, holdMs)?.let {
                played(RESTED_AWAY)
                if (it.scroll == 0 || it.scroll == list.maxValue) played(STRETCHED)
            }
            wait(WAIT_FRAMES)
            !list.isScrollInProgress
        }
    }
}
