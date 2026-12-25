package app.fresence.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.demo.demoPackCode
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.IncomingLink
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.runSkikoOnMainClock
import fresence.content.v1.Layout
import fresence.content.v1.Pack
import fresence.content.v1.Place
import fresence.content.v1.TextTile
import fresence.content.v1.Widget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private val Quiet = Pack(
    id = "quiet",
    name = "Quiet evening",
    layout = Layout(row = listOf(Widget(place = Place(col = 0, row = 0, cols = 4, rows = 1), text = TextTile(text = "offline until 9")))),
)

@OptIn(ExperimentalTestApi::class)
class IncomingPackShellTest : MainClockTest() {
    private val actions = CoroutineScope(Dispatchers.Unconfined)
    private val agent = SampleAgent(DemoClock())
    private val state = AppState(agent, "0.30.1", actions) {}

    private val main get() = agent.model.value.me!!.content.main_card?.layout

    private fun androidx.compose.ui.test.ComposeUiTest.open(code: String) {
        setContent { TestShell(state, BarePlatform(), actions, computer = false) }
        waitForIdle()
        state.open(IncomingLink.Pack("https://fresence.ug3n.com/p#$code"))
        waitForIdle()
    }

    @Test
    fun usingTheSetFromAPackLinkChangesTheMainCardAndClosesThePreview() = runSkikoOnMainClock {
        open(demoPackCode(Quiet))

        onNodeWithText("Quiet evening").assertExists()
        onNodeWithText("Use this set").performClick()
        waitForIdle()

        assertNull(state.incoming)
        assertEquals(Quiet.layout, main?.withoutIds())
        onNodeWithText("Quiet evening").assertDoesNotExist()
    }

    @Test
    fun notNowClosesThePreviewAndKeepsTheMainCard() = runSkikoOnMainClock {
        val before = main
        open(demoPackCode(Quiet))

        onNodeWithText("Not now").performClick()
        waitForIdle()

        assertNull(state.incoming)
        assertEquals(before, main)
    }

    @Test
    fun aBrokenCodeIsRefusedWithNoButtonAndAClickOutsideClearsTheLink() = runSkikoOnMainClock {
        val before = main
        open("not-a-pack")

        onNodeWithText("The pack link is damaged").assertExists()
        onNodeWithText("Close").assertDoesNotExist()
        assertNotNull(state.incoming)
        onAllNodes(isRoot()).onFirst().performMouseInput { click(Offset(4f, 4f)) }
        waitForIdle()

        assertNull(state.incoming)
        assertEquals(before, main)
    }
}
