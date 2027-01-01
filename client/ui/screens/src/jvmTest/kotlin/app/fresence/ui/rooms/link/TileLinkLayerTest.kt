package app.fresence.ui.rooms.link

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.card.scene.TileSpot
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.rooms.LocalFriendLinks
import app.fresence.uikit.runComposeUiTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TileLinkLayerTest {
    private val agent = SampleAgent(DemoClock())
    private val opened = mutableListOf<String>()
    private val links = TileLinkAsk({ agent.model.value.config }, agent::editConfig, CoroutineScope(Dispatchers.Unconfined))

    private fun ComposeUiTest.asked(address: String, screen: Modifier = Modifier) {
        setContent { MaterialTheme { CompositionLocalProvider(LocalFriendLinks provides links) { Box(screen) { TileLinkLayer() } } } }
        links.tapped(address, "Nika", TileSpot(Rect(0f, 0f, 100f, 100f), Color.Black)) { opened += it }
        waitForIdle()
    }

    private fun ComposeUiTest.press(label: String) {
        onNodeWithText(label).performTouchInput { click() }
        waitForIdle()
    }

    @Test
    fun cancelOpensNothingAndTheHostIsAskedAboutAgain() = runComposeUiTest {
        asked("https://a.example/one")
        onNodeWithText("a.example").assertExists()
        onNodeWithText("A link from Nika's tile").assertExists()
        press("Cancel")
        assertEquals(emptyList(), opened)
        onNodeWithText("a.example").assertDoesNotExist()
        links.tapped("https://a.example/one", "Nika", TileSpot(Rect.Zero, Color.Black)) { opened += it }
        waitForIdle()
        onNodeWithText("a.example").assertExists()
    }

    @Test
    fun openOpensTheAddressAndTheQuestionLeaves() = runComposeUiTest {
        asked("https://a.example/one")
        press("Open")
        assertEquals(listOf("https://a.example/one"), opened)
        onNodeWithText("a.example").assertDoesNotExist()
    }

    @Test
    fun aHostLongerThanTheScreenIsWholeAndTheAnswersStayInReach() = runComposeUiTest {
        val host = List(4) { "a".repeat(60) }.joinToString(".")
        asked("https://$host/")
        onNodeWithText(host).assertExists()
        press("Open")
        assertEquals(listOf("https://$host/"), opened)
    }

    @Test
    fun aHostTooLongForTheQuestionOpensOnItsDomainEnd() = runComposeUiTest {
        asked("https://${List(4) { "a".repeat(60) }.joinToString(".")}/", Modifier.size(320.dp, 420.dp))
        val range = onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue(range.maxValue() > 0f)
        assertEquals(range.maxValue(), range.value())
    }
}
