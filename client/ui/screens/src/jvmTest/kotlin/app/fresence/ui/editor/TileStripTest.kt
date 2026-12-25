package app.fresence.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.ValueShape
import app.fresence.card.tile.shownForm
import app.fresence.ui.app.TileTime
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Background
import fresence.content.v1.BatteryTile
import fresence.content.v1.Color
import fresence.content.v1.Form
import fresence.content.v1.MeasureTile
import fresence.content.v1.OnMissing
import fresence.content.v1.WeatherTile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val PANEL = "widget_panel"

private fun weather(form: Form) = WireWidget(weather = WeatherTile(), forms = listOf(form)).at(0, 0, 2, 2)

private fun WireWidget.offer(opened: WireWidget = this) = faces(opened, ValueShape.FILL, typedUrl = null)

class TileFacesOfferTest {
    @Test
    fun exactlyOneCopyIsTheTileAsItIs() {
        val tiles = listOf(
            clockTile(cols = 2, rows = 2),
            clockTile(cols = 2, rows = 2).copy(color = Color.COLOR_PRIMARY),
            clockTile(cols = 2, rows = 2).copy(background = Background(url = "https://example.com/a.png")),
            weather(Form.FORM_SKY),
            weather(Form.FORM_TEMP).copy(color = Color.COLOR_TERTIARY),
            WireWidget(battery = BatteryTile(), color = Color.COLOR_PRIMARY).at(0, 0),
        )
        tiles.forEach { tile ->
            val chosen = tile.offer().filter { it.chosen }
            assertEquals(1, chosen.size, "$tile has ${chosen.size} chosen copies")
            assertEquals(tile.shownForm, chosen.single().widget.shownForm)
            assertEquals(tile.color, chosen.single().widget.color)
            assertEquals(tile.background, chosen.single().widget.background)
        }
    }

    @Test
    fun aChoiceKeepsWhatTheStripDoesNotOffer() {
        val tile = clockTile(cols = 2, rows = 2, label = "Tokyo").copy(on_missing = OnMissing.ON_MISSING_DIM)
        tile.offer().forEach {
            assertEquals(tile, it.widget.copy(forms = tile.forms, background = null), "the choice changed more than the look")
        }
    }

    @Test
    fun aTileWithItsOwnColorKeepsItInEveryFormAndOffersOnePlainCopy() {
        val tile = clockTile(cols = 2, rows = 2).copy(color = Color.COLOR_PRIMARY)
        val plain = tile.offer().filter { it.background == null && it.widget.color == Color.COLOR_UNSPECIFIED }
        assertEquals(1, plain.size)
        val reset = plain.single().widget
        assertTrue(reset.offer(opened = tile).any { it.widget.color == Color.COLOR_PRIMARY }, "the color is gone after No color was tried")
        assertTrue(clockTile(cols = 2, rows = 2).offer().none { it.widget.color != Color.COLOR_UNSPECIFIED })
    }

    @Test
    fun aSkyHidesTheTileColorSoItHasNoPlainCopy() {
        val sky = weather(Form.FORM_SKY).copy(color = Color.COLOR_PRIMARY)
        assertTrue(sky.offer().none { it.widget.color == Color.COLOR_UNSPECIFIED })
    }

    @Test
    fun aBackgroundReplacesAnotherAndAFormDropsIt() {
        val tile = clockTile(cols = 2, rows = 2).copy(background = Background(url = "https://example.com/a.png"))
        val (backgrounds, forms) = tile.offer().partition { it.background != null }
        assertEquals(BackgroundKind.entries, backgrounds.map { it.background })
        assertEquals(backgrounds.map { it.background }, backgrounds.map { it.widget.background?.kind })
        forms.forEach { assertNull(it.widget.background) }
    }

    @Test
    fun aChoiceMovesNoCopyBeforeIt() {
        val sky = weather(Form.FORM_SKY)
        val forms = sky.offer().map { it.widget.shownForm }
        sky.offer().forEach { choice ->
            assertEquals(forms, choice.widget.offer(opened = sky).take(forms.size).map { it.widget.shownForm })
        }
    }
}

class TileStripPeekTest {
    private val gap = 12f

    private fun shownOfTheNext(width: Float, room: Float): Float = (room % (width + gap)) / width

    @Test
    fun copiesThatFillTheWidthExactlyShrinkSoTheNextOneShows() {
        for (roomiest in 60..220) {
            val width = widthShowingTheNext(roomiest.dp, columns = 8, room = 399.dp).value
            assertTrue(width <= roomiest, "$roomiest dp copies grew to $width")
            assertTrue(shownOfTheNext(width, 399f) >= 0.249f, "$roomiest dp copies at $width dp hide that the strip scrolls")
        }
    }

    @Test
    fun copiesThatAllFitKeepTheirSize() {
        assertEquals(120.dp, widthShowingTheNext(120.dp, columns = 3, room = 399.dp))
    }
}

@OptIn(ExperimentalTestApi::class)
class TileStripTest {
    private val widget = mutableStateOf(weather(Form.FORM_SKY))

    private fun ComposeUiTest.panel(room: Dp?, width: Dp = 360.dp) = panel(mutableStateOf(room), width)

    private fun ComposeUiTest.panel(room: State<Dp?>, width: Dp = 360.dp) {
        setContent {
            val runner = rememberRunner(rememberCoroutineScope())
            TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
                MaterialTheme {
                    Box(Modifier.width(width).testTag(PANEL)) {
                        LazyColumn { widgetPanel(widget.value, PanelContent(room = room.value), PanelActions(onChange = { widget.value = it }), tile = "tile") }
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.copies(): Map<String, Rect> =
        onAllNodes(isSelectable() and SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription)).fetchSemanticsNodes()
            .associate { it.config[SemanticsProperties.ContentDescription].single() to it.boundsInRoot }

    private fun ComposeUiTest.chosen(name: String): Boolean? =
        onNodeWithContentDescription(name).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected)

    @Test
    fun aTappedCopyBecomesTheTileAndTheOthersStayInPlace() = runComposeUiTest {
        panel(room = 260.dp)
        val before = copies()
        onNodeWithContentDescription("Temperature").performClick()
        waitForIdle()
        assertEquals(Form.FORM_TEMP, widget.value.shownForm)
        assertEquals(true, chosen("Temperature"))
        assertEquals(false, chosen("Sky"))
        assertEquals(before, copies().filterKeys { it in before }, "the copies moved under the finger")
        assertTrue(before.values.maxOf { it.right } >= with(density) { 340.dp.toPx() }, "the strip leaves its right side empty: $before")
    }

    @Test
    fun thePanelFillsItsRoomAndAFieldThatUnfoldsDoesNotResizeTheCopies() = runComposeUiTest {
        widget.value = clockTile(cols = 2, rows = 2)
        panel(room = 240.dp)
        val height = onNodeWithTag(PANEL).fetchSemanticsNode().size.height
        assertTrue(height <= with(density) { 240.dp.roundToPx() } + 1, "the panel is $height px in 240 dp of room")
        val before = copies()
        onNodeWithContentDescription("Link").performClick()
        waitForIdle()
        assertEquals(before.mapValues { it.value.size }, copies().mapValues { it.value.size })
        assertTrue(onNodeWithTag(PANEL).fetchSemanticsNode().size.height > height, "the link field did not unfold")
    }

    @Test
    fun aTileWithOneLookHasNoStrip() = runComposeUiTest {
        widget.value = WireWidget(battery = BatteryTile()).at(0, 0)
        panel(room = 240.dp)
        assertEquals(emptyMap(), copies())
    }

    @Test
    fun aTileWithOneLookShowsItselfInTheDesktopPane() = runComposeUiTest {
        widget.value = WireWidget(battery = BatteryTile()).at(0, 0)
        val room = mutableStateOf<Dp?>(240.dp)
        panel(room)
        val sheet = onNodeWithTag(PANEL).fetchSemanticsNode().size.height
        room.value = null
        waitForIdle()
        val pane = onNodeWithTag(PANEL).fetchSemanticsNode().size.height
        assertTrue(pane - sheet >= with(density) { 100.dp.toPx() }, "the pane is $pane px high, the sheet $sheet px")
    }

    @Test
    fun copiesOfASmallTileStandThreeInARowInTheDesktopPane() = runComposeUiTest {
        widget.value = clockTile()
        panel(room = null)
        val copies = copies().values
        assertEquals(3, copies.count { it.top == copies.minOf { copy -> copy.top } })
    }

    @Test
    fun copiesThatDoNotFitTheDesktopPaneWrapInsideIt() = runComposeUiTest {
        widget.value = WireWidget(measure = MeasureTile(), forms = listOf(Form.FORM_CLOCK)).at(0, 0, 2, 2)
        panel(room = null)
        val strip = copies().values
        val last = onNodeWithContentDescription("Link").fetchSemanticsNode().boundsInRoot
        assertTrue(strip.isNotEmpty() && last.right <= with(density) { 360.dp.toPx() }, "a copy leaves the pane")
    }

    @Test
    fun wideCopiesFillTheDesktopPaneInsteadOfLeavingHalfOfItEmpty() = runComposeUiTest {
        widget.value = clockTile(cols = 4, rows = 1)
        panel(room = null, width = 344.dp)
        val right = copies().values.maxOf { it.right }
        assertTrue(right >= with(density) { 320.dp.toPx() } && right <= with(density) { 344.dp.toPx() }, "the copies end at $right px")
    }
}
