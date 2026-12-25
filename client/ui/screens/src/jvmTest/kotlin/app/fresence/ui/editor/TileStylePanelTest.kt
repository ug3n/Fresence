package app.fresence.ui.editor

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.Place
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.tile
import app.fresence.ui.app.TileTime
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.textLayout
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.time.Instant

private const val ON_MISSING = "When there is no data"

@OptIn(ExperimentalTestApi::class)
class TileStylePanelTest {
    private val place = Place(col = 0, row = 0, cols = 2, rows = 2)

    private fun ComposeUiTest.panel(widget: WireWidget, fontScale: Float = 1f) {
        setContent {
            val runner = rememberRunner(rememberCoroutineScope())
            TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    MaterialTheme {
                        LazyColumn { widgetPanel(widget = widget, content = PanelContent(), actions = PanelActions(onChange = {}), tile = "tile") }
                    }
                }
            }
        }
    }

    @Test
    fun theDimAndHideLabelsAreNotCutAtTheLargestFontScale() = runComposeUiTest {
        panel(tile(WidgetKind.BATTERY, place), fontScale = 2f)
        listOf("Dim", "Hide").forEach {
            val layout = assertNotNull(onNodeWithText(it, useUnmergedTree = true).fetchSemanticsNode().textLayout())
            assertFalse(layout.didOverflowHeight, "\"$it\" shows ${layout.size.height} px of ${layout.multiParagraph.height}")
        }
    }

    @Test
    fun theDimAndHideButtonsStayCompactAtTheNormalFontScale() = runComposeUiTest {
        panel(tile(WidgetKind.BATTERY, place))
        onNodeWithText("Dim").assertHeightIsEqualTo(32.dp)
    }

    @Test
    fun aClockTileOffersItsEdits() = runComposeUiTest {
        panel(tile(WidgetKind.CLOCK, place))
        onNodeWithText(ON_MISSING).assertExists()
    }

    @Test
    fun aBatteryTileOffersItsStyleEdits() = runComposeUiTest {
        panel(tile(WidgetKind.BATTERY, place))
        onNodeWithText(ON_MISSING).assertExists()
        onNodeWithText("Shape").assertDoesNotExist()
    }
}
