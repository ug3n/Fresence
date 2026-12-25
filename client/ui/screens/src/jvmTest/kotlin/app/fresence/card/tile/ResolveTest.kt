package app.fresence.card.tile

import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.media.MediaTile
import app.fresence.card.media.art
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.model.toWire
import app.fresence.ui.editor.formsOffered
import app.fresence.ui.editor.showsSampleBackdrop
import fresence.content.v1.Background
import fresence.content.v1.Card
import fresence.content.v1.ClockTile
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.GameArt
import fresence.content.v1.GameTile
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.Media
import fresence.content.v1.MediaTile
import fresence.content.v1.OnMissing
import fresence.content.v1.RecentTrack
import fresence.content.v1.TileShape
import fresence.content.v1.Widget
import fresence.media.v1.Kind
import okio.ByteString.Companion.encodeUtf8
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import fresence.content.v1.Place as WirePlace

class ResolveTest {
    private val now = Instant.parse("2026-09-27T12:00:00Z")
    private val device = DeviceId("pc".encodeUtf8())

    private fun grid(cols: Int, rows: Int) = Place(col = 0, row = 0, cols = cols, rows = rows)

    private fun value(source: String, onMissing: OnMissing = OnMissing.ON_MISSING_UNSPECIFIED, form: Form? = null) =
        tile(WidgetKind.MEASURE, source = source, onMissing = onMissing, form = form)

    private fun live(id: String, body: Element.() -> Element) = Element(
        id = id,
        observed_at = now.toWire(),
        valid_for = com.squareup.wire.Duration.ofSeconds(300, 0),
    ).body()

    private fun viewOf(widget: Widget, vararg elements: Element): WidgetView {
        val card = Card(devices = listOf(Device(device_id = device.bytes, kind = DeviceKind.DEVICE_KIND_DESKTOP)), layout = Layout(row = listOf(widget)))
        val byId = elements.associateBy { ElementId(it.id) }
        return resolveCard(card, setOf(device), mapOf(device to byId), now).row.single()
    }

    private fun visibility(widget: Widget, vararg elements: Element) = viewOf(widget, *elements).visibility()

    @Test
    fun widgetOfAnUnrecognizedTypeKeepsItsPlaceAsAPlaceholder() {
        val widget = tile(WidgetKind.UNKNOWN, shape = TileShape.TILE_SHAPE_UNSPECIFIED)
        assertEquals(WidgetState.Unknown, viewOf(widget).state)
        assertEquals(Visibility.SHOWN, visibility(widget))
        assertEquals(TileShape.TILE_SHAPE_ROUNDED, widget.shownShape)
    }

    @Test
    fun polygonShapesTurnIntoCircleOffSquareSizes() {
        fun shown(shape: TileShape, cols: Int, rows: Int) = tile(WidgetKind.PHOTOS, shape = shape, place = grid(cols, rows)).shownShape
        assertEquals(TileShape.TILE_SHAPE_ROUNDED, shown(TileShape.TILE_SHAPE_UNSPECIFIED, 2, 1))
        assertEquals(TileShape.TILE_SHAPE_COOKIE, shown(TileShape.TILE_SHAPE_COOKIE, 2, 2))
        assertEquals(TileShape.TILE_SHAPE_CIRCLE, shown(TileShape.TILE_SHAPE_COOKIE, 2, 1))
        assertEquals(TileShape.TILE_SHAPE_CIRCLE, shown(TileShape.TILE_SHAPE_CLOVER, 1, 3))
        assertEquals(TileShape.TILE_SHAPE_CIRCLE, shown(TileShape.TILE_SHAPE_CIRCLE, 4, 1))
    }

    @Test
    fun squarePlayerTakesAShapeOnlyAtOneCell() {
        fun shown(form: Form, shape: TileShape, side: Int) = tile(WidgetKind.MEDIA, form = form, shape = shape, place = grid(side, side)).shownShape
        assertEquals(TileShape.TILE_SHAPE_COOKIE, shown(Form.FORM_PLAYER, TileShape.TILE_SHAPE_COOKIE, 1))
        assertEquals(TileShape.TILE_SHAPE_ROUNDED, shown(Form.FORM_PLAYER, TileShape.TILE_SHAPE_COOKIE, 2))
        assertEquals(TileShape.TILE_SHAPE_ROUNDED, shown(Form.FORM_PLAYER, TileShape.TILE_SHAPE_CIRCLE, 2))
        assertEquals(TileShape.TILE_SHAPE_CLOVER, shown(Form.FORM_VINYL, TileShape.TILE_SHAPE_CLOVER, 2))
    }

    @Test
    fun polygonShapesFitOnlySquareSizes() {
        fun fits(shape: TileShape, cols: Int, rows: Int) = tile(WidgetKind.PHOTOS, place = grid(cols, rows)).fits(shape)
        assertTrue(fits(TileShape.TILE_SHAPE_COOKIE, 2, 2))
        assertFalse(fits(TileShape.TILE_SHAPE_COOKIE, 2, 1))
        assertFalse(fits(TileShape.TILE_SHAPE_CLOVER, 1, 3))
        assertTrue(fits(TileShape.TILE_SHAPE_CIRCLE, 4, 1))
        assertTrue(fits(TileShape.TILE_SHAPE_ROUNDED, 4, 1))
    }

    @Test
    fun chessRatingIsAlwaysARoundedRectangle() {
        TileShape.entries.filter { it != TileShape.TILE_SHAPE_ROUNDED }.forEach { shape ->
            val rating = tile(WidgetKind.CHESS, form = Form.FORM_RATING, shape = shape, place = grid(2, 2))
            assertFalse(rating.fits(shape), shape.name)
            assertEquals(TileShape.TILE_SHAPE_ROUNDED, rating.shownShape, shape.name)
        }
    }

    @Test
    fun heartIsOnlyForSquareTimersCountingADate() {
        fun shown(form: Form, source: String, cols: Int = 2, rows: Int = 2) =
            tile(WidgetKind.MEASURE, form = form, source = source, shape = TileShape.TILE_SHAPE_HEART, place = grid(cols, rows)).shownShape
        assertEquals(TileShape.TILE_SHAPE_HEART, shown(Form.FORM_TIMER, "together"))
        assertEquals(TileShape.TILE_SHAPE_ROUNDED, shown(Form.FORM_TIMER, "together", cols = 2, rows = 1))
        assertEquals(TileShape.TILE_SHAPE_ROUNDED, shown(Form.FORM_RING, "cpu"))
        assertFalse(tile(WidgetKind.PHOTOS, place = grid(2, 2)).fits(TileShape.TILE_SHAPE_HEART))
    }

    @Test
    fun rimTilesShowSavedCloverAsCircle() {
        fun shown(kind: WidgetKind, form: Form, source: String? = null) =
            tile(kind, form = form, source = source, shape = TileShape.TILE_SHAPE_CLOVER, place = grid(2, 2)).shownShape
        assertEquals(TileShape.TILE_SHAPE_CIRCLE, shown(WidgetKind.CLOCK, Form.FORM_CLOCK))
        assertEquals(TileShape.TILE_SHAPE_CLOVER, shown(WidgetKind.MEASURE, Form.FORM_TIMER, "together"))
    }

    @Test
    fun aRoundFaceResizedPastOneCellTurnsRoundedSoTheCornerTimeIsNotCut() {
        fun shown(shape: TileShape, cols: Int, rows: Int = cols) =
            tile(WidgetKind.CLOCK, form = Form.FORM_FACE, shape = shape, place = grid(cols, rows)).shownShape
        listOf(TileShape.TILE_SHAPE_CIRCLE, TileShape.TILE_SHAPE_CLOVER, TileShape.TILE_SHAPE_COOKIE).forEach {
            assertEquals(TileShape.TILE_SHAPE_ROUNDED, shown(it, 2), "$it")
            assertEquals(TileShape.TILE_SHAPE_ROUNDED, shown(it, 2, 3), "$it")
        }
        assertEquals(TileShape.TILE_SHAPE_CIRCLE, shown(TileShape.TILE_SHAPE_CIRCLE, 1))
        assertEquals(TileShape.TILE_SHAPE_CLOVER, shown(TileShape.TILE_SHAPE_CLOVER, 1))
    }

    @Test
    fun aRoundClockResizedToTwoByOneTurnsRoundedInsteadOfAStadium() {
        fun shown(form: Form, shape: TileShape, cols: Int, rows: Int) = tile(WidgetKind.CLOCK, form = form, shape = shape, place = grid(cols, rows)).shownShape
        listOf(TileShape.TILE_SHAPE_CIRCLE, TileShape.TILE_SHAPE_CLOVER, TileShape.TILE_SHAPE_COOKIE).forEach {
            assertEquals(TileShape.TILE_SHAPE_ROUNDED, shown(Form.FORM_CLOCK, it, 2, 1), "$it")
            assertEquals(TileShape.TILE_SHAPE_ROUNDED, shown(Form.FORM_FACE, it, 2, 1), "$it")
            assertEquals(TileShape.TILE_SHAPE_ROUNDED, shown(Form.FORM_CLOCK, it, 4, 2), "$it")
        }
        assertEquals(TileShape.TILE_SHAPE_CIRCLE, shown(Form.FORM_CLOCK, TileShape.TILE_SHAPE_CIRCLE, 1, 1))
    }

    @Test
    fun aFaceResizedWiderThanTallShowsTheDigitalClock() {
        fun form(cols: Int, rows: Int) = tile(WidgetKind.CLOCK, form = Form.FORM_FACE, place = grid(cols, rows)).shownForm
        assertEquals(Form.FORM_CLOCK, form(2, 1))
        assertEquals(Form.FORM_CLOCK, form(4, 2))
        assertEquals(Form.FORM_FACE, form(1, 1))
        assertEquals(Form.FORM_FACE, form(2, 2))
        assertEquals(Form.FORM_FACE, form(2, 3))
    }

    @Test
    fun savedChessBoardShowsAsTheRoundedRatingWhateverShapeIsSaved() {
        val board = tile(WidgetKind.CHESS, form = Form.FORM_BOARD, shape = TileShape.TILE_SHAPE_CLOVER, place = grid(2, 2))
        assertEquals(Form.FORM_RATING, board.shownForm)
        assertEquals(TileShape.TILE_SHAPE_ROUNDED, board.shownShape)
    }

    @Test
    fun circleKeepsContentCornersInsideTheTile() {
        for (side in listOf(60, 80, 170)) {
            val inset = tileInset(side.dp, side.dp, TileShape.TILE_SHAPE_CIRCLE).value
            val r = side / 2f
            assertTrue(hypot(r - inset, r - inset) < r, "side $side, inset $inset")
        }
        assertEquals(tileInset(80.dp, 80.dp, TileShape.TILE_SHAPE_ROUNDED), 11.2.dp)
    }

    @Test
    fun tilesKeepTheirIndexWhenAHiddenNeighbourLetsThemMove() {
        val widgets = listOf("cpu", "ram", "disk").mapIndexed { col, source ->
            Widget(place = WirePlace(col = col, cols = 1, rows = 1), measure = MeasureTile(ref = ElementRef(element = source)))
        }
        val views = widgets.mapIndexed { index, widget ->
            WidgetView(widget, if (index == 0) WidgetState.Absent else WidgetState.Shown(emptyMap(), null, false), null)
        }
        val tiles = views.visibleTiles(GridKind.ROW)
        assertEquals(listOf(1, 2), tiles.map { it.index })
        assertEquals(listOf(0, 1), tiles.map { it.widget.place!!.col })
    }

    @Test
    fun tileWithoutItsAccessAsksForItInsteadOfHiding() {
        val music = Widget(place = WirePlace(cols = 1, rows = 1), media = MediaTile())
        val view = WidgetView(music, WidgetState.Absent, null)
        assertEquals(Access.NOTIFICATIONS, listOf(view).visibleTiles(GridKind.ROW, setOf(Access.NOTIFICATIONS)).single().access)
        assertTrue(listOf(view).visibleTiles(GridKind.ROW).isEmpty())
    }

    @Test
    fun valueWithoutDataHidesUnlessAskedToDim() {
        val cpu = live("cpu") { copy(value_ = fresence.content.v1.Value(text = fresence.content.v1.TextValue(text = "12%"))) }
        assertEquals(Visibility.SHOWN, visibility(value("cpu"), cpu))
        assertEquals(Visibility.HIDDEN, visibility(value("gpu"), cpu))
        assertEquals(Visibility.DIMMED, visibility(value("gpu", OnMissing.ON_MISSING_DIM), cpu))
        assertEquals(Visibility.HIDDEN, visibility(value("cpu")))
    }

    @Test
    fun musicTileStaysWithTracksPlayedTodayWhenNothingPlays() {
        val music = tile(WidgetKind.MEDIA, form = Form.FORM_PLAYER)
        val recent = live("media") { copy(media = Media(recent = listOf(RecentTrack(title = "Thirteen Umbrellas", ended_at = (now - 20.minutes).toWire())))) }
        assertEquals(Visibility.HIDDEN, visibility(music))
        assertEquals(Visibility.SHOWN, visibility(music, recent))
    }

    @Test
    fun clockTileNeedsTheOwnerOffset() {
        val clock = tile(WidgetKind.CLOCK)
        assertEquals(Visibility.HIDDEN, visibility(clock))
        assertEquals(Visibility.SHOWN, visibility(clock, live(TIME_ZONE_ELEMENT) { copy(time_zone = fresence.content.v1.TimeZone(utc_offset_s = 0)) }))
    }

    @Test
    fun clockTileGetsTheCityFromTheWeatherBlockOfTheSameDevice() {
        val clock = tile(WidgetKind.CLOCK)
        val zone = live(TIME_ZONE_ELEMENT) { copy(time_zone = fresence.content.v1.TimeZone(utc_offset_s = 3600)) }
        val weather = live(WEATHER_ELEMENT) { copy(weather = fresence.content.v1.Weather(place = "Oslo")) }
        fun place(vararg elements: Element) = (viewOf(clock, *elements).state as WidgetState.Shown).elements[WEATHER_ELEMENT]?.element?.weather?.place
        assertEquals("Oslo", place(zone, weather))
        assertEquals(null, place(zone))
        assertEquals(Visibility.HIDDEN, visibility(clock, weather))
    }

    @Test
    fun weatherTileFollowsTheWeatherBlock() {
        val weather = tile(WidgetKind.WEATHER)
        val block = live(WEATHER_ELEMENT) { copy(weather = fresence.content.v1.Weather(place = "Oslo")) }
        assertEquals(Visibility.HIDDEN, visibility(weather))
        assertEquals(Visibility.SHOWN, visibility(weather, block))
        assertEquals(Form.FORM_SKY, weather.shownForm)
        assertEquals(Form.FORM_SKY, weather.copy(forms = listOf(Form.FORM_RING)).shownForm)
    }

    @Test
    fun structuralWidgetsAreMissingWithoutTheirBlock() {
        val game = tile(WidgetKind.GAME)
        val block = live(GAME_ELEMENT) { copy(game = fresence.content.v1.Game(name = "Hades", started_at = now.toWire())) }
        assertEquals(Visibility.HIDDEN, visibility(game))
        assertEquals(Visibility.SHOWN, visibility(game, block))
    }

    @Test
    fun chessTileNeedsTheChessBlock() {
        val chess = tile(WidgetKind.CHESS)
        val block = live(CHESS_ELEMENT) { copy(chess = fresence.content.v1.Chess(user = "pawnstorm", rating = 1225)) }
        assertEquals(Form.FORM_RATING, chess.shownForm)
        assertEquals(Form.FORM_RATING, chess.copy(forms = listOf(Form.FORM_SKY)).shownForm)
        assertEquals(listOf(Visibility.HIDDEN, Visibility.SHOWN), listOf(null, block).map { visibility(chess, *listOfNotNull(it).toTypedArray()) })
    }

    @Test
    fun wideGameArtAvoidsTheHeaderWithItsBakedInLogo() {
        val art = GameArt(cover = "https://cover", header_ = "https://header", hero = "https://hero", logo = "https://logo")
        assertEquals(listOf("https://hero", "https://header", "https://cover"), art.pictures(wide = true))
        assertEquals("https://cover", art.pictures(wide = false).first())
    }

    @Test
    fun formForeignToTheTypeFallsBackToItsFirstForm() {
        assertEquals(Form.FORM_PLAYER, tile(WidgetKind.MEDIA, form = Form.FORM_RING).shownForm)
        assertEquals(Form.FORM_RING, value("cpu", form = Form.FORM_RING).shownForm)
        assertEquals(Form.FORM_TEXT, value("cpu").shownForm)
    }

    @Test
    fun clockWithoutAFormShowsTheClockForm() {
        fun shown(form: Form?) = tile(WidgetKind.CLOCK, form = form).shownForm
        assertEquals(Form.FORM_CLOCK, shown(null))
        assertEquals(Form.FORM_CLOCK, shown(Form.FORM_UNSPECIFIED))
        assertEquals(Form.FORM_CLOCK, shown(Form.FORM_RING))
        assertEquals(Form.FORM_DAY, shown(Form.FORM_DAY))
    }

    @Test
    fun tallClockWithoutAFormKeepsTheDayBar() {
        fun shown(cols: Int, rows: Int, form: Form? = null) = tile(WidgetKind.CLOCK, place = grid(cols, rows), form = form).shownForm
        assertEquals(Form.FORM_DAY, shown(2, 4))
        assertEquals(Form.FORM_DAY, shown(3, 4))
        assertEquals(Form.FORM_CLOCK, shown(4, 2))
        assertEquals(Form.FORM_CLOCK, shown(3, 4, Form.FORM_CLOCK))
    }

    @Test
    fun retiredMusicFormsShowAsThePlayerOrTheVinyl() {
        fun shown(form: Form) = tile(WidgetKind.MEDIA, form = form).shownForm
        val retired = listOf(Form.FORM_COVER, Form.FORM_POSTER, Form.FORM_WAVE, Form.FORM_SLEEVE)
        assertEquals(listOf(Form.FORM_PLAYER, Form.FORM_PLAYER, Form.FORM_PLAYER, Form.FORM_VINYL), retired.map(::shown))
        assertEquals(Form.FORM_COVER, tile(WidgetKind.GAME, form = Form.FORM_COVER).shownForm)
    }

    @Test
    fun onlyTilesThatDrawLabelAndIconOfferThem() {
        fun offered(widget: Widget) = widget.showsLabel to widget.showsIcon
        assertEquals(false to false, offered(tile(WidgetKind.MEDIA)))
        assertEquals(true to true, offered(value("cpu")))
        assertEquals(true to true, offered(value("cpu", form = Form.FORM_RING)))
        assertEquals(true to false, offered(value("cpu", form = Form.FORM_FIGURE)))
        assertEquals(false to false, offered(tile(WidgetKind.WEATHER)))
        assertEquals(false, value("cpu").copy(shape = TileShape.TILE_SHAPE_COOKIE).showsIcon)
        assertEquals(false, value("battery", form = Form.FORM_RING).showsIcon)
        assertEquals(false, value("steps", form = Form.FORM_RING).showsIcon)
    }

    @Test
    fun colorIsOfferedOnlyWhereTheTileFillShows() {
        assertEquals(true, value("cpu").takesColor)
        assertEquals(false, value("cpu").copy(background = Background(live = Kind.KIND_PHOTO)).takesColor)
        assertEquals(true, tile(WidgetKind.GAME, background = Background(live = Kind.KIND_PHOTO)).takesColor)
        assertEquals(false, tile(WidgetKind.IMAGE).takesColor)
        assertEquals(false, tile(WidgetKind.WEATHER).takesColor)
        assertEquals(true, tile(WidgetKind.WEATHER, form = Form.FORM_TEMP).takesColor)
    }

    @Test
    fun anEmptySeriesTileOffersColorUntilItTakesABackground() {
        assertEquals(true, tile(WidgetKind.PHOTOS).takesColor)
        assertEquals(false, tile(WidgetKind.PHOTOS, background = Background(url = "https://example.com/a.gif")).takesColor)
    }

    @Test
    fun editorSubstitutesASampleOnlyForALiveBackground() {
        val photo = value("cpu").copy(background = Background(live = Kind.KIND_PHOTO))
        assertEquals(true, photo.showsSampleBackdrop)
        assertEquals(true, value("cpu").copy(background = Background(live = Kind.KIND_CLIP)).showsSampleBackdrop)
        assertEquals(true, value("cpu").copy(background = Background(element = ElementRef(element = MEDIA_ELEMENT))).showsSampleBackdrop)
        assertEquals(true, value("cpu").copy(background = Background(element = ElementRef(element = GAME_ELEMENT))).showsSampleBackdrop)
        assertEquals(false, value("cpu").copy(background = Background(url = "https://example.com/a.gif")).showsSampleBackdrop)
        assertEquals(false, value("cpu").showsSampleBackdrop)
        val cover = tile(WidgetKind.MEDIA, form = Form.FORM_COVER, background = Background(element = ElementRef(element = MEDIA_ELEMENT)))
        assertEquals(false, cover.showsSampleBackdrop)
    }

    @Test
    fun onlyPhotoAndClipTilesShowASeries() {
        assertEquals(listOf(WidgetKind.PHOTOS, WidgetKind.CLIPS), WidgetKind.entries.filter { it.showsSeries })
    }

    @Test
    fun theFirstKnownFormWinsAndFallsBackToTheDefault() {
        val clock = Widget(clock = ClockTile(), place = WirePlace(cols = 3, rows = 4))

        assertEquals(Form.FORM_FACE, clock.copy(forms = listOf(Form.FORM_UNSPECIFIED, Form.FORM_FACE, Form.FORM_DAY)).shownForm)
        assertEquals(Form.FORM_CLOCK, clock.copy(place = clock.place?.copy(rows = 2), forms = listOf(Form.FORM_UNSPECIFIED)).shownForm)
        assertEquals(Form.FORM_DAY, clock.copy(forms = listOf(Form.FORM_RING)).shownForm)
    }

    @Test
    fun retiredMediaFormsShowTheirReplacement() {
        val media = Widget(media = MediaTile())

        assertEquals(Form.FORM_PLAYER, media.copy(forms = listOf(Form.FORM_COVER)).shownForm)
        assertEquals(Form.FORM_VINYL, media.copy(forms = listOf(Form.FORM_SLEEVE)).shownForm)
        assertEquals(Form.FORM_COVER, Widget(game = GameTile()).copy(forms = listOf(Form.FORM_COVER)).shownForm)
    }

    @Test
    fun aSavedBarTileShowsTheRing() {
        assertEquals(Form.FORM_RING, value("battery", form = Form.FORM_BAR).shownForm)
    }

    @Test
    fun aTextValueIsNotOfferedTheNumberFormAndKeepsTheTextForm() {
        assertEquals(listOf(Form.FORM_TEXT), ValueShape.TEXT.forms)
        assertFalse(Form.FORM_NUMBER in formsOffered(WidgetKind.MEASURE, "status", ValueShape.TEXT))
        assertTrue(Form.FORM_NUMBER in ValueShape.FILL.forms)
    }

    @Test
    fun aTimeValueIsNotOfferedTheNumberForm() {
        assertFalse(Form.FORM_NUMBER in ValueShape.TIME.forms)
        assertFalse(Form.FORM_NUMBER in formsOffered(WidgetKind.MEASURE, "vacation", ValueShape.TIME))
    }

    @Test
    fun labelAndIconNullAndEmptyBehaveTheSame() {
        fun labelIcon(label: String?, icon: String?, cols: Int) =
            Widget(measure = MeasureTile(), label = label.orEmpty(), icon = icon.orEmpty(), place = WirePlace(cols = cols, rows = 1)).labelIcon

        assertEquals(labelIcon(null, "star", 1), labelIcon("", "star", 1))
        assertEquals("star", labelIcon("", "star", 1))
        assertNull(labelIcon("CPU", "star", 1))
        assertEquals("star", labelIcon("CPU", "star", 2))
        assertEquals(labelIcon(null, null, 2), labelIcon(null, "", 2))
    }
}
