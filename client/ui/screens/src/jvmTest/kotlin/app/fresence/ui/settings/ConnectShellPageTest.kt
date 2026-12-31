package app.fresence.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.fresence.demo.DemoClock
import app.fresence.demo.shell.SampleShell
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.shell.DesktopShell
import app.fresence.model.shell.ShellFailure
import app.fresence.model.shell.ShellLink
import app.fresence.model.shell.ShellPlace
import app.fresence.model.shell.ShellRemoval
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.app.showsText
import app.fresence.ui.factory.ASK_MENU_TAG
import app.fresence.uikit.LocalNow
import app.fresence.uikit.plainText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val Steps = listOf("Open the widgets", "Drag a tile").map { ShellPlace(mapOf("en" to it), null) }
private val Known = DesktopShell("Known Shell", "Ann", Steps)
private val Codex = TileAgentProgram("codex", "Codex", starts = true, picked = true)
private val Claude = TileAgentProgram("claude", "Claude Code", starts = false, picked = false)

@OptIn(ExperimentalComposeUiApi::class)
internal class RecordingClipboard : Clipboard {
    var entry: ClipEntry? = null
        private set

    override val nativeClipboard: NativeClipboard get() = error("only the shared entry is written")

    override suspend fun getClipEntry(): ClipEntry? = entry

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        entry = clipEntry
    }
}

@OptIn(ExperimentalTestApi::class)
class ConnectShellPageTest : MainClockTest() {
    private val clipboard = RecordingClipboard()

    private fun ComposeUiTest.show(
        link: ShellLink,
        agents: List<TileAgentProgram> = listOf(Codex, Claude),
        removal: ShellRemoval = ShellRemoval.Done,
    ): SampleShell {
        val shell = SampleShell(link, agents, removal = removal)
        setContent {
            CompositionLocalProvider(LocalClipboard provides clipboard, LocalNow provides rememberUpdatedState(DemoClock().now())) {
                MaterialTheme { WithRunner { ConnectShellPage(shell, onBack = {}) } }
            }
        }
        waitForIdle()
        return shell
    }

    private fun ComposeUiTest.click(text: String) {
        onAllNodesWithText(text).onLast().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.press(name: String) {
        onNode(hasContentDescription(name) and hasClickAction()).performScrollTo().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.scrollAndClick(text: String) {
        onNodeWithText(text).performScrollTo()
        click(text)
    }

    @Test
    fun aKnownShellIsConnectedByThePickedAgentInTheLookOfTheApp() = runSkikoOnMainClock {
        val shell = show(ShellLink.Ready(Known, folder = true))
        assertTrue(showsText("Known Shell by Ann"))
        assertFalse(showsText("Match my desktop"), "a known shell has no look to choose")

        assertTrue(showsText("Connect the widgets to Known Shell"))
        press("Send")
        assertEquals("codex", shell.asked)
        assertFalse(shell.matched)
        assertTrue(showsText("Codex is connecting the widgets"))

        runOnIdle { shell.finish() }
        waitForIdle()
        assertTrue(showsText("1. Open the widgets") && showsText("2. Drag a tile"), "the steps to the widgets are not shown")
        scrollAndClick("Open the widget list")
        assertEquals(1, shell.listOpened)
    }

    @Test
    fun anUnknownShellCanAskForItsOwnLook() = runSkikoOnMainClock {
        val shell = show(ShellLink.Ready(null, folder = true))
        assertTrue(showsText("Your desktop shell"))
        onNode(isToggleable()).performScrollTo().performClick()
        waitForIdle()
        assertTrue(showsText("Above is an example from Omarchy, the agent will match yours"))
        press("Send")
        assertTrue(shell.matched)
        assertTrue(showsText("Above is an example from Omarchy, the agent will match yours"), "the chosen look was lost when the agent started")
    }

    @Test
    fun theAgentPickedInTheMenuConnects() = runSkikoOnMainClock {
        val shell = show(ShellLink.Ready(Known, folder = true), listOf(Codex.copy(picked = false), Claude.copy(starts = true)))

        pressAgentChip()
        onNode(inAgents("Claude Code")).performClick()
        waitForIdle()
        assertNull(shell.asked, "a choice in the menu started the agent")
        pressAgentChip()
        onNodeWithTag(ASK_MENU_TAG).assertDoesNotExist()

        press("Send")
        assertEquals("claude", shell.asked)
        assertTrue(showsText("Claude Code is connecting the widgets"))
    }

    @Test
    fun anAgentTheAppDoesNotStartIsNotInTheMenu() = runSkikoOnMainClock {
        show(ShellLink.Ready(Known, folder = true))
        pressAgentChip()
        onNode(inAgents("Claude Code")).assertDoesNotExist()
    }

    @Test
    fun withNoAgentTheAppStartsOnlyThePromptIsOffered() = runSkikoOnMainClock {
        val shell = show(ShellLink.Ready(Known, folder = true), listOf(Claude))
        onNode(hasContentDescription("Send")).assertDoesNotExist()
        assertTrue(showsText("No agent found. Copy the prompt for your own agent"))
        press("Copy prompt")
        assertEquals(1, shell.handedOut)
        assertEquals("Connect the Fresence widgets to my desktop shell.", clipboard.entry?.plainText())
    }

    private fun ComposeUiTest.pressAgentChip() {
        onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.DropdownList)).performScrollTo().performClick()
        waitForIdle()
    }

    private fun inAgents(name: String) = hasContentDescription(name) and hasAnyAncestor(hasTestTag(ASK_MENU_TAG))

    @Test
    fun aShellWithNoFolderOffersOnlyThePrompt() = runSkikoOnMainClock {
        val shell = show(ShellLink.Ready(null, folder = false))
        onNode(hasContentDescription("Send")).assertDoesNotExist()
        assertTrue(showsText("Connect the widgets to my shell"))
        press("Copy prompt")
        assertEquals(1, shell.handedOut)
    }

    @Test
    fun stopLeavesTheShellReadyToConnectAgain() = runSkikoOnMainClock {
        val shell = show(ShellLink.Ready(Known, folder = true))
        press("Send")
        press("Stop")
        assertIs<ShellLink.Ready>(shell.link.value)
        onNode(hasContentDescription("Send")).assertExists()
    }

    @Test
    fun aFailedRunSaysTheShellIsUntouchedUntilDismissed() = runSkikoOnMainClock {
        val shell = show(ShellLink.Ready(Known, folder = true, ShellFailure.AgentLeft("Codex")))
        assertTrue(showsText("Codex did not connect the widgets. Your shell is as it was before"))
        press("Dismiss")
        assertNull(assertIs<ShellLink.Ready>(shell.link.value).failed)
        onNode(hasContentDescription("Send")).assertExists()
    }

    @Test
    fun theWidgetsAreRemovedOnlyAfterAQuestion() = runSkikoOnMainClock {
        val shell = show(ShellLink.Connected(Known, opensList = true, byHand = false))
        scrollAndClick("Remove the widgets")
        assertIs<ShellLink.Connected>(shell.link.value)
        click("Remove")
        assertIs<ShellLink.Ready>(shell.link.value)
        onNode(hasContentDescription("Send")).assertExists()
    }

    @Test
    fun aShellEditedSinceIsLeftToAnAgentWithTheFilesNamed() = runSkikoOnMainClock {
        val changed = ShellRemoval.NeedsAgent(listOf("list.qml"), "Take them out.")
        val shell = show(ShellLink.Connected(Known, opensList = false, byHand = false), removal = changed)
        assertFalse(showsText("Open the widget list"))
        scrollAndClick("Remove the widgets")
        click("Remove")
        assertTrue(onAllNodesWithText("list.qml", substring = true).fetchSemanticsNodes().isNotEmpty())
        click("Copy prompt")
        assertEquals("Take them out.", clipboard.entry?.plainText())
        assertIs<ShellLink.Connected>(shell.link.value)
    }
}
