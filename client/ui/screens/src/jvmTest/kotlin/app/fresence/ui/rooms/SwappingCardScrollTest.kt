package app.fresence.ui.rooms

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SwappingCardScrollTest {
    @Test
    fun aCardTurningIntoAHiddenRowAtTheScrollEndDoesNotJumpTheListInOneFrame() = runComposeUiTest {
        val sealed = mutableStateOf(false)
        lateinit var state: ScrollState
        var height = 0
        setContent {
            MaterialTheme {
                state = rememberScrollState()
                LaunchedEffect(Unit) { state.scrollTo(Int.MAX_VALUE) }
                LookaheadScope {
                    Column(Modifier.height(500.dp).verticalScroll(state)) {
                        Spacer(Modifier.height(400.dp))
                        SwapContent(sealed.value, { it }, Modifier.onSizeChanged { height = it.height }) { hidden ->
                            Spacer(Modifier.fillMaxWidth().height(if (hidden) 60.dp else 190.dp))
                        }
                    }
                }
            }
        }
        waitForIdle()
        assertEquals(90, state.value)
        mainClock.autoAdvance = false
        sealed.value = true
        val seen = mutableListOf<Pair<Int, Int>>()
        repeat(30) {
            mainClock.advanceTimeByFrame()
            seen += state.value to height
        }
        val tooFar = seen.filter { (scroll, h) -> scroll < 400 + h - 500 - 1 }
        assertTrue(tooFar.isEmpty(), "scroll ran ahead of the card height (scroll, height): $tooFar")
        assertTrue(seen.first().second > 150, "the card height at the first frame: ${seen.first()}")
        assertEquals(60, seen.last().second)
    }

    @Test
    fun aCardSwappingBackInTheMiddleOfTheSwapSettlesAtItsOwnHeightWithoutAJump() = runComposeUiTest {
        val sealed = mutableStateOf(false)
        var height = 0
        setContent {
            MaterialTheme {
                LookaheadScope {
                    Column(Modifier.height(500.dp)) {
                        SwapContent(sealed.value, { it }, Modifier.onSizeChanged { height = it.height }) { hidden ->
                            Spacer(Modifier.fillMaxWidth().height(if (hidden) 60.dp else 190.dp))
                        }
                    }
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        sealed.value = true
        repeat(4) { mainClock.advanceTimeByFrame() }
        val before = height
        sealed.value = false
        mainClock.advanceTimeByFrame()
        assertTrue(kotlin.math.abs(height - before) <= 40, "height jumped from $before to $height")
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(190, height)
    }
}
