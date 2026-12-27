package app.fresence.ui.editor

import app.fresence.card.geometry.GridKind
import app.fresence.card.tile.WidgetKind
import app.fresence.model.toWire
import app.fresence.ui.Packs
import app.fresence.ui.layout
import app.fresence.ui.layoutFor
import fresence.content.v1.Background
import fresence.content.v1.ComputerTile
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.ImageTile
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.TextTile
import fresence.local.v1.Command
import fresence.media.v1.Kind
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import fresence.content.v1.Place as WirePlace
import fresence.content.v1.Widget as WireWidget

private val Cell = WirePlace(col = 0, row = 0, cols = 1, rows = 1)

private fun tile(kind: WidgetKind, source: String? = null): WireWidget = checkNotNull(WireWidget(place = Cell).withKind(kind, source))

private fun image(url: String) = tile(WidgetKind.IMAGE).copy(image = ImageTile(url = url))

private fun text(text: String) = tile(WidgetKind.TEXT).copy(text = TextTile(text = text))

private fun command(id: String = "ping", interval: Int = 30) = Command(id = id, command = "ping -c1 host", interval_s = interval, timeout_s = 5)

private fun Layout.problemsOf(commands: List<Command> = emptyList(), chessUser: String = "") = problems(commands, chessUser)

class ProblemsTest {
    private fun skyWithLink(url: String) = Layout(
        detail = listOf(tile(WidgetKind.WEATHER).copy(forms = listOf(Form.FORM_SKY), background = Background(url = url))),
    )

    @Test
    fun aBadLinkTheTileDoesNotUseHoldsNothingBack() {
        assertEquals(emptyList(), skyWithLink("not a link").problemsOf())
    }

    @Test
    fun aLinkLeftEmptyIsHeldBackEvenWhileTheTileDoesNotUseIt() {
        assertEquals(listOf(Problem.BACKGROUND_EMPTY), skyWithLink("").problemsOf().map { it.problem })
    }

    @Test
    fun aLayoutWithoutRuleBreaksHasNoProblems() {
        val layout = Layout(
            row = listOf(
                image("https://example.com/a.png"),
                text("hello"),
                tile(WidgetKind.MEASURE, "cpu"),
                tile(WidgetKind.CLOCK).copy(background = Background(live = Kind.KIND_PHOTO)),
            ),
            detail = listOf(tile(WidgetKind.MEDIA).copy(background = Background(url = "https://example.com/b.jpg"))),
        )
        assertEquals(emptyList(), layout.problemsOf(listOf(command()), "tsv-365_x"))
    }

    @Test
    fun aValidPackHasNoProblems() {
        val device = "device".encodeUtf8()
        val checked = mutableSetOf<String>()
        for (pack in Packs) {
            for (sources in listOf(listOf("battery", "app"), listOf("cpu", "memory", "disk", "battery", "app", "uptime"))) {
                val layout = pack.layoutFor(sources).layout(device) { it.key }
                assertEquals(emptyList(), layout.problemsOf(), "${pack.id} $sources")
                checked += pack.id
            }
        }
        assertEquals(setOf("friends", "developer"), checked)
    }

    @Test
    fun anImageNeedsAnHttpsAddress() {
        for (url in listOf("", "http://example.com/a.png", "example.com/a.png", "https://", "https://a b")) {
            assertEquals(listOf(TileProblem(GridKind.ROW, 1, Problem.IMAGE_URL)), Layout(row = listOf(text("ok"), image(url))).problemsOf(), url)
        }
    }

    @Test
    fun aBackgroundPictureNeedsAnHttpsAddress() {
        val bad = tile(WidgetKind.CLOCK).copy(background = Background(url = "http://example.com/b.jpg"))
        assertEquals(listOf(TileProblem(GridKind.DETAIL, 0, Problem.BACKGROUND_URL)), Layout(detail = listOf(bad)).problemsOf())
        val empty = tile(WidgetKind.CLOCK).copy(background = Background(url = ""))
        assertEquals(listOf(TileProblem(GridKind.ROW, 0, Problem.BACKGROUND_EMPTY)), Layout(row = listOf(empty)).problemsOf())
    }

    @Test
    fun aMeasureTileNeedsASource() {
        val none = tile(WidgetKind.MEASURE)
        val blank = tile(WidgetKind.MEASURE).copy(measure = MeasureTile(ref = ElementRef(element = "")))
        assertEquals(
            listOf(TileProblem(GridKind.ROW, 0, Problem.VALUE_SOURCE), TileProblem(GridKind.ROW, 1, Problem.VALUE_SOURCE)),
            Layout(row = listOf(none, blank)).problemsOf(),
        )
    }

    @Test
    fun aDateTileIsCompleteWithAWholeDayOrATime() {
        val day = tile(WidgetKind.MEASURE).copy(measure = MeasureTile(day = "2026-10-15"))
        val time = tile(WidgetKind.MEASURE).copy(measure = MeasureTile(at = Instant.parse("2026-10-15T18:00:00Z").toWire()))
        assertEquals(emptyList(), Layout(row = listOf(day, time)).problemsOf())
        val broken = tile(WidgetKind.MEASURE).copy(measure = MeasureTile(day = "2026-02-30"))
        assertEquals(listOf(TileProblem(GridKind.ROW, 0, Problem.VALUE_SOURCE)), Layout(row = listOf(broken)).problemsOf())
    }

    @Test
    fun aTextTileNeedsText() {
        for (blank in listOf("", "  ", "\n")) {
            assertEquals(listOf(TileProblem(GridKind.DETAIL, 0, Problem.VALUE_EMPTY)), Layout(detail = listOf(text(blank))).problemsOf(), blank)
        }
    }

    @Test
    fun aCommandNeedsALatinIdentifier() {
        for (id in listOf("", "Ping", "1ping", "pi-ng", "пинг")) {
            assertEquals(listOf(TileProblem(null, null, Problem.VALUE_ID)), Layout().problemsOf(listOf(command(id = id))), id)
        }
    }

    @Test
    fun aCommandNeedsAnIntervalOfASecond() {
        assertEquals(listOf(TileProblem(null, null, Problem.COMMAND)), Layout().problemsOf(listOf(command(interval = 0))))
        assertEquals(emptyList(), Layout().problemsOf(listOf(command(interval = 1))))
    }

    @Test
    fun theChessUserFollowsTheChessComPattern() {
        for (name in listOf("ab", "has space", "a".repeat(26), "кириллица")) {
            assertEquals(listOf(TileProblem(null, null, Problem.CHESS_USER)), Layout().problemsOf(chessUser = name), name)
        }
        assertEquals(emptyList(), Layout().problemsOf(chessUser = ""))
        assertEquals(emptyList(), Layout().problemsOf(chessUser = "abc"))
        assertEquals(emptyList(), Layout().problemsOf(chessUser = "a".repeat(25)))
    }

    @Test
    fun theElementCountOfAComputerTileIsNotARule() {
        val computer = tile(WidgetKind.COMPUTER).copy(computer = ComputerTile(elements = listOf("cpu", "memory", "disk", "uptime", "extra")))
        assertEquals(emptyList(), Layout(row = listOf(computer)).problemsOf())
    }

    @Test
    fun aTileOfANewerKindHasNoProblems() {
        val newer = WireWidget(place = Cell, unknownFields = "future".encodeUtf8())
        assertEquals(emptyList(), Layout(row = listOf(newer)).problemsOf())
    }

    @Test
    fun problemsComeInGridOrderThenCommandsThenTheChessUser() {
        val layout = Layout(row = listOf(image("http://a")), detail = listOf(text("")))
        assertEquals(
            listOf(
                TileProblem(GridKind.ROW, 0, Problem.IMAGE_URL),
                TileProblem(GridKind.DETAIL, 0, Problem.VALUE_EMPTY),
                TileProblem(null, null, Problem.COMMAND),
                TileProblem(null, null, Problem.CHESS_USER),
            ),
            layout.problemsOf(listOf(command(interval = 0)), "x"),
        )
    }
}
