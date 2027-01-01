package app.fresence.ui.editor.shell

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.span
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.textLayout
import fresence.content.v1.PlanAct
import fresence.content.v1.PlanActKind
import fresence.content.v1.PlanKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val PHRASE = "the time where I am"
private const val SOURCE = "this computer"
private const val WORDS = "Tap: +1"
private val Tap = PlanAct(kind = PlanActKind.PLAN_ACT_KIND_TAP, words = WORDS)

private data class Shown(val stub: Stub, val cols: Int, val rows: Int, val cell: Dp, val fontScale: Float)

@OptIn(ExperimentalTestApi::class)
class PlanGridTest {
    private var shown by mutableStateOf(Shown(Stub(PHRASE), 1, 1, 82.dp, 1f))

    private fun ComposeUiTest.showsStubs() = setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, shown.fontScale)) {
            MaterialTheme { with(shown) { StubTile(stub, cols, rows, Modifier.size(span(cols, cell), span(rows, cell))) } }
        }
    }

    private fun ComposeUiTest.assertWhole(text: String) {
        val layout = assertNotNull(onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().textLayout())
        assertTrue(layout.size.height >= layout.multiParagraph.height, "$shown cuts \"$text\" to ${layout.size.height} px of ${layout.multiParagraph.height}")
    }

    @Test
    fun noKindCutsItsWordsByHeightOnANarrowPhoneWithLargeText() = runComposeUiTest {
        showsStubs()
        for (kind in PlanKind.entries) {
            for ((cols, rows) in listOf(2 to 1, 4 to 1, 1 to 2, 2 to 2, 4 to 2)) {
                shown = Shown(Stub(PHRASE, kind, "bolt", Tap, SOURCE), cols, rows, 68.dp, 1.3f)
                waitForIdle()
                assertWhole(PHRASE)
                assertWhole(WORDS)
            }
        }
    }

    @Test
    fun aPlanOfAnOlderAppShowsThePhraseUncutAtTheLargestFontScale() = runComposeUiTest {
        showsStubs()
        for (cell in listOf(68.dp, 82.dp)) {
            for (cols in 1..2) {
                shown = Shown(Stub(PHRASE, source = SOURCE), cols, 1, cell, 2f)
                waitForIdle()
                assertWhole(PHRASE)
            }
        }
    }

    @Test
    fun aSmallTileHasNoWordsOnItAndSaysThemAloud() = runComposeUiTest {
        showsStubs()
        shown = Shown(Stub(PHRASE, PlanKind.PLAN_KIND_NUMBER, act = Tap, source = SOURCE), 1, 1, 82.dp, 1f)
        waitForIdle()
        onNodeWithText(PHRASE, useUnmergedTree = true).assertDoesNotExist()
        onNodeWithText(WORDS, useUnmergedTree = true).assertDoesNotExist()
        onNodeWithContentDescription("$PHRASE, $WORDS, $SOURCE").assertExists()
    }

    @Test
    fun anActOfAnUnknownKindKeepsItsWords() = runComposeUiTest {
        showsStubs()
        shown = Shown(Stub(PHRASE, PlanKind.PLAN_KIND_LIST, act = PlanAct(words = WORDS)), 2, 2, 82.dp, 1f)
        waitForIdle()
        onNodeWithText(WORDS, useUnmergedTree = true).assertExists()
    }

    @Test
    fun anIconThatIsNoSymbolNameFallsBackToTheKindAndThenToThePhrase() {
        assertEquals("group", Stub(PHRASE, PlanKind.PLAN_KIND_PEOPLE, "No Such!").icon)
        assertEquals(null, Stub(PHRASE, givenIcon = "No Such!").icon)
        assertEquals("smartphone", Stub(PHRASE, givenIcon = "smartphone").icon)
    }
}
