package app.fresence.uikit

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RecompositionsTest {
    @Test
    fun aStateReadInOneScopeRecomposesThatScopeOnce() = runComposeUiTest {
        mainClock.autoAdvance = false
        val counts = Recompositions()
        var value by mutableIntStateOf(0)
        setContent {
            counts.Observe()
            Column {
                Reader { value }
                Text("static")
            }
        }
        mainClock.advanceTimeByFrame()
        counts.start()
        value = 1
        mainClock.advanceTimeByFrame()
        counts.stop()
        assertEquals(1, counts.passes)
        assertTrue(counts.scopeRuns in 1..3, counts.line("reader"))
        assertEquals(1, counts.composed("uikit.RecompositionsTest.Reader"), counts.line("reader"))
        assertTrue("RecompositionsTest.kt:" in counts.line("reader"), "the line does not say where the function is: " + counts.line("reader"))
    }

    @Test
    fun nothingIsCountedWhileNothingChanges() = runComposeUiTest {
        mainClock.autoAdvance = false
        val counts = Recompositions()
        setContent {
            counts.Observe()
            Text("static")
        }
        mainClock.advanceTimeByFrame()
        counts.start()
        repeat(5) { mainClock.advanceTimeByFrame() }
        counts.stop()
        assertEquals(0, counts.passes)
        assertEquals(0, counts.scopeRuns)
    }

    @Test
    fun theLineNamesTheBudgetVerdict() {
        val counts = Recompositions()
        assertTrue("within budget 0" in counts.line("idle", budget = 0), counts.line("idle", budget = 0))
    }

    @Composable
    private fun Reader(read: () -> Int) {
        Text("value ${read()}")
    }
}
