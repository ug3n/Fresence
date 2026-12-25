package app.fresence.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class HideWordsChipTest {
    @Test
    fun aVeryLongWordKeepsItsChipOneLineHighLikeAShortOne() = runComposeUiTest {
        val long = "longword".repeat(34)
        setContent { MaterialTheme { Words(listOf("short", long), onAdd = {}, onRemove = {}) } }
        waitForIdle()

        val short = onNodeWithText("short").getUnclippedBoundsInRoot().let { it.bottom - it.top }
        val chip = onNodeWithText(long).getUnclippedBoundsInRoot().let { it.bottom - it.top }

        assertEquals(short, chip)
    }
}
