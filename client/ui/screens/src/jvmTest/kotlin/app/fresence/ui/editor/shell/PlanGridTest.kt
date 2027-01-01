package app.fresence.ui.editor.shell

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.textLayout
import fresence.content.v1.PlanCell
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val PHRASE = "the time where I am"
private const val SOURCE = "this computer"

@OptIn(ExperimentalTestApi::class)
class PlanGridTest {
    private fun ComposeUiTest.smallCell(side: Dp, fontScale: Float) = setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            MaterialTheme { PlanPhrase(PlanCell(phrase = PHRASE, source = SOURCE), struck = false, Modifier.size(side)) }
        }
    }

    private fun ComposeUiTest.assertNotCutByHeight(text: String) {
        val layout = assertNotNull(onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().textLayout())
        assertTrue(layout.size.height >= layout.multiParagraph.height, "\"$text\" shows ${layout.size.height} px of ${layout.multiParagraph.height}")
    }

    @Test
    fun theSourceOfASmallCellIsNotCutByHeightOnANarrowPhoneWithLargeText() = runComposeUiTest {
        smallCell(68.dp, fontScale = 1.3f)
        assertNotCutByHeight(SOURCE)
        assertNotCutByHeight(PHRASE)
    }

    @Test
    fun theSourceOfASmallCellIsNotCutByHeightAtTheLargestFontScale() = runComposeUiTest {
        smallCell(82.dp, fontScale = 2f)
        assertNotCutByHeight(SOURCE)
        assertNotCutByHeight(PHRASE)
    }
}
