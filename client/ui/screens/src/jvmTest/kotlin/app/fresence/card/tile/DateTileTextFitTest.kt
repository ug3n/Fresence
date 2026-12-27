package app.fresence.card.tile

import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.cellSize
import app.fresence.card.geometry.size
import app.fresence.card.geometry.span
import app.fresence.card.motion.LocalTileMotion
import app.fresence.model.toWire
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.uikit.LocalZone
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import fresence.content.v1.Form
import fresence.content.v1.MeasureTile
import fresence.content.v1.SectionContent
import fresence.content.v1.TimeMode
import kotlinx.datetime.TimeZone
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
@Suppress("ktlint:standard:max-line-length")
class DateTileTextFitTest {
    @Test
    fun aDateTileShowsTheDayCountWithItsUnitTheNameOrUntilTheDateAndTheIconShapeInsteadOfACalendarSheet() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
        try {
            runComposeUiTest {
                val size = mutableStateOf(GridSize(2, 1))
                val now = Instant.parse("2026-09-30T09:00:00Z")
                val date = mutableStateOf(Instant.parse("2026-10-30T00:00:00Z"))
                val mode = mutableStateOf(TimeMode.TIME_MODE_UNTIL)
                val timed = mutableStateOf(false)
                val label = mutableStateOf("")
                val cell = cellSize(304.dp)
                setContent {
                    TileTime(now, LocalDensity provides Density(1f), LocalZone provides TimeZone.UTC, LocalTileMotion provides false) {
                        val scheme = fallbackColorScheme(dark = false)
                        MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                            CompositionLocalProvider(LocalContentColor provides scheme.onSurface) {
                                val measure = if (timed.value) {
                                    MeasureTile(at = date.value.toWire())
                                } else {
                                    MeasureTile(day = date.value.toString().take(10), time_mode = mode.value)
                                }
                                val widget = tile(
                                    WidgetKind.MEASURE,
                                    Place(col = 0, row = 0, cols = size.value.cols, rows = size.value.rows),
                                    form = Form.FORM_TIMER,
                                    label = label.value,
                                ).copy(icon = "flight", measure = measure)
                                WidgetTile(
                                    stateView(widget, SectionContent()),
                                    null,
                                    null,
                                    dimmed = false,
                                    Modifier.testTag("date_tile").requiredSize(span(size.value.cols, cell), span(size.value.rows, cell)),
                                )
                            }
                        }
                    }
                }
                fun slots(): Map<String, SemanticsNode> = onAllNodes(SemanticsMatcher.keyIsDefined(TileSlot), useUnmergedTree = true).fetchSemanticsNodes()
                    .filter { node -> generateSequence(node) { it.parent }.none { it.config.getOrNull(SemanticsProperties.HideFromAccessibility) != null } }
                    .associateBy { it.config[TileSlot] }
                for (grid in listOf(GridSize(2, 1), GridSize(2, 2), GridSize(4, 1))) {
                    size.value = grid
                    waitForIdle()
                    val shown = slots()
                    assertEquals(setOf("value", "unit", "label", "glyph"), shown.keys, "$grid")
                    assertEquals("30", shown.getValue("value").text())
                    assertEquals(if (grid.rows > 1) "days left" else "days", shown.getValue("unit").text(), "$grid")
                    assertEquals("until 30\u00A0Oct", shown.getValue("label").text())
                    val value = shown.getValue("value").boundsInRoot
                    val glyph = shown.getValue("glyph").boundsInRoot
                    assertTrue(value.right <= shown.getValue("unit").boundsInRoot.left, "$grid the unit follows the count on its line")
                    assertTrue(shown.getValue("label").boundsInRoot.top >= value.bottom - 4f, "$grid the name sits under the count")
                    if (grid.rows == 1) {
                        assertTrue(glyph.left >= shown.getValue("unit").boundsInRoot.right, "$grid the icon shape sits right of the text")
                    } else {
                        val tile = onNodeWithTag("date_tile").fetchSemanticsNode().boundsInRoot
                        assertTrue(
                            glyph.right >= tile.right - 1f && glyph.top <= tile.top + 1f && glyph.left > tile.left + tile.width / 3,
                            "$grid the icon shape bleeds off the top-right corner: $glyph in $tile",
                        )
                        assertTrue(value.top >= tile.top + tile.height / 3 - 1f, "$grid the text keeps to the lower two thirds")
                    }
                }
                size.value = GridSize(2, 1)
                date.value = Instant.parse("2026-09-30T00:00:00Z")
                waitForIdle()
                assertEquals(setOf("value", "label", "glyph"), slots().keys)
                assertEquals("Today", slots().getValue("value").text())
                mode.value = TimeMode.TIME_MODE_SINCE
                date.value = now - 272.days
                waitForIdle()
                assertEquals("272", slots().getValue("value").text())
                assertEquals("days", slots().getValue("unit").text())
                assertEquals("since 1\u00A0Jan", slots().getValue("label").text())
                label.value = "No smoking"
                waitForIdle()
                assertEquals("No smoking", slots().getValue("label").text())
                label.value = "До конца испытательного срока на новой работе"
                waitForIdle()
                assertEquals("days", slots()["unit"]?.text(), "a long name is cut, the count keeps its unit")
                label.value = ""
                date.value = now + 30.days
                waitForIdle()
                assertEquals("until 30\u00A0Oct", slots().getValue("label").text(), "a day ahead counts down whatever direction was stored")
                size.value = GridSize(1, 1)
                waitForIdle()
                assertEquals("30", slots().getValue("value").text(), "a day ahead stored as since is a count, not a timestamp")
                size.value = GridSize(2, 2)
                timed.value = true
                date.value = now + 9.hours
                waitForIdle()
                assertEquals(listOf("9", "hours left", "until 18:00"), listOf("value", "unit", "label").map { slots().getValue(it).text() })
                date.value = now - 20.minutes
                waitForIdle()
                assertEquals(listOf("20", "min", "since 08:40"), listOf("value", "unit", "label").map { slots().getValue(it).text() })
                date.value = now
                waitForIdle()
                assertEquals("Now", slots().getValue("value").text())
                date.value = now + 9.hours + 3.days
                waitForIdle()
                assertEquals("3", slots().getValue("value").text(), "a moment days away counts calendar days")
                assertEquals("until 3\u00A0Oct, 18:00", slots().getValue("label").text(), "a moment days away still names its time")
            }
        } finally {
            Locale.setDefault(previous)
        }
    }
}

private fun SemanticsNode.text(): String = config.getOrNull(SemanticsProperties.Text)?.joinToString("") ?: children.joinToString("") { it.text() }
