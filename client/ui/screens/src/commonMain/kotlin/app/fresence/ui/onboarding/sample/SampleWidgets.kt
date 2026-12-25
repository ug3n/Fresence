package app.fresence.ui.onboarding.sample

import app.fresence.model.DeviceId
import app.fresence.model.Elements
import fresence.content.v1.AirTile
import fresence.content.v1.BatteryTile
import fresence.content.v1.ChessTile
import fresence.content.v1.ClockTile
import fresence.content.v1.Color
import fresence.content.v1.ComputerTile
import fresence.content.v1.Date
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.FlightTile
import fresence.content.v1.Form
import fresence.content.v1.GameTile
import fresence.content.v1.ImageTile
import fresence.content.v1.MeasureTile
import fresence.content.v1.MediaTile
import fresence.content.v1.PhotosTile
import fresence.content.v1.Place
import fresence.content.v1.Scene
import fresence.content.v1.TextTile
import fresence.content.v1.TileShape
import fresence.content.v1.TimeMode
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import kotlin.time.Duration
import kotlin.time.Instant

fun wire(t: Instant): com.squareup.wire.Instant = com.squareup.wire.ofEpochSecond(t.epochSeconds, t.nanosecondsOfSecond.toLong())

fun wire(d: Duration): com.squareup.wire.Duration = com.squareup.wire.durationOfSeconds(d.inWholeSeconds, (d.inWholeNanoseconds % NANOS_PER_SECOND))

fun com.squareup.wire.Instant.instant(): Instant = Instant.fromEpochSeconds(getEpochSecond(), getNano())

private const val NANOS_PER_SECOND = 1_000_000_000L

fun place(col: Int, row: Int, cols: Int, rows: Int) = Place(col = col, row = row, cols = cols, rows = rows)

fun ref(element: String, device: DeviceId? = null) = ElementRef(element = element, device = device?.bytes ?: ByteString.EMPTY)

class Look(
    val color: Color = Color.COLOR_UNSPECIFIED,
    val shape: TileShape = TileShape.TILE_SHAPE_UNSPECIFIED,
    val form: Form = Form.FORM_UNSPECIFIED,
    val icon: String = "",
    val label: String = "",
)

private fun Widget.styled(at: Place, look: Look) = copy(
    place = at,
    color = look.color,
    shape = look.shape,
    icon = look.icon,
    label = look.label,
    forms = if (look.form == Form.FORM_UNSPECIFIED) emptyList() else listOf(look.form),
)

fun measure(id: String, at: Place, look: Look = Look(), device: DeviceId? = null, mode: TimeMode = TimeMode.TIME_MODE_UNSPECIFIED) =
    Widget(measure = MeasureTile(ref = ref(id, device), time_mode = mode)).styled(at, look)

fun batteryTile(device: DeviceId, at: Place, look: Look = Look(), others: List<DeviceId> = emptyList()) =
    Widget(battery = BatteryTile(devices = (listOf(device) + others).map { it.bytes })).styled(at, look)

fun computerTile(device: DeviceId, elements: List<String>, at: Place, look: Look = Look()) =
    Widget(computer = ComputerTile(device = device.bytes, elements = elements)).styled(at, look)

fun mediaTile(at: Place, look: Look = Look(form = Form.FORM_PLAYER)) = Widget(media = MediaTile(ref = ref("media"))).styled(at, look)

fun gameTile(at: Place, look: Look = Look(form = Form.FORM_BANNER)) = Widget(game = GameTile(ref = ref("game"))).styled(at, look)

fun weatherTile(at: Place, look: Look = Look(form = Form.FORM_SKY)) = Widget(weather = WeatherTile(ref = ref("weather"))).styled(at, look)

fun airTile(at: Place) = Widget(air = AirTile(ref = ref("air"))).styled(at, Look())

fun flightTile(at: Place, date: Date) = Widget(
    flight = FlightTile(ref = ref("flight"), flight_number = "ZZ1234", callsign = "ZZZ1234", date = date, origin = "QVO", destination = "QED"),
).styled(at, Look())

fun dateOf(at: Instant): Date = at.toLocalDateTime(TimeZone.UTC).date.let { Date(year = it.year, month = it.month.number, day = it.day) }

fun chessTile(at: Place, look: Look = Look(form = Form.FORM_RATING)) = Widget(chess = ChessTile(ref = ref("chess"))).styled(at, look)

fun clockTile(at: Place, look: Look = Look(form = Form.FORM_CLOCK)) = Widget(clock = ClockTile(ref = ref("time_zone"))).styled(at, look)

fun photosTile(at: Place, look: Look = Look()) = Widget(photos = PhotosTile()).styled(at, look)

fun imageTile(url: String, at: Place, look: Look = Look()) = Widget(image = ImageTile(url = url)).styled(at, look)

fun textTile(text: String, subtext: String, at: Place, look: Look = Look(form = Form.FORM_TEXT)) =
    Widget(text = TextTile(text = text, subtext = subtext)).styled(at, look)

fun unknownTile(at: Place) = Widget().styled(at, Look())

// The 2x2 drawings of the shipped example tiles, as SampleTileScenes of :demo records them.
private const val COFFEE_SCENE =
    "CAEVAAAYQx0AABhDIg9vcmFuZ2VDb250YWluZXIqcAoGZWNoby0xEgUNAABwQhoFDQAAcEIqBQ0AAGDBOiRhcGFydChvcmFuZ2Usb3JhbmdlQ29udGFpbmVyLDAuMjgp" +
        "QDBqKwobbG9iZXM6NjowLjA5MzMzMzMzMzMzMzMzMzMyEgUNAADIQhoFDQAAyEIqbwoFZWNobzESBQ0AALhCGgUNAABwQioFDQAAYEE6JGFwYXJ0KG9yYW5nZSxvcmFu" +
        "Z2VDb250YWluZXIsMC4yOClAMGorChtsb2Jlczo2OjAuMDkzMzMzMzMzMzMzMzMzMzISBQ0AAMhCGgUNAADIQirSAgoCbWUSBQ0AAJhCGgUNAABwQioFDQAAAABitgIK" +
        "ZQoEYm9keRIFDQAAAAAaBQ0AAAAAOiJhcGFydChvcmFuZ2Usb3JhbmdlQ29udGFpbmVyLDAuMjgpaisKG2xvYmVzOjY6MC4wOTMzMzMzMzMzMzMzMzMzMhIFDQAAyEIa" +
        "BQ0AAMhCCmYKBWV5ZS0xEgUNAACAwRoFDQAAgMA6N2FwYXJ0KG9uT3JhbmdlLGFwYXJ0KG9yYW5nZSxvcmFuZ2VDb250YWluZXIsMC4yOCksMC40MilqFgoGY2lyY2xl" +
        "EgUNq6qaQRoFDQZbkEEKZQoEZXllMRIFDQAAgEEaBQ0AAIDAOjdhcGFydChvbk9yYW5nZSxhcGFydChvcmFuZ2Usb3JhbmdlQ29udGFpbmVyLDAuMjgpLDAuNDIpahYK" +
        "BmNpcmNsZRIFDauqmkEaBQ0GW5BBKkgKBXZhbHVlEgUNAACYQhoFDQAACkM6EW9uT3JhbmdlQ29udGFpbmVykgEdCgYyIGN1cHMSBGhlcm8aBQ0AANBBKgZjZW50ZXIy" +
        "BQoDY3Vw"

private const val WATER_SCENE =
    "CAEVAAAYQx0AABhDIg1ibHVlQ29udGFpbmVyKpEBCgV3YXRlcjo3bWl4KGJsdWVDb250YWluZXIsYXBhcnQoYmx1ZSxibHVlQ29udGFpbmVyLDAuMjgpLDAuMzQwKUI3" +
        "bWl4KGJsdWVDb250YWluZXIsYXBhcnQoYmx1ZSxibHVlQ29udGFpbmVyLDAuMjgpLDAuMTcwKYoBFQoFDZqZuUISBQ0AAABAGgUNAAC0QipICgV2YWx1ZRIFDQAAgEEa" +
        "BQ0AAARDOg9vbkJsdWVDb250YWluZXKSAR8KAzAuOBIEaGVybxoFDQAAYEIqBXN0YXJ0MgRiYXNlKjoKBGdvYWwSBQ09CutCGgUNAAAEQzoPb25CbHVlQ29udGFpbmVy" +
        "kgESCgFMEgZzdHJvbmcaBQ0AAHBBMgcKBWdsYXNz"

fun coffeeScene(): Scene = scene(COFFEE_SCENE)

fun waterScene(): Scene = scene(WATER_SCENE)

private fun scene(wire: String): Scene = Scene.ADAPTER.decode(checkNotNull(wire.decodeBase64()))

class Stamp(private val now: Instant) {
    fun element(id: String, ago: Duration, body: Element, validFor: Duration = Elements.spec(id)?.validFor ?: Duration.ZERO) =
        body.copy(id = id, observed_at = wire(now - ago), valid_for = wire(validFor))
}
