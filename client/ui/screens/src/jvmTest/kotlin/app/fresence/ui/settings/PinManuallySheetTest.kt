package app.fresence.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import app.fresence.ui.app.WithRunner
import app.fresence.uikit.runSkikoComposeUiTest
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class PinManuallySheetTest {
    @Test
    fun theManualSheetIsAnInfoSheetWithNoGotItButton() = runSkikoComposeUiTest {
        setContent { MaterialTheme { WithRunner { PinManuallySheet(onDismiss = {}) } } }
        waitForIdle()

        onNodeWithText("Add from the home screen").assertExists()
        onNodeWithText("Got it").assertDoesNotExist()
    }
}
