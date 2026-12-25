package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.card.motion.LocalTileMotion
import app.fresence.model.toWire
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.fresenceTypography
import fresence.content.v1.Bytes
import fresence.content.v1.Form
import fresence.content.v1.Fraction
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.TextValue
import fresence.content.v1.TileShape
import fresence.content.v1.Value
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

private const val PHONE_DENSITY = 2.75f
private const val GRID_BOXES = 1
private const val OPENING_TILE_BOXES = 2
private const val BOX_WITH_CONSTRAINTS = "androidx.compose.foundation.layout.BoxWithConstraints"

@OptIn(InternalComposeTracingApi::class)
private class BoxCounter : CompositionTracer {
    var count = 0
    override fun isTraceInProgress() = true
    override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
        if (info.startsWith("$BOX_WITH_CONSTRAINTS (")) count++
    }
    override fun traceEventEnd() {}
}

@OptIn(ExperimentalTestApi::class, InternalComposeTracingApi::class)
class SubcompositionTest {
    private val now = Instant.parse("2026-10-10T12:00:00Z")
    private val gridWidth = 336.dp

    private fun ComposeUiTest.boxesOf(content: @Composable () -> Unit): Int {
        val counter = BoxCounter()
        Composer.setTracer(counter)
        try {
            setContent {
                TileTime(now, LocalDensity provides Density(PHONE_DENSITY), LocalTileMotion provides false) {
                    MaterialTheme(typography = fresenceTypography()) { content() }
                }
            }
            mainClock.advanceTimeBy(SETTLE_MS)
            waitForIdle()
        } finally {
            Composer.setTracer(null)
        }
        return counter.count
    }

    @Test
    fun aHeavyCardSubcomposesOnlyItsGridsAndTheTilesThatOpen() = runComposeUiTest {
        val model = app.fresence.ui.onboarding.sample.sampleModel(now)
        val card = app.fresence.ui.rooms.roomUi(model, app.fresence.ui.onboarding.sample.Sample.friends, now)!!.cards
            .filterIsInstance<app.fresence.ui.model.PersonUi>().maxBy { it.card.row.size + it.card.detail.size }.card
        val boxes = boxesOf {
            CardGrid(card.row, GridKind.ROW, null, null, Modifier.width(gridWidth), live = false, warmUp = false)
            CardGrid(card.detail, GridKind.DETAIL, null, null, Modifier.width(gridWidth), live = false, warmUp = false)
        }
        val tiles = card.row + card.detail
        val opening = tiles.count { it.widget.kind.showsSeries && it.visibility() != Visibility.HIDDEN }
        assertEquals(2 * GRID_BOXES + opening * OPENING_TILE_BOXES, boxes)
    }

    @Test
    fun formsThatTakeTheirSizeFromTheTileComposeInPlace() = runComposeUiTest {
        @Suppress("ktlint:standard:max-line-length")
        val state = elements {
            timeZone(0)
            fraction("memory", "40%", 0.4)
            fraction("cpu", "30%", 0.3, parts = listOf(0.2, 0.5, 0.9, 0.1))
            value(
                "disk",
                Value(
                    bytes = Bytes(
                        fraction = Fraction(label = TextValue(text = "50%"), fill = 0.5f),
                        used_bytes = 250L shl 30,
                        total_bytes =
                        500L shl 30,
                    ),
                ),
            )
            fraction("battery", "60%", 0.6)
            fraction("other", "70%", 0.7)
            time("since", at = now - 40.hours)
            media(
                Media(
                    kind = MediaKind.MEDIA_KIND_VIDEO,
                    playing = true,
                    title = "A talk",
                    artist = "A channel",
                    player = "youtube",
                    length = 600_000.milliseconds.toWire(),
                    position = 20_000.milliseconds.toWire(),
                    position_at = now.toWire(),
                ),
            )
        }

        @Suppress("ktlint:standard:max-line-length")
        fun valueTile(source: String, form: Form, cols: Int, rows: Int, shape: TileShape = TileShape.TILE_SHAPE_UNSPECIFIED) =
            tile(WidgetKind.MEASURE, Place(col = 0, row = 0, cols = cols, rows = rows), form = form, source = source, shape = shape, label = source)
        fun clock(form: Form, cols: Int, rows: Int) = tile(WidgetKind.CLOCK, Place(col = 0, row = 0, cols = cols, rows = rows), form = form)
        fun video(cols: Int, rows: Int) = tile(WidgetKind.MEDIA, Place(col = 0, row = 0, cols = cols, rows = rows), form = Form.FORM_PLAYER)
        val widgets = listOf(
            valueTile("memory", Form.FORM_FIGURE, 1, 1),
            valueTile("memory", Form.FORM_FIGURE, 2, 1),
            valueTile("disk", Form.FORM_FIGURE, 2, 2),
            valueTile("cpu", Form.FORM_RING, 1, 1),
            valueTile("cpu", Form.FORM_RING, 2, 1),
            valueTile("other", Form.FORM_DIAL, 1, 1),
            valueTile("other", Form.FORM_DIAL, 2, 1),
            valueTile("disk", Form.FORM_RING, 2, 1),
            valueTile("since", Form.FORM_TIMER, 2, 1),
            valueTile("since", Form.FORM_TIMER, 2, 2, TileShape.TILE_SHAPE_HEART),
            valueTile("since", Form.FORM_TIMER, 2, 2, TileShape.TILE_SHAPE_COOKIE),
            clock(Form.FORM_CLOCK, 2, 1),
            clock(Form.FORM_FACE, 2, 1),
            clock(Form.FORM_FACE, 2, 2),
            video(1, 1),
            video(1, 2),
            video(2, 1),
            video(4, 1),
            video(4, 2),
        )
        for (widget in widgets) {
            val boxes = boxesOf { CardGrid(listOf(widget).views(state), GridKind.DETAIL, null, null, Modifier.width(gridWidth), live = false, warmUp = false) }
            assertEquals(GRID_BOXES, boxes, "${widget.kind} ${widget.shownForm} ${widget.source} ${widget.cols}x${widget.rows}")
        }
    }

    @Test
    fun aNestedBoxGetsTheSizeItIsLaidOutAtOnTheFirstPass() = runComposeUiTest {
        val seen = mutableListOf<Constraints>()
        var laidOut = IntSize.Zero
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(PHONE_DENSITY)) {
                BoxWithConstraints(Modifier.size(101.3.dp, 57.7.dp)) {
                    TileInner(padding = PaddingValues(horizontal = 7.3.dp, vertical = 3.1.dp)) {
                        seen += constraints
                        Box(Modifier.fillMaxSize().onSizeChanged { laidOut = it })
                    }
                }
            }
        }
        waitForIdle()
        assertEquals(listOf(Constraints.fixed(laidOut.width, laidOut.height)), seen)
    }

    @Test
    fun aNestedBoxInALooseParentMeasuresLikeBoxWithConstraints() = runComposeUiTest {
        val seen = mutableListOf<Constraints>()
        var laidOut = IntSize.Zero
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(PHONE_DENSITY)) {
                BoxWithConstraints(Modifier.sizeIn(maxWidth = 120.dp, maxHeight = 80.dp)) {
                    TileInner(padding = PaddingValues(5.dp)) {
                        seen += constraints
                        Box(Modifier.fillMaxSize().onSizeChanged { laidOut = it })
                    }
                }
            }
        }
        waitForIdle()
        assertEquals(laidOut.width, seen.last().maxWidth)
        assertEquals(laidOut.height, seen.last().maxHeight)
    }
}

private const val SETTLE_MS = 500L
