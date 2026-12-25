package app.fresence.ui.editor

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.fitsIn
import app.fresence.card.geometry.overlaps
import app.fresence.card.tile.gridPlace
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runDesktopOnMainClock
import fresence.content.v1.AirTile
import fresence.content.v1.BatteryTile
import fresence.content.v1.ChessTile
import fresence.content.v1.ClockTile
import fresence.content.v1.Color
import fresence.content.v1.ComputerTile
import fresence.content.v1.ElementRef
import fresence.content.v1.Fallback
import fresence.content.v1.FlightTile
import fresence.content.v1.GameTile
import fresence.content.v1.ImageTile
import fresence.content.v1.MeasureTile
import fresence.content.v1.MediaTile
import fresence.content.v1.OnMissing
import fresence.content.v1.PhotosTile
import fresence.content.v1.TextTile
import fresence.content.v1.TileShape
import fresence.content.v1.WeatherTile
import fresence.local.v1.Command
import kotlinx.coroutines.runBlocking
import okio.ByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private val Pinned = ByteString.of(1, 2, 3, 4)
private val UnknownField = ByteString.of(0x98.toByte(), 0x06, 0x01)

private fun WireWidget.styled(): WireWidget = copy(
    label = "n",
    icon = "bolt",
    color = Color.COLOR_TERTIARY,
    shape = TileShape.TILE_SHAPE_COOKIE,
    on_missing = OnMissing.ON_MISSING_DIM,
)

private fun pinned(element: String) = ElementRef(element = element, device = Pinned)

private fun richTiles(): List<Pair<String, WireWidget>> = listOf(
    "measure" to WireWidget(measure = MeasureTile(ref = pinned("steps"))).styled(),
    "battery" to WireWidget(battery = BatteryTile(devices = listOf(Pinned))).styled(),
    "computer" to WireWidget(computer = ComputerTile(device = Pinned, elements = listOf("cpu", "memory"))).styled(),
    "media" to WireWidget(media = MediaTile(ref = pinned("media"))).styled(),
    "game" to WireWidget(game = GameTile(ref = pinned("game"))).styled(),
    "weather" to WireWidget(weather = WeatherTile(ref = pinned("weather"))).styled(),
    "chess" to WireWidget(chess = ChessTile(ref = pinned("chess"))).styled(),
    "clock" to WireWidget(clock = ClockTile(ref = pinned("time_zone"))).styled(),
    "photos" to WireWidget(photos = PhotosTile()).styled(),
    "image" to WireWidget(image = ImageTile(url = "https://example.com/cat.png")).styled(),
    "text" to WireWidget(text = TextTile(text = "Steady", subtext = "sub")).styled(),
    "air" to WireWidget(air = AirTile(ref = pinned("air"))).styled(),
    "flight" to WireWidget(flight = FlightTile(ref = pinned("flight"), flight_number = "SU1234", origin = "SVO", destination = "LED")).styled(),
    "unknown kind" to WireWidget(fallback = Fallback(icon = "bolt", label = "n", text = "t"), unknownFields = UnknownField).styled(),
    "clock with an unknown field" to WireWidget(clock = ClockTile(unknownFields = UnknownField)).styled(),
)

private val KindsRow = listOf(0, 1, 2, 10)
private val Mood = WireWidget(measure = MeasureTile(ref = ElementRef(element = "cmd_mood"))).at(col = 0, row = 0)
private val MoodCommands = listOf(Command(id = "mood", command = "echo ok", interval_s = 60))
private val Mover = clockTile(col = 3, row = 3, label = "mover")
private val MoverTarget = Mover.at(col = 0, row = 3)

private fun cardOfEveryKind(): Pair<List<WireWidget>, List<WireWidget>> {
    val tiles = richTiles().map { it.second }
    val row = KindsRow.mapIndexed { at, kind -> tiles[kind].at(col = at, row = 0) }
    val detail = tiles.filterIndexed { i, _ -> i !in KindsRow }.mapIndexed { at, tile -> tile.at(col = at % 4, row = at / 4) } + Mover
    return row to detail
}

@OptIn(ExperimentalTestApi::class)
class EditorRoundTripTest : MainClockTest() {
    private fun ComposeUiTest.dragMover() {
        val from = grids().detail.cellCenter(col = 3, row = 3, cols = 1, rows = 1)
        drag(from) { it.detail.cellCenter(col = 0, row = 3, cols = 1, rows = 1) }
        mainClock.advanceTimeBy(SAVE_MS)
    }

    private fun ComposeUiTest.dragTile(from: WireWidget, toCol: Int, toRow: Int) {
        val at = from.gridPlace
        drag(grids().detail.cellCenter(at.col, at.row, at.cols, at.rows)) { it.detail.cellCenter(toCol, toRow, at.cols, at.rows) }
        mainClock.advanceTimeBy(SAVE_MS)
    }

    private fun ComposeUiTest.reach(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        mainClock.autoAdvance = true
        if (onAllNodes(matcher).fetchSemanticsNodes().isEmpty()) {
            onAllNodes(hasScrollToNodeAction()).let { it[it.fetchSemanticsNodes().lastIndex] }.performScrollToNode(matcher)
        }
        onAllNodes(matcher).onFirst().performScrollTo()
        mainClock.autoAdvance = false
        return onAllNodes(matcher).onFirst()
    }

    private fun withEditor(layout: WireLayout, check: ComposeUiTest.(SampleAgent) -> Unit) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.updateLayout { layout } }
        assertEquals(layout, agent.layout(), "the sample agent stored the card as given")
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            check(agent)
        }
    }

    @Test
    fun anUntouchedCardOfEveryKindIsWrittenBackEqual() {
        val (row, detail) = cardOfEveryKind()
        withEditor(WireLayout(row = row, detail = detail)) { agent ->
            dragMover()
            val written = agent.layout().withoutIds()
            assertEquals(row.toSet(), written.row.toSet())
            assertEquals(row.size, written.row.size)
            assertEquals((detail - Mover + MoverTarget).toSet(), written.detail.toSet())
            assertEquals(detail.size, written.detail.size)
        }
    }

    @Test
    fun deletingATileLeavesTheOthersEqual() {
        val (row, detail) = cardOfEveryKind()
        withEditor(WireLayout(row = row, detail = detail)) { agent ->
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 3, row = 3, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithContentDescription("Remove").performClick()
            mainClock.advanceTimeBy(SAVE_MS)
            val written = agent.layout().withoutIds()
            assertEquals(row.toSet(), written.row.toSet())
            assertEquals((detail - Mover).toSet(), written.detail.toSet())
            assertEquals(detail.size - 1, written.detail.size)
        }
    }

    @Test
    fun aTileOutsideTheGridSurvivesAnEdit() {
        val beyondTheRow = clockTile(col = 5, row = 0, label = "beyond")
        val overlapping = clockTile(col = 0, row = 0, label = "overlapping")
        val mover = clockTile(col = 0, row = 0, label = "mover")
        withEditor(WireLayout(row = listOf(beyondTheRow), detail = listOf(mover, overlapping))) { agent ->
            dragTile(mover, toCol = 1, toRow = 2)
            val written = agent.layout().withoutIds()
            assertEquals(listOf(beyondTheRow), written.row)
            assertEquals(setOf(mover.at(col = 1, row = 2), overlapping), written.detail.toSet())
            assertEquals(2, written.detail.size)
        }
    }

    @Test
    fun aTileStretchedPastTheWallIsNotDuplicatedByAnEdit() {
        val stretched = clockTile(col = 3, row = 1, cols = 3, label = "stretched")
        val mover = clockTile(col = 0, row = 0, label = "mover")
        withEditor(WireLayout(detail = listOf(mover, stretched))) { agent ->
            dragTile(mover, toCol = 1, toRow = 2)
            assertEquals(setOf(mover.at(col = 1, row = 2), stretched), agent.layout().withoutIds().detail.toSet())
            assertEquals(2, agent.layout().withoutIds().detail.size)
        }
    }

    @Test
    fun aTileOfAnUnknownKindAndItsUnknownFieldsSurviveAnEdit() {
        val unknown = WireWidget(fallback = Fallback(icon = "bolt", label = "n", text = "t"), unknownFields = UnknownField).at(col = 2, row = 0)
        val withUnknownField = WireWidget(clock = ClockTile(unknownFields = UnknownField), unknownFields = UnknownField).at(col = 3, row = 0)
        val mover = clockTile(col = 0, row = 0, label = "mover")
        withEditor(WireLayout(detail = listOf(mover, unknown, withUnknownField))) { agent ->
            dragTile(mover, toCol = 1, toRow = 2)
            assertEquals(setOf(mover.at(col = 1, row = 2), unknown, withUnknownField), agent.layout().withoutIds().detail.toSet())
        }
        withEditor(WireLayout(detail = listOf(mover, unknown))) { agent ->
            dragTile(unknown, toCol = 2, toRow = 2)
            val moved = agent.layout().withoutIds().detail.first { it.fallback != null }
            assertEquals(unknown.at(col = 2, row = 2), moved)
            assertNotEquals(ByteString.EMPTY, moved.unknownFields)
        }
    }

    @Test
    fun typingWhileTheFirstWriteIsInFlightKeepsEveryCharacter() {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Mood), commands = MoodCommands) }
        val held = HeldAgent(agent)
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(held)
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            held.hold()
            reach(hasSetTextAction()).performTouchInput { click() }
            onAllNodes(hasSetTextAction())[0].performTextInput("a")
            mainClock.advanceTimeBy(HOVER_MS)
            assertEquals(1, held.started)
            assertEquals(0, held.landed, "the first write is still in flight")
            onAllNodes(hasSetTextAction())[0].performTextInput("b")
            mainClock.advanceTimeBy(HOVER_MS)
            held.release()
            mainClock.advanceTimeBy(SAVE_MS)
            assertEquals(2, held.landed)
            assertEquals("ab", agent.layout().withoutIds().detail.single().label)
        }
    }

    @Test
    fun aPinnedDeviceOfATileSurvivesMovingIt() {
        val steps = WireWidget(measure = MeasureTile(ref = pinned("steps"))).at(col = 0, row = 0)
        withEditor(WireLayout(detail = listOf(steps))) { agent ->
            dragTile(steps, toCol = 1, toRow = 0)
            assertEquals(steps.at(col = 1, row = 0), agent.layout().withoutIds().detail.single())
        }
    }

    @Test
    fun aPinnedDeviceOfATileSurvivesALookEdit() {
        val steps = WireWidget(measure = MeasureTile(ref = pinned("steps"))).at(col = 0, row = 0)
        withEditor(WireLayout(detail = listOf(steps))) { agent ->
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            reach(hasText("Dim")).performClick()
            mainClock.advanceTimeBy(SAVE_MS)
            val saved = agent.layout().withoutIds().detail.single()
            assertEquals(steps.copy(on_missing = OnMissing.ON_MISSING_DIM), saved)
        }
    }

    @Test
    fun movingATileOfEveryKindKeepsItsOtherFields() {
        val lost = mutableListOf<String>()
        for ((kind, tile) in richTiles()) {
            val start = tile.at(col = 0, row = 0)
            withEditor(WireLayout(detail = listOf(start))) { agent ->
                dragTile(start, toCol = 1, toRow = 0)
                val moved = agent.layout().withoutIds().detail.singleOrNull()
                if (moved != start.at(col = 1, row = 0)) lost += kind
            }
        }
        assertEquals(emptyList(), lost, "kinds whose other fields did not survive a move")
    }

    @Test
    fun aNoDataEditOfABatteryTileIsSaved() {
        val battery = WireWidget(battery = BatteryTile()).at(col = 0, row = 0)
        withEditor(WireLayout(detail = listOf(battery))) { agent ->
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            reach(hasText("Dim")).performClick()
            mainClock.advanceTimeBy(SAVE_MS)
            val saved = agent.layout().withoutIds().detail.single()
            assertEquals(battery.copy(on_missing = OnMissing.ON_MISSING_DIM), saved)
        }
    }

    @Test
    fun aNoDataEditOfAComputerTileIsSaved() {
        val computer = WireWidget(
            computer = ComputerTile(device = Pinned, elements = listOf("cpu", "memory"), unknownFields = UnknownField),
            unknownFields = UnknownField,
        ).at(0, 0)
        withEditor(WireLayout(detail = listOf(computer))) { agent ->
            onRoot().performTouchInput { click(grids().detail.cellCenter(0, 0, 1, 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            reach(hasText("Dim")).performClick()
            mainClock.advanceTimeBy(SAVE_MS)
            val saved = agent.layout().withoutIds().detail.single()
            assertEquals(computer.copy(on_missing = OnMissing.ON_MISSING_DIM), saved)
        }
    }

    @Test
    fun theTilePanelOffersNoLabelOrIconTheTileDoesNotDraw() {
        val offered = mutableListOf<String>()
        val tiles = mapOf(
            "battery icon" to WireWidget(battery = BatteryTile()),
            "computer label" to WireWidget(computer = ComputerTile(elements = listOf("cpu"))),
            "computer icon" to WireWidget(computer = ComputerTile(elements = listOf("cpu"))),
        )
        for ((name, tile) in tiles) {
            withEditor(WireLayout(detail = listOf(tile.at(0, 0)))) {
                onRoot().performTouchInput { click(grids().detail.cellCenter(0, 0, 1, 1)) }
                mainClock.advanceTimeBy(HOVER_MS)
                val field = if (name.endsWith("icon")) hasText("Icon") or hasContentDescription("Icon") else hasText("Label")
                if (onAllNodes(field).fetchSemanticsNodes().isNotEmpty()) offered += name
            }
        }
        assertEquals(emptyList(), offered, "panel controls with no effect on the drawn tile")
    }

    @Test
    fun aNoDataEditOfAPinnedBatteryTileKeepsItsUnknownFields() {
        val battery = WireWidget(
            battery = BatteryTile(devices = listOf(Pinned), unknownFields = UnknownField),
            unknownFields = UnknownField,
        ).at(0, 0)
        withEditor(WireLayout(detail = listOf(battery))) { agent ->
            onRoot().performTouchInput { click(grids().detail.cellCenter(0, 0, 1, 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithContentDescription("Circle").assertDoesNotExist()
            reach(hasText("Dim")).performClick()
            mainClock.advanceTimeBy(SAVE_MS)
            val saved = agent.layout().withoutIds().detail.single()
            assertEquals(battery.copy(on_missing = OnMissing.ON_MISSING_DIM), saved)
        }
    }

    @Test
    fun aTextTileTextEditIsSaved() {
        val text = WireWidget(
            text = TextTile(text = "Before", subtext = "Below", unknownFields = UnknownField),
            unknownFields = UnknownField,
        ).at(0, 0, 2, 1)
        withEditor(WireLayout(detail = listOf(text))) { agent ->
            onRoot().performTouchInput { click(grids().detail.cellCenter(0, 0, 2, 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            reach(hasSetTextAction() and hasText("Before")).performTextReplacement("After")
            mainClock.advanceTimeBy(SAVE_MS)
            assertEquals(text.copy(text = text.text!!.copy(text = "After")), agent.layout().withoutIds().detail.single())
        }
    }

    @Test
    fun aTextTileSubtextEditIsSaved() {
        val text = WireWidget(
            text = TextTile(text = "Above", subtext = "Before", unknownFields = UnknownField),
            unknownFields = UnknownField,
        ).at(0, 0, 2, 1)
        withEditor(WireLayout(detail = listOf(text))) { agent ->
            onRoot().performTouchInput { click(grids().detail.cellCenter(0, 0, 2, 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            reach(hasSetTextAction() and hasText("Before")).performTextReplacement("After")
            mainClock.advanceTimeBy(SAVE_MS)
            assertEquals(text.copy(text = text.text!!.copy(subtext = "After")), agent.layout().withoutIds().detail.single())
        }
    }

    @Test
    fun twoDevicesMovingTilesIntoOneCellNeverWriteAnOverlap() {
        val mine = clockTile(col = 0, row = 0, label = "mine")
        val theirs = clockTile(col = 1, row = 0, label = "theirs")
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(detail = listOf(mine, theirs)) }
        val held = HeldAgent(agent)
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(held)
            held.hold()
            dragTile(mine, toCol = 2, toRow = 0)
            val theirMove = theirs.at(col = 2, row = 0)
            runBlocking { agent.updateLayout { it.copy(detail = listOf(mine, theirMove)) } }
            held.release()
            mainClock.advanceTimeBy(SAVE_MS)
            val written = agent.layout().withoutIds().detail
            val places = written.map { it.gridPlace }
            val overlapping = places.indices.any { a -> places.indices.any { b -> a < b && places[a].overlaps(places[b]) } }
            assertTrue(places.all { it.fitsIn(GridKind.DETAIL) } && !overlapping, "overlap written: $places")
        }
    }
}
