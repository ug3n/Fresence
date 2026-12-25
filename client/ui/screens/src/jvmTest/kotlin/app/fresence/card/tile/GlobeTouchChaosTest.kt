package app.fresence.card.tile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.card.motion.LocalTileMotion
import app.fresence.model.resolveCard
import app.fresence.ui.feedback.rememberShakes
import app.fresence.ui.platform.AccelerometerSample
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.framesRequested
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import fresence.content.v1.Card
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.SeasonKind
import fresence.content.v1.SeasonTile
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.datetime.TimeZone
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Instant

private const val GLOBE_SEED = 20261209
private const val GLOBE_CANCEL_SEED = 20261216
private const val GLOBE_TOUCHES = 100
private const val CARD_WIDTH_DP = 360
private const val GLOBE_FROM = 0.06f
private const val GLOBE_TO = 0.42f
private const val MAX_WAIT_FRAMES = 30
private const val REST_ONE_IN = 8
private const val SETTLE_MS = 40_000L
private const val REST_WINDOW_MS = 2_000L
private const val TAP_WINDOW_MS = 200L
private const val DRAG_PX = 40f
private const val VISIBILITY_MS = 2_000L
private val OFF_SCREEN = 2_000.dp
private val Christmas = Instant.parse("2026-12-25T12:00:00Z")

@OptIn(ExperimentalTestApi::class)
class GlobeTouchChaosTest {
    private var cardClicks = 0

    private val listening = mutableListOf<Duration>()
    private val accelerometer = { latency: Duration ->
        MutableSharedFlow<AccelerometerSample>().onStart { listening += latency }.onCompletion { listening -= latency }
    }

    private fun ComposeUiTest.showGlobe(tileMotion: State<Boolean> = mutableStateOf(true), scrolledAway: State<Boolean> = mutableStateOf(false)) {
        mainClock.autoAdvance = false
        val view = resolveCard(
            Card(
                layout = Layout(
                    detail = listOf(
                        Widget(
                            season = SeasonTile(SeasonKind.SEASON_KIND_NEW_YEAR, 2027),
                            forms = listOf(Form.FORM_GLOBE),
                            place = Place(col = 0, row = 0, cols = 2, rows = 2),
                        ),
                    ),
                ),
            ),
            emptySet(),
            emptyMap(),
            Christmas,
        ).detail
        setContent {
            CompositionLocalProvider(
                LocalNow provides mutableStateOf(Christmas),
                LocalZone provides TimeZone.UTC,
                LocalTileMotion provides tileMotion.value,
                LocalShakes provides rememberShakes(accelerometer, byCursor = true),
            ) {
                MaterialTheme {
                    Box(Modifier.offset(y = if (scrolledAway.value) OFF_SCREEN else 0.dp)) {
                        Box(Modifier.width(CARD_WIDTH_DP.dp).testTag("card").clickable { cardClicks++ }) {
                            CardGrid(view, GridKind.DETAIL, null, null)
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(VISIBILITY_MS)
    }

    @Test
    fun aSettledGlobeOnScreenKeepsListeningForShakesWithoutBatching() = runSkikoComposeUiTest(Size(800f, 1200f)) {
        showGlobe()

        assertAtRest("it appeared")

        assertEquals(listOf(Duration.ZERO), listening)
    }

    @Test
    fun aGlobeScrolledOffScreenDoesNotListenForShakes() = runSkikoComposeUiTest(Size(800f, 1200f)) {
        val scrolledAway = mutableStateOf(false)
        showGlobe(scrolledAway = scrolledAway)
        assertEquals(listOf(Duration.ZERO), listening)

        scrolledAway.value = true
        mainClock.advanceTimeBy(VISIBILITY_MS)

        assertEquals(emptyList(), listening)
    }

    @Test
    fun aGlobeOnARestingCardDoesNotListenForShakes() = runSkikoComposeUiTest(Size(800f, 1200f)) {
        showGlobe(tileMotion = mutableStateOf(false))

        assertEquals(emptyList(), listening)
    }

    private fun ComposeUiTest.assertAtRest(what: String) = run {
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(0, framesRequested(REST_WINDOW_MS), "the globe still asks for frames $SETTLE_MS ms after $what")
    }

    private fun ComposeUiTest.globeCentre(): Offset {
        val width = onNodeWithTag("card").fetchSemanticsNode().size.width.toFloat()
        return Offset(width * (GLOBE_FROM + GLOBE_TO) / 2, width * (GLOBE_FROM + GLOBE_TO) / 2)
    }

    @Test
    fun aTapOnTheGlobeStirsTheSnowAndDoesNotToggleTheCard() = runSkikoComposeUiTest(Size(800f, 1200f)) {
        showGlobe()
        assertAtRest("the start")
        val at = globeCentre()

        onNodeWithTag("card").performTouchInput {
            down(at)
            up()
        }

        assertEquals(0, cardClicks, "a tap on the globe toggled the card")
        assertTrue(framesRequested(TAP_WINDOW_MS) > 0, "a tap on the globe left the snow still")
        assertAtRest("the tap")
    }

    @Test
    fun aDragAcrossTheGlobeStirsTheSnowAndDoesNotToggleTheCard() = runSkikoComposeUiTest(Size(800f, 1200f)) {
        showGlobe()
        assertAtRest("the start")
        val at = globeCentre()

        onNodeWithTag("card").performTouchInput {
            down(at)
            moveBy(Offset(DRAG_PX, 0f))
            moveBy(Offset(DRAG_PX, 0f))
            up()
        }

        assertEquals(0, cardClicks, "a drag across the globe toggled the card")
        assertTrue(framesRequested(TAP_WINDOW_MS) > 0, "a drag across the globe left the snow still")
        assertAtRest("the drag")
    }

    @Test
    fun aSystemCancelOnTheGlobeDoesNotToggleTheCardAndLeavesTheSnowAtRest() = runSkikoComposeUiTest(Size(800f, 1200f)) {
        showGlobe()
        assertAtRest("the start")
        val at = globeCentre()

        onNodeWithTag("card").performTouchInput {
            down(at)
            moveBy(Offset(DRAG_PX, 0f))
            cancel()
        }

        assertEquals(0, cardClicks, "a cancelled touch on the globe toggled the card")
        assertAtRest("the cancel")
    }

    @Test
    fun twitchyTouchesOnTheGlobeStirTheSnowNeverToggleTheCardAndSettle() = playGlobe(GLOBE_SEED, cancels = false)

    @Test
    fun aSystemCancelMidDragOnTheGlobeNeverTogglesTheCardAndLeavesTheSnowAtRest() = playGlobe(GLOBE_CANCEL_SEED, cancels = true)

    private fun playGlobe(fixedSeed: Int, cancels: Boolean) {
        val touches = twitchyTouches(GLOBE_TOUCHES)
        runSkikoComposeUiTest(Size(800f, 1200f), testTimeout = twitchyTimeout(touches)) {
            val seed = twitchySeed(fixedSeed)
            val random = Random(seed)
            showGlobe()
            assertAtRest("the start")
            val card = onNodeWithTag("card")
            val width = card.fetchSemanticsNode().size.width.toFloat()
            val globe = Rect(width * GLOBE_FROM, width * GLOBE_FROM, width * GLOBE_TO, width * GLOBE_TO)
            repeat(touches) { touch ->
                val clicksBefore = cardClicks
                val gesture = twitch(card, random, width / 2, origin = globe, cancels = cancels)
                fun what() = "touch $touch of seed $seed, ${gesture.text}"
                if ("second finger" !in gesture.text) assertEquals(clicksBefore, cardClicks, "${what()} toggled the card from the globe")
                if (gesture.tapped) assertTrue(framesRequested(TAP_WINDOW_MS) > 0, "${what()} left the snow still")
                if (random.nextInt(REST_ONE_IN) == 0) {
                    assertAtRest(what())
                } else {
                    repeat(random.nextInt(1, MAX_WAIT_FRAMES)) { mainClock.advanceTimeByFrame() }
                }
            }
            assertAtRest("the last touch")
        }
    }
}
