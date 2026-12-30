package app.fresence.model.scene

import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.resolveCard
import com.squareup.wire.durationOfSeconds
import com.squareup.wire.ofEpochSecond
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.Color
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.Load
import fresence.content.v1.MeasureTile
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.MediaTile
import fresence.content.v1.Place
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneTile
import fresence.content.v1.TextTile
import fresence.content.v1.Weather
import fresence.content.v1.WeatherHour
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val Noon = Instant.fromEpochSeconds(1_800_000_000L)
private val Valid = 2.hours

class LookFitTest {
    private val laptop = DeviceId("laptop".encodeUtf8())
    private val phone = DeviceId("phone".encodeUtf8())
    private val battery = ElementId("battery")
    private val drawnRef = ElementRef(element = "tile_look", device = laptop.bytes)
    private val tile = Widget(
        battery = BatteryTile(devices = listOf(laptop.bytes, phone.bytes)),
        drawn = SceneTile(ref = drawnRef),
        place = Place(cols = 2, rows = 2),
    )
    private val card = Card(
        devices = listOf(laptop, phone).map { Device(device_id = it.bytes, kind = DeviceKind.DEVICE_KIND_PHONE) },
        layout = Layout(detail = listOf(tile)),
    )

    private fun charge(level: Float, at: Instant = Noon) = Element(
        id = battery.value,
        observed_at = ofEpochSecond(at.epochSeconds, 0),
        valid_for = durationOfSeconds(Valid.inWholeSeconds, 0),
        battery = Battery(level = level),
    )

    private fun readings(onPhone: Element?) = mapOf(
        laptop to mapOf(battery to charge(0.9f)),
        phone to onPhone?.let { mapOf(battery to it) }.orEmpty(),
    )

    /** What the drawer sends for `held`, with the scene coloured by nothing but its size. */
    private fun Map<DeviceId, Map<ElementId, Element>>.withDrawingOf(
        held: Map<DeviceId, Map<ElementId, Element>>,
        of: Widget = tile,
    ): Map<DeviceId, Map<ElementId, Element>> {
        val rows = lookRows(checkNotNull(of.lookRefs), Noon) { held[DeviceId(it.device)]?.get(ElementId(it.element)) }?.dressed(of.dress)
        val drawing = SceneDrawing(tile = "look", scene = Scene(), cols = 2, rows = 2, observed_at = ofEpochSecond(Noon.epochSeconds, 0), look = rows)
        return this + (laptop to getValue(laptop) + (ElementId(drawnRef.element) to checkNotNull(sceneElement("look", listOf(drawing)))))
    }

    /** One viewer that follows a card the way the engine does. */
    private inner class Viewer(var shown: Card = card, private val active: Set<DeviceId> = setOf(laptop, phone)) {
        private var lag: LookLag? = null

        fun look(elements: Map<DeviceId, Map<ElementId, Element>>, after: Duration): Scene? {
            val now = Noon + after
            lag = lookLag(lag, shown, elements, now)
            return resolveCard(shown, active, elements, now, behind = checkNotNull(lag).behind(now)).detail.single().look
        }

        val nextAt: Duration? get() = lag?.nextAt?.minus(Noon)
    }

    @Test
    fun theLookStaysWhileTheChargeIsTheSameForAnHour() {
        val viewer = Viewer()
        val drawn = readings(charge(0.5f)).withDrawingOf(readings(charge(0.5f)))
        val again = readings(charge(0.5f, at = Noon + 59.minutes)).withDrawingOf(readings(charge(0.5f)))
        assertNotNull(viewer.look(drawn, 1.seconds))
        assertNotNull(viewer.look(drawn, 58.minutes))
        assertNotNull(viewer.look(again, 60.minutes))
    }

    @Test
    fun aChangedChargeKeepsTheLookUntilItsNewDrawingComes() {
        val viewer = Viewer()
        val old = readings(charge(0.5f))
        val new = readings(charge(0.4f, at = Noon + 5.minutes))
        assertNotNull(viewer.look(old.withDrawingOf(old), 1.minutes))
        assertNotNull(viewer.look(new.withDrawingOf(old), 5.minutes))
        assertEquals(7.minutes, viewer.nextAt)
        assertNotNull(viewer.look(new.withDrawingOf(new), 6.minutes))
        assertNotNull(viewer.look(new.withDrawingOf(new), 20.minutes))
    }

    @Test
    fun aSleepingDrawerGivesWayToThePlainTileAfterTwoMinutesHoweverOftenTheReadingIsTakenAgain() {
        val viewer = Viewer()
        val old = readings(charge(0.5f))
        assertNotNull(viewer.look(old.withDrawingOf(old), 1.minutes))
        assertNotNull(viewer.look(readings(charge(0.4f, at = Noon + 5.minutes)).withDrawingOf(old), 5.minutes))
        assertNotNull(viewer.look(readings(charge(0.3f, at = Noon + 6.minutes)).withDrawingOf(old), 6.minutes))
        assertNull(viewer.look(readings(charge(0.3f, at = Noon + 7.minutes)).withDrawingOf(old), 7.minutes))
        val awake = readings(charge(0.3f, at = Noon + 7.minutes))
        assertNotNull(viewer.look(awake.withDrawingOf(awake), 8.minutes))
    }

    @Test
    fun aDeviceThatGoesOffCountsAsAChangeAtItsOwnMoment() {
        val viewer = Viewer()
        val old = readings(charge(0.5f))
        val drawn = old.withDrawingOf(old)
        assertNotNull(viewer.look(drawn, 1.minutes))
        assertEquals(Valid, viewer.nextAt)
        assertNotNull(viewer.look(drawn, Valid))
        assertNull(viewer.look(drawn, Valid + 2.minutes))
    }

    @Test
    fun aViewerThatJustStartedDoesNotShowAnOldDrawingForTwoMinutesMore() {
        val new = readings(charge(0.4f, at = Noon + 5.minutes))
        assertNull(Viewer().look(new.withDrawingOf(readings(charge(0.5f))), 30.minutes))
    }

    @Test
    fun thePlainTileShowsBeforeTheFirstDrawingAndBeforeEveryRowHasAReading() {
        val both = readings(charge(0.5f))
        assertNull(Viewer().look(both, 1.minutes))
        assertNull(Viewer().look(readings(null).withDrawingOf(both), 1.minutes))
    }

    @Test
    fun aDrawingOfOtherRowsOrOfARevokedDeviceIsNotShown() {
        val both = readings(charge(0.5f))
        val onlyPhone = tile.copy(battery = BatteryTile(devices = listOf(phone.bytes)))
        assertNull(Viewer().look(both.withDrawingOf(both, of = onlyPhone), 1.minutes))
        assertNull(Viewer(active = setOf(laptop)).look(both.withDrawingOf(both), 1.minutes))
        assertNull(Viewer(active = setOf(phone)).look(both.withDrawingOf(both), 1.minutes))
    }

    private fun Widget.onCard() = card.copy(layout = Layout(detail = listOf(this)))

    @Test
    fun aTileLabelledOrColouredAnewWhileTheDrawerSleepsLosesItsOldDrawingAfterTwoMinutes() {
        val drawn = readings(charge(0.5f)).let { it.withDrawingOf(it) }
        for (changed in listOf(tile.copy(label = "Desk"), tile.copy(color = Color.COLOR_PRIMARY))) {
            val viewer = Viewer()
            assertNotNull(viewer.look(drawn, 1.minutes))

            viewer.shown = changed.onCard()

            assertNotNull(viewer.look(drawn, 10.minutes))
            assertEquals(12.minutes, viewer.nextAt)
            assertNull(viewer.look(drawn, 12.minutes))
            assertNotNull(viewer.look(drawn.withDrawingOf(drawn, of = changed), 13.minutes))
        }
    }

    @Test
    fun aSecondNewLabelWhileTheDrawerSleepsDoesNotKeepTheOldDrawingLonger() {
        val drawn = readings(charge(0.5f)).let { it.withDrawingOf(it) }
        val viewer = Viewer()
        viewer.look(drawn, 1.minutes)
        viewer.shown = tile.copy(label = "Desk").onCard()
        viewer.look(drawn, 10.minutes)

        viewer.shown = tile.copy(label = "Work").onCard()

        assertNotNull(viewer.look(drawn, 11.minutes))
        assertNull(viewer.look(drawn, 12.minutes))
    }

    @Test
    fun aCopyOfATileWithAnotherLabelTakesNoGraceFromAnotherCopy() {
        val drawn = readings(charge(0.5f)).let { it.withDrawingOf(it) }
        val copy = tile.copy(label = "Desk")
        fun beside(other: Widget) = card.copy(layout = Layout(detail = listOf(copy, other)))
        val lag = lookLag(lookLag(LookLag(), beside(tile), drawn, Noon), beside(tile.copy(label = "Work")), drawn, Noon + 5.minutes)

        assertEquals(setOf(Noon, Noon + 5.minutes), lag.since.values.toSet())
    }

    @Test
    fun aViewerThatJustStartedDoesNotShowTheLabelOfAnotherTile() {
        val drawn = readings(charge(0.5f)).let { it.withDrawingOf(it, of = tile.copy(label = "Desk")) }
        assertNull(Viewer().look(drawn, 1.seconds))
    }

    @Test
    fun newValuesInADrawingWithAnotherLabelDoNotBringItBack() {
        val viewer = Viewer(tile.copy(label = "Desk").onCard())
        val before = readings(charge(0.5f)).let { it.withDrawingOf(it) }
        val after = readings(charge(0.4f, at = Noon + 5.minutes)).let { it.withDrawingOf(it) }

        viewer.look(before, 1.minutes)

        assertNull(viewer.look(after, 5.minutes))
    }

    @Test
    fun aLabelTooLongForACardIsTheSameLabelForItsDrawerAndItsViewer() {
        val long = tile.copy(label = "a".repeat(300))
        val drawn = readings(charge(0.5f)).let { it.withDrawingOf(it, of = long) }
        assertNotNull(Viewer(long.onCard()).look(drawn, 1.minutes))
    }

    @Test
    fun aVinylThatPlaysMusicOnlyShowsNoLookOfAVideo() {
        val vinyl = Widget(media = MediaTile(ref = ElementRef(element = "media")), forms = listOf(Form.FORM_VINYL), drawn = tile.drawn, place = tile.place)
        fun look(form: Form, kind: MediaKind): Scene? {
            val shown = vinyl.copy(forms = listOf(form))
            val media = charge(0f).copy(id = "media", battery = null, media = Media(kind = kind, playing = true, title = "Reunion"))
            val held = mapOf(laptop to mapOf(ElementId("media") to media))
            val bound = vinyl.copy(media = MediaTile(ref = ElementRef(element = "media", device = laptop.bytes)))
            return Viewer(card.copy(layout = Layout(detail = listOf(shown)))).look(held.withDrawingOf(held, bound), 1.seconds)
        }

        assertNotNull(look(Form.FORM_VINYL, MediaKind.MEDIA_KIND_MUSIC))
        assertNull(look(Form.FORM_VINYL, MediaKind.MEDIA_KIND_VIDEO))
        assertNotNull(look(Form.FORM_PLAYER, MediaKind.MEDIA_KIND_VIDEO))
    }

    @Test
    fun aForecastWhoseDrawerSleepsGivesWayToTheTileOnceTheNextHourStarts() {
        val sky = Widget(weather = WeatherTile(ref = ElementRef(element = "weather", device = laptop.bytes)), drawn = tile.drawn, place = tile.place)
        val hours = List(48) { WeatherHour(at = ofEpochSecond((Noon + it.hours).epochSeconds, 0), temp_c = 20f) }
        val held = mapOf(laptop to mapOf(ElementId("weather") to charge(0f).copy(id = "weather", battery = null, weather = Weather(hours = hours))))
        val drawn = held.withDrawingOf(held, sky)
        val shown = card.copy(layout = Layout(detail = listOf(sky)))
        val viewer = Viewer(shown)

        assertNotNull(viewer.look(drawn, 1.minutes))
        assertEquals(1.hours, viewer.nextAt)
        assertNotNull(viewer.look(drawn, 1.hours))
        assertEquals(1.hours + 2.minutes, viewer.nextAt)
        assertNull(viewer.look(drawn, 1.hours + 2.minutes))
        assertNotNull(Viewer(shown).look(drawn, 1.hours + 1.minutes))
        assertNull(Viewer(shown).look(drawn, 1.hours + 3.minutes))
    }

    @Test
    fun aLookOfATextLongerThanAViewerShowsStaysAndGoesWithOtherWords() {
        val note = Widget(text = TextTile(text = "a".repeat(255) + "\uD83D\uDE00 and on", subtext = "b".repeat(300)), drawn = tile.drawn, place = tile.place)
        val held = readings(null).withDrawingOf(readings(null), note)
        fun shown(text: TextTile) = Viewer(card.copy(layout = Layout(detail = listOf(note.copy(text = text)))))

        assertNotNull(shown(checkNotNull(note.text)).look(held, 1.hours))
        assertNull(shown(TextTile(text = "Lisbon")).look(held, 1.seconds))
    }

    @Test
    fun aLookOfAnotherDeviceThanTheViewerTakesNeverShowsHoweverOftenItIsRedrawn() {
        val newest = Widget(measure = MeasureTile(ref = ElementRef(element = "cpu")), drawn = tile.drawn, place = tile.place)
        fun load(share: Float, at: Instant) = charge(0f, at).copy(id = "cpu", battery = null, load = Load(fraction = share))
        fun held(minute: Int, drawnOf: DeviceId): Map<DeviceId, Map<ElementId, Element>> {
            val cpu = ElementId("cpu")
            val onLaptop = load(minute / 100f, Noon + minute.minutes)
            val onPhone = load(0.9f, Noon + minute.minutes + 1.seconds)
            val rows = lookRows(listOf(ElementRef(element = "cpu", device = drawnOf.bytes)), Noon) { if (drawnOf == laptop) onLaptop else onPhone }
            val drawing = SceneDrawing(tile = "look", scene = Scene(), cols = 2, rows = 2, observed_at = onLaptop.observed_at, look = rows)
            val scenes = ElementId(drawnRef.element) to checkNotNull(sceneElement("look", listOf(drawing)))
            return mapOf(laptop to mapOf(cpu to onLaptop, scenes), phone to mapOf(cpu to onPhone))
        }
        val viewer = Viewer(card.copy(layout = Layout(detail = listOf(newest))))

        assertEquals(List(6) { null }, (1..6).map { viewer.look(held(it, drawnOf = laptop), it.minutes + 2.seconds) })
        assertNotNull(viewer.look(held(7, drawnOf = phone), 7.minutes + 2.seconds))
    }
}
