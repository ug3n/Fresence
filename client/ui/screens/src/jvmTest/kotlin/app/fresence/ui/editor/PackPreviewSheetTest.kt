package app.fresence.ui.editor

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.demo.demoPackCode
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.platform.LayoutClass
import fresence.content.v1.Layout
import fresence.content.v1.Pack
import fresence.content.v1.Place
import fresence.content.v1.TextTile
import fresence.content.v1.Widget
import kotlin.test.Test
import kotlin.test.assertEquals

private val Night = Pack(
    id = "night",
    name = "Night shift",
    layout = Layout(row = listOf(Widget(place = Place(col = 0, row = 0, cols = 4, rows = 1), text = TextTile(text = "rating to two")))),
)

@OptIn(ExperimentalTestApi::class)
class PackPreviewSheetTest : MainClockTest() {
    private val clock = DemoClock()

    private fun state(on: Agent = SampleAgent(clock)) = closing(PackPreviewState(on, "fresence://pack/" + demoPackCode(Night), clock))

    private fun ComposeUiTest.show(state: PackPreviewState, onDismiss: () -> Unit) = setContent {
        MaterialTheme { TileTime(clock.now()) { WithRunner { PackPreviewSheet(state, onDismiss, layout = LayoutClass.DESKTOP) } } }
    }

    @Test
    fun notNowIsAFullWidthTonalButtonAndUseThisSetIsAsTallAsIt() = runOnMainClock {
        show(state(), {})
        waitForIdle()

        val notNow = onNode(hasText("Not now") and hasClickAction())
        val use = onNode(hasText("Use this set") and hasClickAction())
        notNow.assertHeightIsAtLeast(56.dp)
        use.assertHeightIsAtLeast(56.dp)
        assertEquals(
            use.fetchSemanticsNode().boundsInRoot.width,
            notNow.fetchSemanticsNode().boundsInRoot.width,
            "Not now is not as wide as the primary",
        )
    }

    @Test
    fun notNowStillDismissesThePreview() = runOnMainClock {
        var dismisses = 0
        show(state(), { dismisses++ })
        waitForIdle()

        onNodeWithText("Not now").performClick()

        assertEquals(1, dismisses)
    }

    @Test
    fun aPackThatDoesNotOpenHasNoCloseButtonBesideItsRetry() = runOnMainClock {
        val failing = object : Agent by SampleAgent(clock) {
            override suspend fun openPack(code: String): Pack = throw ClientError.NotFound("pack_missing")
        }
        show(state(failing), {})
        waitForIdle()

        onNodeWithText("Close").assertDoesNotExist()
        onNodeWithText("Not now").assertDoesNotExist()
    }
}
