package app.fresence.card.tile

import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.card.motion.LocalTileMotion
import app.fresence.model.WidgetView
import app.fresence.model.toWire
import app.fresence.ui.app.TileTime
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.traceFrames
import fresence.content.v1.Form
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.OnMissing
import fresence.content.v1.Scene
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneText
import fresence.content.v1.Weather
import fresence.content.v1.WeatherHour
import fresence.content.v1.Widget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val FRAME_MS = 16L
private const val SWAP_FRAMES = 40
private const val DRAWN_CONTRAST = 0.25f

@OptIn(ExperimentalTestApi::class)
class TileKindSwapTest {
    private val now = Instant.parse("2026-10-03T12:00:00Z")
    private val data = elements {
        text("a", "Alpha")
        media(Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = "First song", artist = "Artist"))
    }

    private fun player(cols: Int = 4) = listOf(tile(WidgetKind.MEDIA, Place(col = 0, row = 0, cols = cols, rows = 1))).views(data)

    private fun reading(cols: Int = 4) =
        listOf(tile(WidgetKind.MEASURE, Place(col = 0, row = 0, cols = cols, rows = 1), form = Form.FORM_TEXT, source = "a")).views(data)

    @Test
    fun aTileDoesNotBlinkWhenTheGridChangesWidth() = runComposeUiTest {
        val width = mutableStateOf(360.dp)
        val shown = reading()
        setContent {
            TileTime(now) {
                MaterialTheme { CardGrid(shown, GridKind.DETAIL, null, null, Modifier.width(width.value)) }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        width.value = 600.dp

        repeat(SWAP_FRAMES) { frame ->
            mainClock.advanceTimeByFrame()
            val pixels = onNodeWithText("Alpha").captureToImage().toPixelMap()
            val inks = (0 until pixels.width).flatMap { x -> (0 until pixels.height).map { y -> pixels[x, y].red } }
            val contrast = inks.max() - inks.min()
            assertTrue(contrast > DRAWN_CONTRAST, "the text is not drawn on frame $frame, contrast $contrast")
        }
    }

    private fun drawn(text: String) = reading(cols = 2).map {
        val nodes = listOf(SceneNode(id = "t", text = SceneText(text = text)))
        it.copy(look = Scene(width = 152f, height = 72f, plate = "primary", nodes = nodes))
    }

    @Test
    fun aTileTurningIntoAnotherKindFadesThroughInsteadOfCuttingInOneFrame() =
        fadesThrough(player(), reading(), old = { onAllNodesWithText("First song") }, new = { onAllNodesWithText("Alpha") })

    @Test
    fun aLookComesOverItsPlainTileThroughAFade() = fadesThrough(
        reading(cols = 2),
        drawn("Drawn"),
        old = { onAllNodesWithText("Alpha") },
        new = { onAllNodesWithContentDescription("Drawn") },
    )

    @Test
    fun aLookThatFellBehindGivesWayToThePlainTileThroughAFade() = fadesThrough(
        drawn("Drawn"),
        reading(cols = 2),
        old = { onAllNodesWithContentDescription("Drawn") },
        new = { onAllNodesWithText("Alpha") },
    )

    @Test
    fun aNewDrawingOfALookShowsNoPlainTileInBetween() = runComposeUiTest {
        val shown = mutableStateOf(drawn("90"))
        setContent {
            TileTime(now) {
                MaterialTheme { CardGrid(shown.value, GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        shown.value = drawn("80")
        repeat(SWAP_FRAMES) {
            mainClock.advanceTimeByFrame()
            onAllNodesWithText("Alpha").assertCountEquals(0)
        }
        onNodeWithContentDescription("80").assertExists()
    }

    private fun fadesThrough(
        before: List<WidgetView>,
        after: List<WidgetView>,
        old: ComposeUiTest.() -> SemanticsNodeInteractionCollection,
        new: ComposeUiTest.() -> SemanticsNodeInteractionCollection,
    ) = runComposeUiTest {
        val shown = mutableStateOf(before)
        setContent {
            TileTime(now) {
                MaterialTheme { CardGrid(shown.value, GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        val trace = traceFrames(
            SWAP_FRAMES,
            stepMs = FRAME_MS,
            pixels = true,
            probes = mapOf(
                "old" to { old().fetchSemanticsNodes().size.toFloat() },
                "new" to { new().fetchSemanticsNodes().size.toFloat() },
            ),
        ) { if (it == 0) shown.value = after }
        val leaving = trace.series.getValue("old")
        val coming = trace.series.getValue("new")
        val tile = onRoot().fetchSemanticsNode().boundsInRoot
        val ink = trace.inkOf(tile)
        val held = (Motion.ChangeHoldMs / FRAME_MS).toInt()
        (0..held).forEach {
            assertEquals(1f to 0f, leaving[it] to coming[it], "frame $it of the hold shows the new face")
            assertEquals(0f, ink[it], "frame $it of the hold already moved")
        }
        assertTrue(leaving.indices.none { leaving[it] > 0f && coming[it] > 0f }, "both faces in one frame: $leaving $coming")
        assertEquals(0f to 1f, leaving.last() to coming.last())
        trace.assertNoPop("tile kind swap", tile)
    }

    @Test
    fun aTileTurningIntoAnotherKindWithTileMotionOffCuts() = runComposeUiTest {
        val shown = mutableStateOf(player())
        setContent {
            TileTime(now) {
                CompositionLocalProvider(LocalTileMotion provides false) {
                    MaterialTheme { CardGrid(shown.value, GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        shown.value = reading()
        mainClock.advanceTimeBy(100)
        onAllNodesWithText("First song").assertCountEquals(0)
        onNodeWithText("Alpha").assertExists()
    }

    private fun waiting(kind: WidgetKind, form: Form, cols: Int, rows: Int) =
        listOf(tile(kind, Place(col = 0, row = 0, cols = cols, rows = rows), form = form, onMissing = OnMissing.ON_MISSING_DIM))

    private val weather = elements {
        timeZone(0)
        weather(Weather(place = "London", hours = List(24) { WeatherHour(at = (now + it.hours).toWire(), temp_c = 12f + it) }))
    }

    @Test
    fun aReadingThatComesLateFadesIntoItsTileInsteadOfPoppingIn() {
        val tiles = listOf(
            waiting(WidgetKind.WEATHER, Form.FORM_SUN, 4, 1),
            waiting(WidgetKind.WEATHER, Form.FORM_TEMP, 2, 1),
            waiting(WidgetKind.WEATHER, Form.FORM_SKY, 4, 1),
            waiting(WidgetKind.WEATHER, Form.FORM_SKY, 4, 2),
            waiting(WidgetKind.WEATHER, Form.FORM_MOON, 2, 2),
            waiting(WidgetKind.CLOCK, Form.FORM_FACE, 2, 2),
            waiting(WidgetKind.CLOCK, Form.FORM_CLOCK, 2, 1),
        )
        val cut = tiles.filter { cuts(it) }.map { it.single().run { "$kind ${forms.single()} ${place?.cols}x${place?.rows}" } }
        assertEquals(emptyList(), cut)
    }

    private fun cuts(tile: List<Widget>): Boolean {
        var cut = false
        runComposeUiTest {
            val shown = mutableStateOf(tile.views())
            setContent {
                TileTime(now) {
                    MaterialTheme { CardGrid(shown.value, GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
                }
            }
            waitForIdle()
            mainClock.autoAdvance = false
            val trace = traceFrames(SWAP_FRAMES, stepMs = FRAME_MS, pixels = true) { if (it == 0) shown.value = tile.views(weather) }
            val ink = trace.inkOf(onRoot().fetchSemanticsNode().boundsInRoot)
            cut = ink.take((Motion.ChangeHoldMs / FRAME_MS).toInt()).any { it > ink.last() / 4 }
        }
        return cut
    }

    @Test
    fun aReadingThatComesBeforeItsTileArrivesShowsNoEmptyFace() = runComposeUiTest {
        val sun = waiting(WidgetKind.WEATHER, Form.FORM_TEMP, 2, 1)
        val shown = mutableStateOf(sun.views())
        val alpha = mutableFloatStateOf(0f)
        setContent {
            TileTime(now) {
                MaterialTheme {
                    CardGrid(
                        shown.value,
                        GridKind.DETAIL,
                        null,
                        null,
                        Modifier.width(336.dp),
                        arrival = remember { TileArrival(alpha = { alpha.value }, scale = { 1f }, value = { 1f }) },
                    )
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        shown.value = sun.views(weather)
        mainClock.advanceTimeByFrame()
        alpha.value = 0.1f
        mainClock.advanceTimeByFrame()
        onNodeWithText("London").assertExists()
    }
}
