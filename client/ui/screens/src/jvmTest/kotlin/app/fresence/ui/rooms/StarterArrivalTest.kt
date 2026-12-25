package app.fresence.ui.rooms

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.card.geometry.GridKind
import app.fresence.card.tile.Visibility
import app.fresence.card.tile.WidgetKind
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class StarterArrivalTest {
    private val visibility = mutableStateOf(Visibility.DIMMED)
    private val arrival = StarterArrival()
    private val clock = StarterTile(GridKind.ROW, WidgetKind.CLOCK, 0)
    private val weather = StarterTile(GridKind.ROW, WidgetKind.WEATHER, 0)
    private val music = StarterTile(GridKind.ROW, WidgetKind.MEDIA, 0)
    private var tiles by mutableStateOf(listOf(clock))

    private fun ComposeUiTest.play() {
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme {
                val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
                DisposableEffect(tiles) {
                    val card = StarterCard(tiles) { visibility.value }
                    arrival.mount(card)
                    onDispose { arrival.unmount(card) }
                }
                LaunchedEffect(Unit) { arrival.play({ true }, effects) }
            }
        }
    }

    private fun alphaOf(tile: StarterTile) = arrival.tiles(listOf(tile)).alpha(0)

    private val alpha get() = alphaOf(clock)

    @Test
    fun aStarterTileWithoutItsReadingDoesNotOpenAsAPlaceholderBeforeTheReadingArrives() = runComposeUiTest {
        play()
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(1000)
        assertEquals(0f, alpha)
        visibility.value = Visibility.SHOWN
        mainClock.advanceTimeBy(100)
        assertTrue(alpha > 0f, "alpha after the reading arrived: $alpha")
    }

    @Test
    fun theWeatherTileThatSaysItIsGettingTheWeatherLeavesNoHoleInTheFirstCard() = runComposeUiTest {
        tiles = listOf(clock, weather)
        play()
        mainClock.advanceTimeBy(300)
        assertTrue(alphaOf(weather) > 0f, "alpha of the weather tile after 300 ms: ${alphaOf(weather)}")
        assertEquals(0f, alpha)
    }

    @Test
    fun aStarterTileWhoseReadingNeverComesStillOpensDimmedInsteadOfStayingInvisible() = runComposeUiTest {
        play()
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(3000)
        assertTrue(alpha > 0f, "alpha of a tile still without a reading after 3 s: $alpha")
    }

    @Test
    fun aHiddenStarterTileWaitsForItsSlotWithoutTheTimeout() = runComposeUiTest {
        visibility.value = Visibility.HIDDEN
        play()
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(5000)
        assertEquals(0f, alpha)
        visibility.value = Visibility.SHOWN
        mainClock.advanceTimeBy(100)
        assertTrue(alpha > 0f, "alpha once it showed: $alpha")
    }

    @Test
    fun aTileThatWaitedOnThePreviewCardDoesNotStartItsWaitAgainOnTheCardOfTheAccount() = runComposeUiTest {
        play()
        mainClock.advanceTimeBy(1500)
        tiles = listOf(music, clock)
        mainClock.advanceTimeBy(700)
        assertTrue(alphaOf(clock) > 0f, "the clock waits again: ${alphaOf(clock)}")
        assertEquals(0f, alphaOf(music))
    }

    @Test
    fun aTileThatHasArrivedStaysWhenTheCardOfTheAccountBringsOneMoreTile() = runComposeUiTest {
        visibility.value = Visibility.SHOWN
        play()
        mainClock.advanceTimeBy(150)
        val before = alphaOf(clock)
        tiles = listOf(weather, clock)
        mainClock.advanceTimeByFrame()
        assertTrue(alphaOf(clock) >= before, "the clock went back from $before to ${alphaOf(clock)}")
        assertTrue(alphaOf(weather) < 0.5f, "the new tile popped in at ${alphaOf(weather)}")
    }

    @Test
    fun aTileAddedAfterTheArrivalIsNotHeldBack() = runComposeUiTest {
        visibility.value = Visibility.SHOWN
        play()
        mainClock.advanceTimeBy(2000)
        tiles = listOf(clock, weather)
        mainClock.advanceTimeByFrame()
        assertEquals(1f, alphaOf(weather))
    }
}
