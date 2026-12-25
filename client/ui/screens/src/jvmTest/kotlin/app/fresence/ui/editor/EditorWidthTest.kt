package app.fresence.ui.editor

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.Dp
import app.fresence.ui.platform.LayoutClass
import app.fresence.uikit.runDesktopComposeUiTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

private const val WINDOW_HEIGHT = 700
private const val JUMP_TOLERANCE_DP = 8f

@OptIn(ExperimentalTestApi::class)
class EditorWidthTest {
    private fun desktopEditorWidth(windowWidth: Int): Dp {
        var width = Dp.Unspecified
        runDesktopComposeUiTest(windowWidth, WINDOW_HEIGHT) {
            setContent { width = editorWidth(LayoutClass.DESKTOP) }
            waitForIdle()
        }
        return width
    }

    @Test
    fun theDesktopEditorCardDoesNotGrowWhenTheWindowNarrowsPast1200Dp() {
        val wide = desktopEditorWidth(1201)
        val narrow = desktopEditorWidth(1199)
        assertTrue(abs(wide.value - narrow.value) <= JUMP_TOLERANCE_DP, "editor card $wide at 1201 dp but $narrow at 1199 dp")
    }
}
