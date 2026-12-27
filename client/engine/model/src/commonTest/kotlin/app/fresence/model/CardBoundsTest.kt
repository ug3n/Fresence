package app.fresence.model

import app.fresence.protocol.CARD_COMPUTER_ELEM_MAX
import app.fresence.protocol.CARD_DEVICES_MAX
import app.fresence.protocol.CARD_FORMS_MAX
import app.fresence.protocol.CARD_NAME_MAX_CHARS
import app.fresence.protocol.CARD_TEXT_MAX_CHARS
import app.fresence.protocol.CARD_URL_MAX_CHARS
import app.fresence.protocol.SCENE_MAX_BYTES
import fresence.content.v1.Background
import fresence.content.v1.Card
import fresence.content.v1.ComputerTile
import fresence.content.v1.Device
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Fallback
import fresence.content.v1.Form
import fresence.content.v1.ImageTile
import fresence.content.v1.Incognito
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.Place
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneSizes
import fresence.content.v1.SeasonKind
import fresence.content.v1.SeasonTile
import fresence.content.v1.TextTile
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class CardBoundsTest {
    private val now = Instant.fromEpochSeconds(1_800_000_000)
    private val tile = Widget(measure = MeasureTile(ref = ElementRef(element = "cpu")))

    private fun at(col: Int, row: Int, cols: Int = 1, rows: Int = 1, widget: Widget = tile) =
        widget.copy(place = Place(col = col, row = row, cols = cols, rows = rows))

    private fun view(card: Card) = resolveCard(card, emptySet(), emptyMap(), now)

    private fun detail(vararg widgets: Widget) = Card(name = "Ann", layout = Layout(detail = widgets.toList()))

    private fun one(widget: Widget) = view(detail(at(0, 0, widget = widget))).detail.single().widget

    @Test
    fun aThousandWidgetsInTheDetailGridDrawAtMostItsSixteenCells() {
        val all = (0 until 1000).map { at(it % 4, (it / 4) % 4) }

        assertEquals(16, view(detail(*all.toTypedArray())).detail.size)
    }

    @Test
    fun scenesPastTheSectionTotalLoseTheirBody() {
        val drawing = SceneDrawing(scene = Scene(plate = "x".repeat(SCENE_MAX_BYTES - 8)))
        val sent = (0 until 8).associate { ElementId("tile_$it") to Element(id = "tile_$it", scene = SceneSizes(listOf(drawing, drawing))) }

        val kept = boundSection(sent).values.map { it.scene?.drawings?.size ?: 0 }

        assertEquals(listOf(2, 2, 1, 0, 0, 0, 0, 0), kept)
    }

    @Test
    fun theRowGridHoldsFourCellsOfOneLine() {
        val card = Card(layout = Layout(row = (0 until 40).map { at(it % 4, it / 4) }))

        assertEquals(listOf(0, 1, 2, 3), view(card).row.map { it.widget.place?.col })
    }

    @Test
    fun aWidgetOutsideTheGridIsDroppedAndTheOthersStay() {
        val view = view(detail(at(9, 0), at(0, 0), at(2, 3, cols = 3), at(0, 3, rows = 2), at(1, 0, cols = 0)))

        assertEquals(listOf(at(0, 0)), view.detail.map { it.widget })
    }

    @Test
    fun aWidgetOnACellAnEarlierOneTookIsDropped() {
        val view = view(detail(at(0, 0, cols = 2, rows = 2), at(1, 1), at(2, 0, cols = 2)))

        assertEquals(listOf(at(0, 0, cols = 2, rows = 2), at(2, 0, cols = 2)), view.detail.map { it.widget })
    }

    @Test
    fun aVeryLongLabelIsCutToItsFirst256() {
        val label = "a".repeat(CARD_TEXT_MAX_CHARS * 10)

        assertEquals(label.take(CARD_TEXT_MAX_CHARS), one(tile.copy(label = label)).label)
    }

    @Test
    fun aCutDoesNotSplitASurrogatePair() {
        val label = "a".repeat(CARD_TEXT_MAX_CHARS - 1) + "😀".repeat(10)

        assertEquals("a".repeat(CARD_TEXT_MAX_CHARS - 1), one(tile.copy(label = label)).label)
    }

    @Test
    fun iconFallbackAndTextFieldsAreCut() {
        val long = "b".repeat(CARD_TEXT_MAX_CHARS * 10)
        val cut = long.take(CARD_TEXT_MAX_CHARS)

        val widget = one(Widget(icon = long, fallback = Fallback(icon = long, label = long, text = long), text = TextTile(text = long, subtext = long)))

        assertEquals(
            listOf(cut, cut, cut, cut, cut, cut),
            listOf(widget.icon, widget.fallback?.icon, widget.fallback?.label, widget.fallback?.text, widget.text?.text, widget.text?.subtext),
        )
    }

    @Test
    fun theNameIsCutAt64AndIncognitoAndDeviceNamesAt256() {
        val long = "c".repeat(CARD_TEXT_MAX_CHARS * 10)
        val card = Card(name = long, devices = listOf(Device(device_id = "d".encodeUtf8(), name = long)))

        val bounded = boundCard(card)

        assertEquals(CARD_NAME_MAX_CHARS, view(card).name.value.length)
        assertEquals(CARD_TEXT_MAX_CHARS, bounded.devices.single().name.length)
        assertEquals(CARD_TEXT_MAX_CHARS, view(Card(incognito = Incognito(note = long))).sealed?.note?.length)
    }

    @Test
    fun aVeryLongBackgroundLinkLeavesTheWidgetWithoutABackground() {
        val url = "https://example.com/" + "x".repeat(CARD_URL_MAX_CHARS * 10)

        assertNull(one(tile.copy(background = Background(url = url))).background)
    }

    @Test
    fun aLinkAtTheBoundIsKept() {
        val url = "https://example.com/".padEnd(CARD_URL_MAX_CHARS, 'x')

        assertEquals(url, one(Widget(image = ImageTile(url = url))).image?.url)
    }

    @Test
    fun aVeryLongImageLinkDrawsTheFallback() {
        val url = "https://example.com/" + "x".repeat(CARD_URL_MAX_CHARS * 10)
        val drawn = view(detail(at(0, 0, widget = Widget(image = ImageTile(url = url), fallback = Fallback(label = "Pic"))))).detail.single()

        assertNull(drawn.widget.image)
        assertEquals(WidgetState.Unknown, drawn.state)
    }

    @Test
    fun devicesFormsAndComputerElementsAreCut() {
        val devices = (0 until CARD_DEVICES_MAX * 10).map { Device(device_id = "d$it".encodeUtf8()) }
        val widget = Widget(
            forms = List(CARD_FORMS_MAX * 10) { Form.FORM_RING },
            computer = ComputerTile(elements = List(CARD_COMPUTER_ELEM_MAX * 10) { "cpu" }),
        )

        val bounded = boundCard(detail(at(0, 0, widget = widget)).copy(devices = devices))

        assertEquals(CARD_DEVICES_MAX, bounded.devices.size)
        assertEquals(CARD_FORMS_MAX, bounded.layout!!.detail.single().forms.size)
        assertEquals(CARD_COMPUTER_ELEM_MAX, bounded.layout.detail.single().computer!!.elements.size)
    }

    @Test
    fun aCardWithinTheBoundsIsUnchanged() {
        val card = Card(
            name = "Ann",
            layout = Layout(row = listOf(at(0, 0, cols = 2), at(3, 0)), detail = listOf(at(0, 0, cols = 4, rows = 2), at(0, 2), at(1, 3, cols = 3))),
        )

        assertEquals(card, boundCard(card))
    }

    @Test
    fun aSeasonTileOutsideTheYearsOrWithoutAKindLosesItsKind() {
        val fallback = Fallback(text = "22 дня")
        fun bounded(season: SeasonTile) = boundCard(detail(at(0, 0, 2, 2, Widget(season = season, fallback = fallback)))).layout!!.detail.single()

        assertEquals(SeasonTile(SeasonKind.SEASON_KIND_NEW_YEAR, 2027), bounded(SeasonTile(SeasonKind.SEASON_KIND_NEW_YEAR, 2027)).season)
        assertNull(bounded(SeasonTile(SeasonKind.SEASON_KIND_NEW_YEAR, 1999)).season)
        assertNull(bounded(SeasonTile(SeasonKind.SEASON_KIND_NEW_YEAR, 40_000)).season)
        assertNull(bounded(SeasonTile(SeasonKind.SEASON_KIND_UNSPECIFIED, 2027)).season)
        assertEquals(fallback, bounded(SeasonTile(SeasonKind.SEASON_KIND_NEW_YEAR, 1999)).fallback)
    }

    @Test
    fun aDayThatIsNoCalendarDateIsDropped() {
        fun bounded(day: String) = one(Widget(measure = MeasureTile(day = day))).measure!!.day

        assertEquals("2027-01-26", bounded("2027-01-26"))
        assertNull(bounded("2027-02-30"))
        assertNull(bounded("9".repeat(1_000)))
    }
}
