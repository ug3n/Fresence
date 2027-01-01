package app.fresence.card.tile

import app.fresence.card.geometry.GridSize
import app.fresence.card.media.MediaTile
import app.fresence.card.media.art
import app.fresence.card.sky.at
import app.fresence.model.DeviceId
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.model.toWire
import fresence.content.v1.Background
import fresence.content.v1.Card
import fresence.content.v1.ChessTile
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Game
import fresence.content.v1.GameTile
import fresence.content.v1.Layout
import fresence.content.v1.Load
import fresence.content.v1.MeasureTile
import fresence.content.v1.Media
import fresence.content.v1.MediaTile
import fresence.content.v1.Photo
import fresence.content.v1.PhotosTile
import fresence.content.v1.Place
import fresence.content.v1.ProgramTile
import fresence.content.v1.TimeMode
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import fresence.media.v1.Kind
import okio.ByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import fresence.content.v1.Clip as WireClip
import fresence.content.v1.GameArt as WireGameArt

class ResolveRulesTest {
    private val now = Instant.parse("2026-09-27T12:00:00Z")
    private val expiry = now + 5.minutes
    private val url = "https://example.com/a.gif"

    private fun tile(
        background: Background? = null,
        forms: List<Form> = emptyList(),
        cols: Int = 1,
        rows: Int = 1,
        kind: Widget.() -> Widget = { copy(measure = MeasureTile(ref = ElementRef(element = "cpu"))) },
    ) = Widget(place = Place(cols = cols, rows = rows), background = background, forms = forms).kind()

    private fun shown(widget: Widget, vararg elements: Element) = WidgetView(
        widget,
        WidgetState.Shown(elements.associate { it.id to ResolvedElement(DeviceId(ByteString.EMPTY), it, now, stale = false) }, now, offline = false),
        null,
    )

    @Test
    fun aTileShowsANumberOnlyWhileItIsCurrent() {
        val current = shown(tile(), Element(id = "cpu", load = Load(fraction = 0.23f)))
        val state = current.state as WidgetState.Shown
        val stale = current.copy(state = state.copy(elements = state.elements.mapValues { it.value.copy(stale = true) }))

        assertTrue(current.showsNumber())
        assertFalse(stale.showsNumber())
        assertFalse(current.copy(state = WidgetState.Absent).showsNumber())
    }

    private fun photo(expiresAt: Instant?) = Element(id = "photo:p", photo = Photo(expires_at = expiresAt?.toWire()))

    private fun clip(expiresAt: Instant?) = Element(id = "clip:c", clip = WireClip(expires_at = expiresAt?.toWire()))

    private fun media(art: String) = Element(id = MEDIA_ELEMENT, media = Media(playing = true, title = "Song", art_url = art))

    private fun game(art: WireGameArt) = Element(id = GAME_ELEMENT, game = Game(name = "Hades", art = art))

    private val urlBackground = Background(url = url)
    private val livePhoto = Background(live = Kind.KIND_PHOTO)
    private val liveClip = Background(live = Kind.KIND_CLIP)
    private val mediaBackground = Background(element = ElementRef(element = MEDIA_ELEMENT))
    private val gameBackground = Background(element = ElementRef(element = GAME_ELEMENT))

    @Test
    fun aStaticDateReadsItsTimeWithoutAnElement() {
        val widget = tile(forms = listOf(Form.FORM_TIMER), cols = 2) {
            copy(measure = MeasureTile(at = expiry.toWire(), time_mode = TimeMode.TIME_MODE_UNTIL))
        }
        val view = resolveCard(Card(layout = Layout(row = listOf(widget))), emptySet(), emptyMap(), now).row.single()
        assertEquals(Visibility.SHOWN, view.visibility())
        assertEquals(MeasureReading(time = expiry), view.reading())
        assertEquals(Form.FORM_TIMER, view.widget.shownForm(view.reading()))
    }

    @Test
    fun aReferenceTakesPrecedenceOverTheStaticDate() {
        val widget = tile {
            copy(measure = MeasureTile(ref = ElementRef(element = "missing"), at = expiry.toWire()))
        }
        assertNull(shown(widget).reading())
    }

    @Test
    fun aStaticDateWithAnEmptyReferenceStillReadsItsTime() {
        val widget = tile(forms = listOf(Form.FORM_TIMER), cols = 2) {
            copy(measure = MeasureTile(ref = ElementRef(), at = expiry.toWire()))
        }
        assertEquals(MeasureReading(time = expiry), shown(widget).reading())
    }

    @Test
    fun urlBackgroundShowsOnATileThatTakesOneEvenWithoutData() {
        val widget = tile(urlBackground)
        assertEquals(Backdrop.Picture(url), WidgetView(widget, WidgetState.Absent, null).backdrop(null, null, now))
        assertEquals(Backdrop.Picture(url), shown(widget).backdrop(null, null, now))
        assertNull(shown(tile()).backdrop(null, null, now))
    }

    @Test
    fun seriesTileShowsItsBackgroundOnlyWhileNoPostIsLive() {
        val widget = tile(urlBackground) { copy(photos = PhotosTile()) }
        assertEquals(Backdrop.Picture(url), shown(widget).backdrop(null, null, now))
        assertNull(shown(widget, photo(expiry)).backdrop(null, null, now))
        assertNull(shown(widget, clip(expiry)).backdrop(null, null, now))
        assertEquals(Backdrop.Picture(url), shown(widget, photo(expiry)).backdrop(null, null, expiry))
        assertNull(shown(tile(livePhoto) { copy(photos = PhotosTile()) }).backdrop("file", null, now))
    }

    @Test
    fun liveBackgroundNeedsAFutureExpiryAndTheFile() {
        val widget = tile(livePhoto)
        assertEquals(Backdrop.Picture("file"), shown(widget, photo(expiry)).backdrop("file", null, now))
        assertNull(shown(widget, photo(expiry)).backdrop("file", null, expiry))
        assertNull(shown(widget, photo(expiry)).backdrop(null, null, now))
        assertNull(shown(widget).backdrop("file", null, now))
        assertNull(shown(widget, clip(expiry)).backdrop("file", null, now))
    }

    @Test
    fun clipBackgroundCarriesTheClipBeforeItsFileArrivesAndNothingAfterExpiry() {
        val widget = tile(liveClip)
        val post = clip(expiry).clip!!
        assertEquals(Backdrop.Clip(ClipPost("c", post), null), shown(widget, clip(expiry)).backdrop(null, null, now))
        assertEquals(Backdrop.Clip(ClipPost("c", post), "file"), shown(widget, clip(expiry)).backdrop(null, "file", now))
        assertNull(shown(widget, clip(expiry)).backdrop(null, "file", expiry))
        assertNull(shown(widget, photo(expiry)).backdrop(null, "file", now))
    }

    @Test
    fun musicBackgroundShowsTheTrackArtWhileThereIsSome() {
        val widget = tile(mediaBackground)
        assertEquals(Backdrop.Picture("https://art/1.jpg"), shown(widget, media("https://art/1.jpg")).backdrop(null, null, now))
        assertNull(shown(widget, media("")).backdrop(null, null, now))
        assertNull(shown(widget).backdrop(null, null, now))
        assertNull(WidgetView(widget, WidgetState.Absent, null).backdrop(null, null, now))
    }

    @Test
    fun gameBackgroundPrefersTheHeroThenTheHeaderThenTheCover() {
        val widget = tile(gameBackground)
        fun backdrop(art: WireGameArt) = shown(widget, game(art)).backdrop(null, null, now)
        assertEquals(Backdrop.Picture("https://hero"), backdrop(WireGameArt(hero = "https://hero", header_ = "https://header", cover = "https://cover")))
        assertEquals(Backdrop.Picture("https://header"), backdrop(WireGameArt(header_ = "https://header", cover = "https://cover")))
        assertEquals(Backdrop.Picture("https://cover"), backdrop(WireGameArt(cover = "https://cover")))
        assertNull(backdrop(WireGameArt(logo = "https://logo")))
    }

    @Test
    fun tilesPaintingTheirOwnArtIgnoreTheBackground() {
        val art = media("https://art/1.jpg")
        fun backdrop(widget: Widget) = shown(widget, art).backdrop(null, null, now)
        val picture = Backdrop.Picture("https://art/1.jpg")
        fun player(cols: Int, rows: Int, form: Form) = tile(mediaBackground, listOf(form), cols, rows) { copy(media = MediaTile()) }
        assertNull(backdrop(player(1, 1, Form.FORM_PLAYER)))
        assertNull(backdrop(player(2, 2, Form.FORM_PLAYER)))
        assertEquals(picture, backdrop(player(2, 1, Form.FORM_PLAYER)))
        assertEquals(picture, backdrop(player(1, 1, Form.FORM_VINYL)))
        assertEquals(picture, backdrop(player(2, 2, Form.FORM_VINYL)))
        assertNull(backdrop(tile(mediaBackground, listOf(Form.FORM_SKY), 2, 2) { copy(weather = WeatherTile()) }))
        assertEquals(picture, backdrop(tile(mediaBackground, listOf(Form.FORM_TEMP), 2, 2) { copy(weather = WeatherTile()) }))
        assertEquals(picture, backdrop(tile(mediaBackground, listOf(Form.FORM_BOARD), 2, 2) { copy(chess = ChessTile()) }))
        assertEquals(picture, backdrop(tile(mediaBackground, listOf(Form.FORM_RATING), 2, 2) { copy(chess = ChessTile()) }))
        assertNull(backdrop(tile(mediaBackground) { copy(game = GameTile()) }))
    }

    @Test
    fun editorSampleStandsInOnlyForALiveBackgroundWithoutData() {
        assertNotNull(tile(livePhoto).sampleBackdrop())
        assertNotNull(tile(liveClip).sampleBackdrop())
        assertNotNull(tile(mediaBackground).sampleBackdrop())
        assertNotNull(tile(gameBackground).sampleBackdrop())
        assertNull(tile(urlBackground).sampleBackdrop())
        assertNull(tile().sampleBackdrop())
        assertNull(tile(mediaBackground, listOf(Form.FORM_PLAYER), 2, 2) { copy(media = MediaTile()) }.sampleBackdrop())
    }

    @Test
    fun formForeignToTheTypeFallsBackToItsFirstForm() {
        assertEquals(Form.FORM_PLAYER, tile(forms = listOf(Form.FORM_RING)) { copy(media = MediaTile()) }.shownForm)
        assertEquals(Form.FORM_TEXT, tile(forms = listOf(Form.FORM_PLAYER)).shownForm)
        assertEquals(Form.FORM_BANNER, tile(forms = listOf(Form.FORM_BOARD)) { copy(game = GameTile()) }.shownForm)
        assertEquals(Form.FORM_BANNER, tile(forms = listOf(Form.FORM_RING)) { copy(game = GameTile()) }.shownForm)
        assertEquals(Form.FORM_COVER, tile(forms = listOf(Form.FORM_RING, Form.FORM_COVER)) { copy(game = GameTile()) }.shownForm)
        assertEquals(Form.FORM_SKY, tile(forms = listOf(Form.FORM_RING)) { copy(weather = WeatherTile()) }.shownForm)
        assertEquals(Form.FORM_RING, tile(forms = listOf(Form.FORM_RING)).shownForm)
        assertEquals(Form.FORM_TEXT, tile().shownForm)
    }

    @Test
    fun everyFormOfAValueShapeIsOfferedForAMeasure() {
        val offered = formsFor(WidgetKind.MEASURE)
        for (shape in ValueShape.entries) {
            assertTrue(shape.forms.isNotEmpty(), "$shape")
            assertTrue(offered.containsAll(shape.forms), "$shape")
        }
    }

    @Test
    fun aProgramWidgetIsDrawnAsATileOfItsOwnerAndNotAsAnUnknownKind() {
        assertEquals(WidgetKind.SCENE, Widget(program = ProgramTile(tile = "water")).kind)
    }

    @Test
    fun aPlayerTileDoesNotFitOneByOneWhileVinylDoes() {
        val player = Widget(place = Place(cols = 1, rows = 1), forms = listOf(Form.FORM_PLAYER), media = MediaTile(ref = ElementRef(element = "media")))
        assertTrue(!player.fits(GridSize(1, 1)))
        assertTrue(player.fits(GridSize(2, 1)))
        assertTrue(player.copy(forms = listOf(Form.FORM_VINYL)).fits(GridSize(1, 1)))
    }
}
