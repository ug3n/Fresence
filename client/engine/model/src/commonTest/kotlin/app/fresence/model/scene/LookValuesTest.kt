package app.fresence.model.scene

import com.squareup.wire.durationOfSeconds
import com.squareup.wire.ofEpochSecond
import fresence.content.v1.Accessory
import fresence.content.v1.AirQuality
import fresence.content.v1.AirTile
import fresence.content.v1.App
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Bytes
import fresence.content.v1.Chess
import fresence.content.v1.ChessColor
import fresence.content.v1.ChessEnding
import fresence.content.v1.ChessGame
import fresence.content.v1.ChessMode
import fresence.content.v1.ChessResult
import fresence.content.v1.ComputerTile
import fresence.content.v1.Dnd
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Fraction
import fresence.content.v1.Game
import fresence.content.v1.GameSession
import fresence.content.v1.Load
import fresence.content.v1.MeasureTile
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.MediaTile
import fresence.content.v1.RecentTrack
import fresence.content.v1.Sleep
import fresence.content.v1.Steps
import fresence.content.v1.Storage
import fresence.content.v1.TextTile
import fresence.content.v1.TextValue
import fresence.content.v1.TimePoint
import fresence.content.v1.Uptime
import fresence.content.v1.Value
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherDay
import fresence.content.v1.WeatherHour
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val NOON = 1_800_000_000L
private const val VALID = 600L
private const val HOUR = 3600L
private const val DAY = 24 * HOUR

class LookValuesTest {
    private val laptop = ElementRef(element = "battery", device = "laptop".encodeUtf8())
    private val mouse = ElementRef(element = "accessory:m:battery", device = "laptop".encodeUtf8())
    private val now = Instant.fromEpochSeconds(NOON + 60)

    private fun charge(level: Float, charging: Boolean = false, at: Long = NOON) = Element(
        id = "battery",
        observed_at = ofEpochSecond(at, 0),
        valid_for = durationOfSeconds(VALID, 0),
        battery = Battery(level = level, charging = charging),
    )

    private fun values(element: Element, at: Instant = now) = assertNotNull(lookRows(listOf(laptop), at) { element }).values

    @Test
    fun theSameChargeTakenAgainHasTheSameValues() {
        assertEquals(values(charge(0.5f)), values(charge(0.5f, at = NOON + 30)))
        assertEquals(values(charge(0.501f)), values(charge(0.503f)))
    }

    @Test
    fun aChargeAPlugAndADeviceGoneOffChangeTheValues() {
        val off = Instant.fromEpochSeconds(NOON + VALID)
        val all = listOf(values(charge(0.5f)), values(charge(0.51f)), values(charge(0.5f, charging = true)), values(charge(0.5f), off))
        assertEquals(all.size, all.toSet().size)
    }

    @Test
    fun anAccessoryThatWentAwayIsOff() {
        val here = charge(0.5f).copy(battery = null, accessory = Accessory(battery = Battery(level = 0.5f)))
        val away = here.copy(accessory = Accessory(battery = Battery(level = 0.5f), seen_at = ofEpochSecond(NOON, 0)))
        assertEquals(values(charge(0.5f)), values(here))
        assertNotEquals(values(here), values(away))
    }

    @Test
    fun aRowWithNoReadingHasNoValues() {
        assertNull(lookRows(listOf(laptop, mouse), now) { ref -> charge(0.5f).takeIf { ref == laptop } })
    }

    @Test
    fun theHashIsTheOneOfTheWire() {
        assertEquals("50:0:0".encodeUtf8().sha256().hex().take(16), values(charge(0.5f)).toULong().toString(16).padStart(16, '0'))
    }

    private fun hashOf(line: String) = line.encodeUtf8().sha256().hex().take(16)

    private fun hash(element: Element, at: Instant = now) = values(element, at).toULong().toString(16).padStart(16, '0')

    @Test
    fun theHashOfALoadIsTheOneOfTheWire() {
        val cpu = charge(0f).copy(id = "cpu", battery = null, load = Load(fraction = 0.346f))
        val disk = charge(0f).copy(id = "disk", battery = null, storage = Storage(used_bytes = 3, total_bytes = 4))
        assertEquals(hashOf("35:0"), hash(cpu))
        assertEquals(hashOf("75:0"), hash(disk))
        assertEquals(hashOf("0:0"), hash(disk.copy(storage = Storage())))
        assertEquals(hashOf("35:1"), hash(cpu, Instant.fromEpochSeconds(NOON + VALID)))
    }

    @Test
    fun aTileHasTheRowsItShows() {
        val battery = Widget(battery = BatteryTile(devices = listOf(laptop.device), accessories = listOf(mouse)))
        assertEquals(listOf(laptop, mouse), battery.lookRefs)
        assertEquals("battery", battery.lookRefs?.lookOf)
        val computer = Widget(computer = ComputerTile(device = laptop.device, elements = listOf("cpu", "disk")))
        assertEquals(listOf("cpu", "disk").map { ElementRef(element = it, device = laptop.device) }, computer.lookRefs)
        assertEquals("computer", computer.lookRefs?.lookOf)
        assertNull(Widget(computer = ComputerTile(elements = listOf("cpu", "disk"))).lookRefs)
        assertNull(Widget(measure = MeasureTile(ref = laptop)).lookRefs)
        val steps = Widget(measure = MeasureTile(ref = ElementRef(element = "steps")))
        assertEquals(listOf(ElementRef(element = "steps")), steps.lookRefs)
        assertEquals("measure", steps.lookRefs?.lookOf)
        assertEquals("measure", Widget(measure = MeasureTile(ref = ElementRef(element = "cpu"))).lookRefs?.lookOf)
        assertNull(Widget(measure = MeasureTile(ref = ElementRef(element = "time_zone"))).lookRefs)
        assertNull(Widget(measure = MeasureTile(ref = ElementRef(element = "steps"), day = "2027-01-01")).lookRefs)
    }

    @Test
    fun theHashOfOneValueIsTheOneOfTheWire() {
        fun read(element: Element) = hash(element.copy(observed_at = ofEpochSecond(NOON, 0), valid_for = durationOfSeconds(VALID, 0)))
        val bytes = Bytes(fraction = Fraction(label = TextValue(text = "Backup", subtext = "home"), fill = 0.257f), used_bytes = 5, total_bytes = 20)

        assertEquals(hashOf("1799990000:0"), read(Element(uptime = Uptime(since = ofEpochSecond(1_799_990_000, 7)))))
        assertEquals(hashOf("4200:8000:0,300,3900:0"), read(Element(steps = Steps(count = 4200, goal = 8000, per_hour = listOf(0, 300, 3900)))))
        assertEquals(hashOf("431:400,395:0"), read(Element(sleep = Sleep(duration = durationOfSeconds(431 * 60 + 59, 0), past_minutes = listOf(400, 395)))))
        assertEquals(hashOf("Krita:0"), read(Element(app = App(name = "Krita"))))
        assertEquals(hashOf(":0"), read(Element(dnd = Dnd())))
        assertEquals(hashOf("${NOON + 30}:1"), read(Element(dnd = Dnd(until = ofEpochSecond(NOON + 30, 0)))))
        assertEquals(hashOf("Backup:home:26:5:20:::3:9:0"), read(Element(value_ = Value(bytes = bytes, count = 3, max = 9))))
        val point = TimePoint(time = ofEpochSecond(NOON - 60, 0), since = ofEpochSecond(NOON - 90, 0))
        assertEquals(hashOf(":::::${NOON - 60}:${NOON - 90}:0:0:0"), read(Element(value_ = Value(time = point))))
    }

    private fun readNow(element: Element) = hash(element.copy(observed_at = ofEpochSecond(NOON, 0), valid_for = durationOfSeconds(VALID, 0)))

    @Test
    fun theHashOfMusicAndOfAGameIsTheOneOfTheWire() {
        val recent = listOf(RecentTrack(title = "Oblivion", artist = "Grimes", ended_at = ofEpochSecond(NOON - 9, 0)), RecentTrack(title = "Genesis"))
        val song = Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = "Reunion", artist = "M83", album = "Junk", player = "Spotify")
        val timed = song.copy(
            length = durationOfSeconds(244, 900),
            position = durationOfSeconds(70, 0),
            position_at = ofEpochSecond(NOON - 5, 0),
            recent = recent,
        )
        assertEquals(hashOf("1:0:Reunion:M83:Junk:Spotify:244:70:${NOON - 5}:Oblivion/Grimes/${NOON - 9},Genesis//:0"), readNow(Element(media = timed)))
        assertEquals(hashOf("0:1:::::0:0:::0"), readNow(Element(media = Media(kind = MediaKind.MEDIA_KIND_VIDEO))))

        val today = listOf(
            GameSession(name = "Celeste", started_at = ofEpochSecond(NOON - 90, 0), ended_at = ofEpochSecond(NOON - 60, 0)),
            GameSession(name = "Hades", started_at = ofEpochSecond(NOON - 30, 0)),
        )
        val game = Game(name = "Hades", started_at = ofEpochSecond(NOON - 30, 0), today = today)
        assertEquals(hashOf("Hades:${NOON - 30}:Celeste/${NOON - 90}/${NOON - 60},Hades/${NOON - 30}/:0"), readNow(Element(game = game)))
    }

    @Test
    fun theHashOfChessAndOfAirIsTheOneOfTheWire() {
        val last = ChessGame(
            fen = "8/8",
            color = ChessColor.CHESS_COLOR_BLACK,
            result = ChessResult.CHESS_RESULT_LOSS,
            ending = ChessEnding.CHESS_ENDING_RESIGN,
            opponent = "rookie",
            opponent_rating = 1510,
            moves = 31,
            delta = -8,
            ended_at = ofEpochSecond(NOON - 60, 0),
        )
        val rated = Chess(user = "fan", mode = ChessMode.CHESS_MODE_BLITZ, rating = 1500, best = 1650, history = listOf(1480, 1500))
        assertEquals(hashOf("fan:2:1500:1650:1480,1500::0"), readNow(Element(chess = rated)))
        assertEquals(hashOf("fan:2:1500:1650:1480,1500:2/2/2/rookie/1510/31/-8/${NOON - 60}/8/8:0"), readNow(Element(chess = rated.copy(last = last))))
        assertEquals(hashOf("42:p2:Almaty:0"), readNow(Element(air = AirQuality(us_aqi = 42, main_pollutant = "p2", city = "Almaty"))))
    }

    @Test
    fun aTileOfItsOwnKindTakesALookOfThatKindOnly() {
        val media = Widget(media = MediaTile(ref = ElementRef(element = "media")))
        assertEquals("media", media.lookRefs?.lookOf)
        assertEquals("air", Widget(air = AirTile(ref = ElementRef(element = "air"))).lookRefs?.lookOf)
        assertNull(Widget(measure = MeasureTile(ref = ElementRef(element = "media"))).lookRefs)
        assertNull(Widget(media = MediaTile()).lookRefs)
    }

    private fun forecast(hours: List<WeatherHour>, days: List<WeatherDay> = emptyList()) = Element(
        observed_at = ofEpochSecond(NOON, 0),
        valid_for = durationOfSeconds(DAY, 0),
        weather = Weather(place = "Almaty", hours = hours, days = days),
    )

    private fun hourAt(seconds: Long) = WeatherHour(at = ofEpochSecond(seconds, 0))

    private fun day(sunrise: Long, sunset: Long) = WeatherDay(sunrise = ofEpochSecond(sunrise, 0), sunset = ofEpochSecond(sunset, 0))

    @Test
    fun theHashOfAForecastIsTheOneOfTheWire() {
        val full = hourAt(NOON).copy(
            temp_c = -3.5f,
            condition = WeatherCondition.WEATHER_CONDITION_CLEAR,
            precip_mm = 1.25f,
            wind_kmh = 14,
            wind_dir_deg = 220,
            snow_cm = 0.7f,
            visibility_hm = 45,
            gust_kmh = 31,
            feels_c = -8,
            cloud_pct = 40,
            cloud_low_pct = 10,
        )
        val clear = WeatherCondition.WEATHER_CONDITION_CLEAR.value
        val shown = "$NOON/-3/$clear/13/14/220/7/45/31/-8/40/10"
        val days = listOf(day(NOON - 6 * HOUR, NOON + 6 * HOUR), day(NOON - 30 * HOUR, NOON - 18 * HOUR), day(NOON + 25 * HOUR, NOON + 30 * HOUR))
        val sun = "${NOON - 6 * HOUR}/${NOON + 6 * HOUR}"
        val hours = listOf(hourAt(NOON + 25 * HOUR), hourAt(NOON + 24 * HOUR), full, hourAt(NOON - HOUR))

        assertEquals(hashOf("Almaty:$shown,${NOON + 24 * HOUR}/0/0/0/0/0/0//0//0/0:$sun:0"), hash(forecast(hours, days)))
        assertNull(forecast(emptyList()).lookValue(now))
    }

    @Test
    fun theHashOfAForecastChangesOnlyWhenAnHourStarts() {
        val element = forecast(List(48) { hourAt(NOON + it * HOUR) }, listOf(day(NOON + 90, NOON + 10 * HOUR)))
        val byMinute = (0 until 180).map { hash(element, Instant.fromEpochSeconds(NOON) + it.minutes) }

        assertEquals(3, byMinute.distinct().size)
        assertEquals(byMinute.distinct(), listOf(0, 60, 120).map(byMinute::get))
        assertEquals(1, byMinute.take(60).distinct().size)
    }

    @Test
    fun theRefOfATextIsTheOneOfTheWire() {
        assertEquals(ElementRef(element = "text:a3719fb755644024"), TextTile(text = "Лиссабон", subtext = "until: 14").lookRef)
        assertEquals("text:ba768b331fd86cec", TextTile().lookRef.element)
        assertNotEquals(TextTile(text = "ab", subtext = "c").lookRef, TextTile(text = "a", subtext = "bc").lookRef)
        assertEquals("text", Widget(text = TextTile(text = "a")).lookRefs?.lookOf)
        assertEquals("weather", Widget(weather = WeatherTile(ref = ElementRef(element = "weather"))).lookRefs?.lookOf)
        assertEquals(hashOf(""), checkNotNull(lookRows(listOf(TextTile(text = "a").lookRef), now) { null }).values.toULong().toString(16).padStart(16, '0'))
    }

    @Test
    fun aRowWithNoDeviceTakesADrawingOfAnyAndAChosenOneOnlyItsOwn() {
        val anySteps = listOf(ElementRef(element = "steps"))
        val onPhone = listOf(ElementRef(element = "steps", device = "phone".encodeUtf8()))
        assertTrue(anySteps.covers(onPhone))
        assertFalse(onPhone.covers(listOf(ElementRef(element = "steps", device = "laptop".encodeUtf8()))))
        assertFalse(anySteps.covers(listOf(laptop)))
        assertFalse(anySteps.covers(null))
    }
}
