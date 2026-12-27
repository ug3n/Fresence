package app.fresence.card.grid

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.TileGap
import app.fresence.card.geometry.cellSize
import app.fresence.card.geometry.span
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.tile.FitFontSize
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.WidgetTile
import app.fresence.card.tile.cols
import app.fresence.card.tile.elements
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.label
import app.fresence.card.tile.rows
import app.fresence.card.tile.shown
import app.fresence.card.tile.source
import app.fresence.card.tile.tile
import app.fresence.card.tile.views
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.fresenceTypography
import fresence.content.v1.Widget
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val PHONE_DENSITY = 2.75f

@OptIn(ExperimentalTestApi::class)
class GridTileLayoutTest {
    private val now = Instant.parse("2026-10-10T12:00:00Z")
    private val gridWidth = 336.dp
    private val widgets = listOf(
        tile(WidgetKind.MEASURE, Place(col = 0, row = 0, cols = 2, rows = 1), source = "battery", label = "Battery"),
        tile(WidgetKind.MEASURE, Place(col = 2, row = 0, cols = 1, rows = 1), source = "cpu"),
        tile(WidgetKind.MEASURE, Place(col = 3, row = 0, cols = 1, rows = 2), source = "status", label = "Status"),
        tile(WidgetKind.CLOCK, Place(col = 0, row = 1, cols = 2, rows = 2)),
        tile(WidgetKind.MEASURE, Place(col = 2, row = 1, cols = 1, rows = 1), source = "uptime", label = "Uptime"),
    )
    private val state = elements {
        timeZone(0)
        text("battery", "40%")
        text("cpu", "12%")
        text("status", "Working on the slides")
        text("uptime", "3 d 4 h")
    }

    @Test
    fun aTileInTheGridLaysItsTextOutAsATileOfTheSameSizeOnItsOwn() = runComposeUiTest {
        var alone by mutableStateOf<Widget?>(null)
        setContent {
            TileTime(now, LocalDensity provides Density(PHONE_DENSITY), LocalTileMotion provides false) {
                MaterialTheme(typography = fresenceTypography()) {
                    val widget = alone
                    if (widget == null) {
                        CardGrid(widgets.views(state), GridKind.DETAIL, null, null, Modifier.width(gridWidth), live = false, warmUp = false)
                    } else {
                        val cell = cellSize(gridWidth)
                        val place = widget.gridPlace
                        Box(Modifier.offset((cell + TileGap) * place.col, (cell + TileGap) * place.row)) {
                            WidgetTile(shown(widget, state), null, null, dimmed = false, Modifier.size(span(place.cols, cell), span(place.rows, cell)))
                        }
                    }
                }
            }
        }
        waitForIdle()
        val inGrid = textLayout()
        val onTheirOwn = widgets.flatMap { widget ->
            alone = widget
            waitForIdle()
            textLayout()
        }
        assertTrue(inGrid.size >= widgets.size, inGrid.toString())
        assertEquals(onTheirOwn.sorted(), inGrid.sorted())
    }

    @Test
    fun aGridKeepsItsBoundsWhileItsTilesComeOneByOne() = runComposeUiTest {
        var filling by mutableStateOf(false)
        setContent {
            val mounts = remember { TileMounts() }
            val page = remember { TileMountPage(mounts, { true }) { false } }
            LaunchedEffect(filling) { if (filling) mounts.run() }
            TileTime(now, LocalDensity provides Density(PHONE_DENSITY), LocalTileMotion provides false, LocalTileMountPage provides page) {
                MaterialTheme(typography = fresenceTypography()) {
                    CardGrid(widgets.views(state), GridKind.DETAIL, null, null, Modifier.width(gridWidth).testTag("grid"), live = false)
                }
            }
        }
        fun bounds() = onNodeWithTag("grid").fetchSemanticsNode().boundsInRoot
        waitForIdle()
        val waiting = bounds()
        assertEquals(emptyList(), textLayout())
        assertTrue(waiting.height > 0f)
        filling = true
        waitForIdle()
        assertTrue(textLayout().size >= widgets.size)
        assertEquals(waiting, bounds())
    }

    private fun ComposeUiTest.textLayout(): List<String> =
        onAllNodes(SemanticsMatcher.keyIsDefined(FitFontSize), useUnmergedTree = true).fetchSemanticsNodes().map { it.describe() }

    private fun SemanticsNode.describe(): String {
        val text = config.getOrNull(SemanticsProperties.Text)?.joinToString()
        val bounds = boundsInRoot
        fun Offset.rounded() = "${x.roundToInt()},${y.roundToInt()}"
        return "$text ${config[FitFontSize]} ${bounds.topLeft.rounded()} ${bounds.size.width.roundToInt()}x${bounds.size.height.roundToInt()}"
    }
}
