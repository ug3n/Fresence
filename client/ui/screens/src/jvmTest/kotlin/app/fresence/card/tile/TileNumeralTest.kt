package app.fresence.card.tile

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.Place
import app.fresence.ui.app.TileTime
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.flexFamily
import kotlin.test.Test
import kotlin.test.assertEquals

private val Cell = 80.dp

@OptIn(ExperimentalTestApi::class)
class TileNumeralTest {
    @Test
    fun ratingTemperatureAndChargeShareTheClockFamily() = runComposeUiTest {
        fun edge(kind: WidgetKind, name: (Edge) -> Boolean) = TileCases.ruleEdges.getValue(kind).first(name)
        val chess = edge(WidgetKind.CHESS) { it.element(CHESS_ELEMENT)?.chess?.rating?.let { r -> r > 0 } == true }
        val weather = edge(WidgetKind.WEATHER) { it.element(WEATHER_ELEMENT)?.weather != null }
        val battery = edge(WidgetKind.MEASURE) { it.name == "battery full, on battery" }
        val tiles = listOf(
            tile(WidgetKind.CHESS, Place(col = 0, cols = 2, row = 0, rows = 2)) to chess,
            tile(WidgetKind.WEATHER, Place(col = 0, cols = 2, row = 0, rows = 1), form = fresence.content.v1.Form.FORM_TEMP) to weather,
            tile(WidgetKind.BATTERY, Place(col = 0, cols = 1, row = 0, rows = 1)) to battery,
        )
        var clock: FontFamily? = null
        setContent {
            clock = flexFamily(100f, 700, 100f)
            MaterialTheme {
                Column {
                    tiles.forEach { (widget, edge) ->
                        TileTime(edge.now) {
                            WidgetTile(stateView(widget, edge), null, null, false, Modifier.requiredSize(Cell * widget.cols, Cell * widget.rows))
                        }
                    }
                }
            }
        }
        val numerals = listOf("rating", "temp", "first_value").map { SemanticsMatcher.expectValue(TileSlot, it) }
        val values = onAllNodes(numerals.reduce { all, one -> all or one }, useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap { it.withText() }
        assertEquals(3, values.size, "one numeral per tile, found ${values.map { it.config[SemanticsProperties.Text] }}")
        values.forEach { assertEquals(clock, it.layout().layoutInput.style.fontFamily, "\"${it.config[SemanticsProperties.Text]}\" in another family") }
    }
}

private fun SemanticsNode.withText(): List<SemanticsNode> =
    (if (config.getOrNull(SemanticsActions.GetTextLayoutResult) != null && config.getOrNull(SemanticsProperties.Text) != null) listOf(this) else emptyList()) +
        children.flatMap { it.withText() }

private fun SemanticsNode.layout(): TextLayoutResult =
    mutableListOf<TextLayoutResult>().also { config[SemanticsActions.GetTextLayoutResult].action?.invoke(it) }.first()
