package app.fresence.ui.editor

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.fresence.ui.app.TileTime
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Background
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private const val ADDRESS = "https://example.com/cat.png"

@OptIn(ExperimentalTestApi::class)
class BackgroundUrlTest {
    @Test
    fun typedLinkSurvivesSwitchingTheBackgroundKind() {
        val widget = mutableStateOf(clockTile(cols = 2, rows = 2))
        runComposeUiTest {
            setContent {
                val runner = rememberRunner(rememberCoroutineScope())
                TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
                    MaterialTheme {
                        LazyColumn {
                            widgetPanel(
                                widget = widget.value,
                                content = PanelContent(),
                                actions = PanelActions(onChange = { widget.value = it }),
                                tile = "tile",
                            )
                        }
                    }
                }
            }
            onNodeWithContentDescription("Link").performClick()
            onNode(hasSetTextAction()).performTextInput(ADDRESS)
            onNodeWithContentDescription("Clock").performClick()
            onNodeWithContentDescription("Link").performClick()
            assertEquals(Background(url = ADDRESS), widget.value.background)
        }
    }
}
