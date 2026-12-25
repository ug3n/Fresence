package app.fresence.ui.editor

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import app.fresence.card.tile.CHESS_ELEMENT
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.platform.CommandShell
import fresence.content.v1.ChessTile
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.MeasureTile
import fresence.local.v1.Command
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private object ShellPlatform : BarePlatform() {
    override val commandShell = CommandShell.SH
}

private val Mood = Command(id = "mood", command = "echo ok", interval_s = 60, label = "Mood")
private val MoodTile = WireWidget(measure = MeasureTile(ref = ElementRef(element = "cmd_mood"))).at(col = 0, row = 0, cols = 2, rows = 1)
private val ChessRating = WireWidget(chess = ChessTile(ref = ElementRef(element = CHESS_ELEMENT)), forms = listOf(Form.FORM_RATING))
    .at(col = 0, row = 0, cols = 2, rows = 1)

@OptIn(ExperimentalTestApi::class)
class EditorValuesTest : MainClockTest() {
    private fun withEditor(row: List<WireWidget>, commands: List<Command> = emptyList(), check: ComposeUiTest.(SampleAgent) -> Unit) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = row, commands = commands) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, TALL_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent, platform = ShellPlatform)
            check(agent)
        }
    }

    private fun ComposeUiTest.openCellOf(col: Int) {
        onRoot().performTouchInput { click(grids().row.cellCenter(col = col, row = 0, cols = 1, rows = 1)) }
        mainClock.advanceTimeBy(HOVER_MS)
    }

    @Test
    fun aNewCommandTileGetsTheCommandElement() = withEditor(row = emptyList()) { agent ->
        openCellOf(col = 0)
        onAllNodesWithText("Command").onFirst().performClick()
        mainClock.advanceTimeBy(SAVE_MS)

        val command = agent.commands().single()
        assertEquals("current_user", command.id)
        assertEquals("cmd_current_user", agent.rowNow().single().measure?.ref?.element)
    }

    @Test
    fun thePhotosGalleryCardIsNotTruncatedToPhotosAnd() = withEditor(row = emptyList()) {
        openCellOf(col = 0)
        onNodeWithText("Photos and videos").assertDoesNotExist()
        onAllNodesWithText("Photos").assertCountEquals(2)
    }

    @Test
    fun aNoteValueIsSavedAsATextTile() = withEditor(row = emptyList()) { agent ->
        openCellOf(col = 0)
        onAllNodesWithText("Text").onFirst().performClick()
        mainClock.advanceTimeBy(SAVE_MS)

        val tile = agent.rowNow().single()
        assertNull(tile.measure)
        assertEquals("Buy milk and bread", tile.text?.text)
        assertEquals(emptyList(), agent.commands())
    }

    @Test
    fun aCommandLabelSetInSettingsSurvivesAnEditorEdit() = withEditor(row = listOf(MoodTile), commands = listOf(Mood)) { agent ->
        openCellOf(col = 0)
        onAllNodesWithText("echo ok").onFirst().performTextReplacement("echo ok!")
        mainClock.advanceTimeBy(SAVE_MS)

        assertEquals(listOf(Mood.copy(command = "echo ok!")), agent.commands())
    }

    @Test
    fun clearingACommandTextRemovesTheCommand() = withEditor(row = listOf(MoodTile), commands = listOf(Mood)) { agent ->
        openCellOf(col = 0)
        onAllNodesWithText("echo ok").onFirst().performTextReplacement("")
        mainClock.advanceTimeBy(SAVE_MS)

        assertEquals(emptyList(), agent.commands())
    }

    @Test
    fun clearingACommandTextRemovesItEvenWhenTheFieldRepeatsTheOldTextBeforeTheNextFrame() =
        withEditor(row = listOf(MoodTile), commands = listOf(Mood)) { agent ->
            openCellOf(col = 0)
            val field = onAllNodesWithText("echo ok").onFirst()
            field.performTextReplacement("")
            field.performTextReplacement("echo ok")
            mainClock.advanceTimeBy(SAVE_MS)

            assertEquals(emptyList(), agent.commands())
        }

    @Test
    fun aNameTypedFasterThanAFrameKeepsEveryCharacter() = withEditor(row = listOf(MoodTile), commands = listOf(Mood)) { agent ->
        openCellOf(col = 0)
        val name = onNode(hasSetTextAction() and hasText("Name"))
        name.performClick()
        mainClock.advanceTimeByFrame()
        name.performTextInput("a")
        name.performTextInput("b")
        name.performTextInput("c")
        mainClock.advanceTimeBy(SAVE_MS)

        assertEquals("abc", agent.rowNow().single().label)
    }

    @Test
    fun theIntervalOfACommandIsEditedWithoutLosingItsLabel() = withEditor(row = listOf(MoodTile), commands = listOf(Mood)) { agent ->
        openCellOf(col = 0)
        onNode(hasSetTextAction() and hasText("1")).performTextReplacement("10")
        mainClock.advanceTimeBy(SAVE_MS)

        assertEquals(listOf(Mood.copy(interval_s = 600)), agent.commands())
    }

    @Test
    fun theChessUserTypedInThePanelReachesTheAccount() = withEditor(row = listOf(ChessRating)) { agent ->
        openCellOf(col = 0)
        onNodeWithText("chess.com username").performTextReplacement("magnus")
        mainClock.advanceTimeBy(SAVE_MS)

        val settings = assertNotNull(agent.model.value.me?.content?.settings)
        assertEquals("magnus", settings.chess_user)
        onNodeWithText("magnus").assertExists()
    }
}
