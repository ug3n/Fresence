package app.fresence.ui.editor

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import app.fresence.ui.app.WithRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val SETTLE_MS = 1_000L

@OptIn(ExperimentalTestApi::class)
class IconPickerTest {
    @Test
    fun doneWithBlankQuerySelectsNothing() {
        val picked = mutableListOf<String?>()
        runComposeUiTest {
            setContent {
                val runner = rememberRunner(rememberCoroutineScope())
                WithRunner(runner) { MaterialTheme { IconPicker(selected = null) { picked += it } } }
            }
            onNodeWithText("Icon").performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            onNode(hasSetTextAction()).performImeAction()
            mainClock.advanceTimeBy(SETTLE_MS)
            assertEquals(emptyList<String?>(), picked)
        }
    }

    @Test
    fun doneWithAQuerySelectsTheBestMatch() {
        val picked = mutableListOf<String?>()
        runComposeUiTest {
            setContent {
                val runner = rememberRunner(rememberCoroutineScope())
                WithRunner(runner) { MaterialTheme { IconPicker(selected = null) { picked += it } } }
            }
            onNodeWithText("Icon").performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            onNode(hasSetTextAction()).performTextInput("home")
            mainClock.advanceTimeBy(SETTLE_MS)
            onNode(hasSetTextAction()).performImeAction()
            mainClock.advanceTimeBy(SETTLE_MS)
            assertEquals(listOf<String?>("home"), picked)
        }
    }
}
