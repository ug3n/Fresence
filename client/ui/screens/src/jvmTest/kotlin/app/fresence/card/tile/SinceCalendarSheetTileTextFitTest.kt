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
import app.fresence.uikit.LocalZone
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import fresence.content.v1.Element
import fresence.content.v1.Form
import fresence.content.v1.MeasureTile
import fresence.content.v1.SectionContent
import fresence.content.v1.TimeMode
import fresence.content.v1.TimePoint
import fresence.content.v1.Value
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
@Suppress("ktlint:standard:max-line-length")
class SinceCalendarSheetTileTextFitTest {
    @Test
    fun calendarSheetKeepsTheLabelInTheBandDropsHoursFromLongDayCountsAndShowsTheCountAloneAtLargerSizes() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
        try {
            runComposeUiTest {
                val size = mutableStateOf(GridSize(2, 1))
                val mode = mutableStateOf(TimeMode.TIME_MODE_SINCE)
                val now = Instant.parse("2026-09-30T09:00:00Z")
                val time = mutableStateOf(now - 412.days - 7.hours)
                val cell = cellSize(304.dp)
                setContent {
                    TileTime(now, LocalDensity provides Density(1f), LocalZone provides TimeZone.UTC, LocalTileMotion provides false) {
                        val scheme = fallbackColorScheme(dark = false)
                        MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                            CompositionLocalProvider(LocalContentColor provides scheme.onSurface) {
                                val widget = tile(
                                    WidgetKind.MEASURE,
                                    Place(col = 0, row = 0, cols = size.value.cols, rows = size.value.rows),
                                    form = Form.FORM_TIMER,
                                    source = "custom",
                                    label = "Together",
                                    timeMode = mode.value,
                                )
                                WidgetTile(
                                    stateView(
                                        widget,
                                        SectionContent(listOf(Element(id = "custom", value_ = Value(time = TimePoint(time = time.value.toWire()))))),
                                    ),
                                    null,
                                    null,
                                    dimmed = false,
                                    Modifier.testTag("calendar_sheet").requiredSize(span(size.value.cols, cell), span(size.value.rows, cell)),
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
                    assertEquals(setOf("label", "value", "unit"), shown.keys, "$grid")
                    assertEquals("Together", shown.getValue("label").text())
                    assertEquals("412", shown.getValue("value").text())
                    assertEquals("days", shown.getValue("unit").text())
                    val label = shown.getValue("label").boundsInRoot
                    val tileTop = onNodeWithTag("calendar_sheet").fetchSemanticsNode().boundsInRoot.top
                    assertTrue(label.bottom <= tileTop + 26f, "$grid label leaves its band: $label")
                    shown.filterKeys { it != "label" }.forEach { (id, node) ->
                        assertTrue(node.boundsInRoot.top >= label.bottom, "$grid $id overlaps the band")
                    }
                    if (grid == GridSize(2, 1)) assertTrue(shown.getValue("value").boundsInRoot.right <= shown.getValue("unit").boundsInRoot.left)
                    if (grid ==
                        GridSize(2, 2)
                    ) {
                        shown.getValue("value").boundsInRoot.let { value ->
                            assertTrue(
                                shown.getValue("unit").boundsInRoot.top in value.center.y..value.bottom + 8f,
                                "the unit sits right under the numeral",
                            )
                        }
                    }
                }
                size.value = GridSize(2, 1)
                time.value = now - 3.days - 4.hours
                waitForIdle()
                assertEquals("+4 h", slots().getValue("next").text())
                time.value = now - 5.hours - 12.minutes
                waitForIdle()
                assertEquals("5", slots().getValue("value").text())
                assertEquals("+12 min", slots().getValue("next").text())
                size.value = GridSize(2, 2)
                waitForIdle()
                assertFalse(slots().containsKey("next"), "2x2 shows the count alone")
                size.value = GridSize(2, 1)
                waitForIdle()
                mode.value = TimeMode.TIME_MODE_UNTIL
                time.value = now + 5.hours + 12.minutes
                waitForIdle()
                assertEquals("12 min", slots().getValue("next").text())
                time.value = now - 1.seconds
                waitForIdle()
                assertEquals(setOf("label", "value"), slots().keys)
                assertEquals("-", slots().getValue("value").text())
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun calendarSheetNamesThePickedDayEastAndWestOfGreenwich() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
        try {
            runComposeUiTest {
                val zone = mutableStateOf<TimeZone>(TimeZone.of("Asia/Almaty"))
                setContent {
                    TileTime(
                        Instant.parse("2026-12-27T09:00:00Z"),
                        LocalDensity provides Density(1f),
                        LocalZone provides zone.value,
                        LocalTileMotion provides false,
                    ) {
                        MaterialTheme(colorScheme = fallbackColorScheme(dark = false), typography = fresenceTypography()) {
                            val at = LocalDate(2027, 1, 26).atStartOfDayIn(zone.value)
                            val widget = tile(WidgetKind.MEASURE, Place(col = 0, row = 0, cols = 2, rows = 1), form = Form.FORM_CLOCK)
                                .copy(measure = MeasureTile(at = at.toWire(), time_mode = TimeMode.TIME_MODE_UNTIL))
                            val cell = cellSize(304.dp)
                            WidgetTile(
                                stateView(widget, SectionContent()),
                                null,
                                null,
                                dimmed = false,
                                Modifier.requiredSize(span(2, cell), span(1, cell)),
                            )
                        }
                    }
                }
                for (id in listOf("Asia/Almaty", "UTC", "America/Los_Angeles")) {
                    zone.value = TimeZone.of(id)
                    waitForIdle()
                    val label = onAllNodes(SemanticsMatcher.expectValue(TileSlot, "label"), useUnmergedTree = true).fetchSemanticsNodes().single()
                    assertEquals("26\u00A0Jan", label.text(), id)
                }
            }
        } finally {
            Locale.setDefault(previous)
        }
    }
}

private fun SemanticsNode.text(): String = config.getOrNull(SemanticsProperties.Text)?.joinToString("") ?: children.joinToString("") { it.text() }
