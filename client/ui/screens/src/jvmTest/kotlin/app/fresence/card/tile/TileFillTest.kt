package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.FlightPhase
import app.fresence.model.FlightView
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.ui.editor.preferredSizes
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.ComputerTile
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.FlightTile
import fresence.content.v1.Layout
import fresence.content.v1.Load
import fresence.content.v1.Place
import fresence.content.v1.Storage
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Instant
import app.fresence.card.geometry.Place as GridPlace
import fresence.content.v1.Color as ColorRole

private val Scheme = lightColorScheme()
private val NeutralPlate = Scheme.surfaceContainerHighest
private const val TILE = "tile"
private const val ALPHA_STEP = 1f / 255
private const val CASES_PER_COMPOSITION = 200
private const val ANIMATIONS_MS = 2_000L
private val TileCell = 80.dp

@OptIn(ExperimentalTestApi::class)
@Suppress("ktlint:standard:max-line-length")
class TileFillTest {
    private val now = Instant.parse("2026-11-08T12:00:00Z")
    private val pc = DeviceId("pc".encodeUtf8())

    private fun element(id: String, body: Element) = body.copy(
        id = id,
        observed_at = com.squareup.wire.Instant.ofEpochSecond(now.epochSeconds, 0),
        valid_for = com.squareup.wire.Duration.ofSeconds(3600, 0),
    )

    private fun view(widget: Widget, elements: Map<ElementId, Element>): WidgetView {
        val card = Card(
            devices = listOf(Device(device_id = pc.bytes, name = "PC", kind = DeviceKind.DEVICE_KIND_DESKTOP)),
            layout = Layout(row = listOf(widget)),
        )
        return resolveCard(card, setOf(pc), mapOf(pc to elements), now).row.single()
    }

    private fun computer(color: ColorRole) = view(
        Widget(place = Place(cols = 3, rows = 1), color = color, computer = ComputerTile(device = pc.bytes, elements = listOf("cpu", "memory", "disk"))),
        mapOf(
            ElementId("cpu") to element("cpu", Element(load = Load(fraction = 0.23f))),
            ElementId("memory") to element("memory", Element(storage = Storage(used_bytes = 8_000_000_000, total_bytes = 16_000_000_000))),
            ElementId("disk") to element("disk", Element(storage = Storage(used_bytes = 300_000_000_000, total_bytes = 1_000_000_000_000))),
        ),
    )

    private fun dominant(view: WidgetView, cols: Int, rows: Int, liveValues: LiveValues? = null): Color {
        var dominant = Color.Unspecified
        runComposeUiTest {
            setContent {
                TileTime(now) {
                    MaterialTheme(Scheme) {
                        WidgetTile(view, null, null, false, Modifier.testTag(TILE).requiredSize(TileCell * cols, TileCell * rows), liveValues = liveValues)
                    }
                }
            }
            val pixels = onNodeWithTag(TILE).captureToImage().toPixelMap()
            val counts = HashMap<Int, Int>()
            for (x in 0 until pixels.width) for (y in 0 until pixels.height) counts.merge(pixels[x, y].toArgb(), 1, Int::plus)
            dominant = Color(counts.maxBy { it.value }.key)
        }
        return dominant
    }

    @Test
    fun computerOutlineIsNotCutUnderTheLastRow() = runComposeUiTest {
        val margin = 16.dp
        setContent {
            TileTime(now) {
                MaterialTheme(Scheme) {
                    Box(Modifier.testTag(TILE).background(Color.White).padding(margin)) {
                        WidgetTile(computer(ColorRole.COLOR_UNSPECIFIED), null, null, false, Modifier.requiredSize(TileCell * 3, TileCell))
                    }
                }
            }
        }
        val pixels = onNodeWithTag(TILE).captureToImage().toPixelMap()
        val inset = with(density) { margin.roundToPx() }
        val outside = (0 until pixels.width).flatMap { x -> (0 until pixels.height).map { y -> x to y } }
            .filter { (x, y) -> x < inset || y < inset || x >= pixels.width - inset || y >= pixels.height - inset }
            .count { (x, y) -> pixels[x, y] != Color.White }
        assertEquals(0, outside, "computer outline pixels drawn outside the tile")
    }

    @Test
    fun uncoloredPlayerKeepsNeutralPlate() {
        val edge = TileCases.ruleEdges.getValue(WidgetKind.MEDIA).first { it.element(MEDIA_ELEMENT)?.media?.title?.isNotEmpty() == true }
        val widget = tile(WidgetKind.MEDIA, GridPlace(col = 0, cols = 2, row = 0, rows = 1), form = fresence.content.v1.Form.FORM_PLAYER)
        assertEquals(NeutralPlate.toArgb(), dominant(stateView(widget, edge), 2, 1).toArgb())
    }

    @Test
    fun uncoloredFlightKeepsNeutralPlateInEveryPhase() {
        val widget =
            tile(
                WidgetKind.FLIGHT,
                GridPlace(col = 0, cols = 2, row = 0, rows = 1),
                flight = FlightTile(ref = ElementRef(element = "flight"), callsign = "AFL1234"),
            )
        val phases = listOf(FlightPhase.Scheduled, FlightPhase.InAir, FlightPhase.Landing, FlightPhase.Landed)
        val plates = phases.associateWith { phase ->
            val live = LiveValues(flights = mapOf("flight" to FlightView(phase, null, null, 0.5f)))
            dominant(WidgetView(widget, WidgetState.Absent, null), 2, 1, live).toArgb()
        }
        assertEquals(phases.associateWith { NeutralPlate.toArgb() }, plates)
    }

    @Test
    fun uncoloredComputerPartsSitOnNeutralPlate() {
        assertEquals(NeutralPlate.toArgb(), dominant(computer(ColorRole.COLOR_UNSPECIFIED), 3, 1).toArgb())
    }

    @Test
    fun coloredComputerPartsTakeTheOwnersColor() {
        assertEquals(Scheme.primaryContainer.toArgb(), dominant(computer(ColorRole.COLOR_PRIMARY_CONTAINER), 3, 1).toArgb())
    }

    @Test
    fun lowBatteryStaysError() = runComposeUiTest {
        val widget = Widget(place = Place(cols = 2, rows = 1), battery = BatteryTile(devices = listOf(pc.bytes)))
        val shown = view(widget, mapOf(ElementId("battery") to element("battery", Element(battery = Battery(level = 0.12f)))))
        setContent { TileTime(now) { MaterialTheme(Scheme) { WidgetTile(shown, null, null, false, Modifier.requiredSize(TileCell * 2, TileCell)) } } }
        assertEquals(Scheme.error, onNodeWithText("12", substring = true).fetchSemanticsNode().textColor())
    }

    @Test
    fun airScaleKeepsItsCategoryColor() = runComposeUiTest {
        val edge = TileCases.ruleEdges.getValue(WidgetKind.AIR).first { it.element(AIR_ELEMENT)?.air?.us_aqi == 260 }
        val widget = tile(WidgetKind.AIR, GridPlace(col = 0, cols = 2, row = 0, rows = 1))
        setContent {
            TileTime(edge.now) {
                MaterialTheme(Scheme) {
                    WidgetTile(stateView(widget, edge), null, null, false, Modifier.testTag(TILE).requiredSize(TileCell * 2, TileCell))
                }
            }
        }
        val pixels = onNodeWithTag(TILE).captureToImage().toPixelMap()
        val scale = AirCategory.VERY_UNHEALTHY.color.toArgb()
        assertTrue(
            (0 until pixels.width).any { x ->
                (0 until pixels.height).any { y -> pixels[x, y].toArgb() == scale }
            },
            "no pixel of the very unhealthy colour",
        )
    }

    @Test
    fun wideSleepTileHasNoMoonRing() {
        val edge = TileCases.ruleEdges.getValue(WidgetKind.MEASURE).first { it.name == "sleep 503" }
        listOf(ColorRole.COLOR_UNSPECIFIED, ColorRole.COLOR_SECONDARY_CONTAINER).forEach { color ->
            val widget =
                tile(
                    WidgetKind.MEASURE,
                    GridPlace(col = 0, cols = 2, row = 0, rows = 1),
                    form = fresence.content.v1.Form.FORM_RING,
                    source = SLEEP_SOURCE,
                    color = color,
                )
            runComposeUiTest {
                setContent {
                    TileTime(edge.now) {
                        MaterialTheme(Scheme) { WidgetTile(stateView(widget, edge), null, null, false, Modifier.requiredSize(TileCell * 2, TileCell)) }
                    }
                }
                onNode(SemanticsMatcher.expectValue(TileSlot, "value"), useUnmergedTree = true).assertExists()
                onNode(SemanticsMatcher.expectValue(TileSlot, "ring"), useUnmergedTree = true).assertDoesNotExist()
            }
        }
    }

    @Test
    fun tileTextKeepsFullContrast() {
        val colors = listOf(ColorRole.COLOR_UNSPECIFIED, ColorRole.COLOR_PRIMARY_CONTAINER, ColorRole.COLOR_TERTIARY)
        val cases = TileCases.ruleEdges.flatMap { (kind, edges) ->
            edges.filter { !it.stale }.flatMap { edge ->
                formsFor(kind).ifEmpty { listOf(null) }.flatMap { form ->
                    preferredSizes(kind, form).take(2).flatMap { size ->
                        colors.map { color ->
                            val source = edge.state.elements.firstOrNull { it.value_ != null }?.id?.takeIf { kind == WidgetKind.MEASURE }
                            val widget =
                                tile(kind, GridPlace(col = 0, cols = size.cols, row = 0, rows = size.rows), form = form, source = source, color = color)
                            Triple("${kind.name} ${form?.name} ${size.cols}x${size.rows} ${color.name} ${edge.name}", edge, widget)
                        }
                    }
                }
            }
        }
        val problems = mutableListOf<String>()
        var checked = 0
        runComposeUiTest {
            mainClock.autoAdvance = false
            var batch by mutableStateOf(emptyList<Triple<String, Edge, Widget>>())
            setContent {
                MaterialTheme(Scheme) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        batch.forEach { (name, edge, widget) ->
                            key(name) {
                                TileTime(edge.now) {
                                    WidgetTile(
                                        stateView(widget, edge),
                                        null,
                                        null,
                                        false,
                                        Modifier.testTag(name).requiredSize(
                                            TileCell * widget.cols,
                                            TileCell * widget.rows,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            cases.chunked(CASES_PER_COMPOSITION).forEach { chunk ->
                batch = chunk
                mainClock.advanceTimeBy(ANIMATIONS_MS)
                val roots = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag), useUnmergedTree = true).fetchSemanticsNodes()
                roots.forEach { root ->
                    root.texts(null).filter { it.slot in ValueSlots }.forEach { value ->
                        checked++
                        val alpha = value.node.textColor().alpha
                        if (alpha <
                            MUTED_ALPHA - ALPHA_STEP
                        ) {
                            problems += "${root.config[SemanticsProperties.TestTag]}: ${value.slot} \"${value.text}\" at alpha $alpha"
                        }
                    }
                }
            }
        }
        assertTrue(checked > cases.size / 2, "only $checked values among ${cases.size} tiles")
        if (problems.isNotEmpty()) fail("${problems.size} washed values:\n" + problems.joinToString("\n"))
    }
}

private val ValueSlots = setOf("value", "time", "count", "amount", "rating", "aqi", "number", "hero")

private class ShownText(val text: String, val slot: String?, val node: SemanticsNode)

private fun SemanticsNode.texts(slot: String?): List<ShownText> = children.flatMap { child ->
    if (child.config.getOrNull(SemanticsProperties.HideFromAccessibility) != null) return@flatMap emptyList()
    val own = child.config.getOrNull(TileSlot) ?: slot
    val text = child.config.getOrNull(SemanticsProperties.Text)?.joinToString("")
        ?.takeIf { child.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null }
    listOfNotNull(text?.let { ShownText(it, own, child) }) + child.texts(own)
}

private fun SemanticsNode.textColor(): Color =
    mutableListOf<TextLayoutResult>().also { config[SemanticsActions.GetTextLayoutResult].action?.invoke(it) }.first().layoutInput.style.color
