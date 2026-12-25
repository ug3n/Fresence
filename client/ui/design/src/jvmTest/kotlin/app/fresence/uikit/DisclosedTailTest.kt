package app.fresence.uikit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SECTION = "section"
private const val FULL = 66
private const val FRAME_MS = 16L

@OptIn(ExperimentalTestApi::class)
class DisclosedTailTest {
    @Test
    fun aRevealedSectionIsNotLeftCutByFewDpForLongBeforeItIsWhole() = runSkikoComposeUiTest {
        val shown = mutableStateOf<Int?>(null)
        setContent {
            MaterialTheme {
                Column {
                    Disclosed(shown.value, Modifier.testTag(SECTION)) { Box(Modifier.height(FULL.dp)) }
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        shown.value = 1
        val heights = mutableListOf<Int>()
        repeat(60) {
            mainClock.advanceTimeBy(FRAME_MS)
            heights += onNodeWithTag(SECTION, useUnmergedTree = true).fetchSemanticsNode().size.height
        }
        val cut = heights.count { it in FULL - 5 until FULL }
        assertEquals(FULL, heights.last(), "never whole: $heights")
        assertTrue(cut <= 4, "$cut frames cut by under 5 dp: $heights")
    }
}
