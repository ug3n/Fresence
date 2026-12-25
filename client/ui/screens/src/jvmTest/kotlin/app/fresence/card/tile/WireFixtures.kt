package app.fresence.card.tile

import app.fresence.card.geometry.Place
import app.fresence.card.media.MediaTile
import app.fresence.model.BatteryRow
import app.fresence.model.CLIP_PREFIX
import app.fresence.model.DeviceId
import app.fresence.model.DeviceLabel
import app.fresence.model.DeviceName
import app.fresence.model.PHOTO_PREFIX
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.toWire
import fresence.content.v1.AirQuality
import fresence.content.v1.AirTile
import fresence.content.v1.Background
import fresence.content.v1.BatteryTile
import fresence.content.v1.Chess
import fresence.content.v1.ChessTile
import fresence.content.v1.Clip
import fresence.content.v1.ClockTile
import fresence.content.v1.Color
import fresence.content.v1.ComputerTile
import fresence.content.v1.Date
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.FlightTile
import fresence.content.v1.Form
import fresence.content.v1.Fraction
import fresence.content.v1.Game
import fresence.content.v1.GameTile
import fresence.content.v1.ImageTile
import fresence.content.v1.MeasureTile
import fresence.content.v1.Media
import fresence.content.v1.MediaTile
import fresence.content.v1.OnMissing
import fresence.content.v1.Photo
import fresence.content.v1.PhotosTile
import fresence.content.v1.SeasonKind
import fresence.content.v1.SeasonTile
import fresence.content.v1.TextTile
import fresence.content.v1.TextValue
import fresence.content.v1.TileShape
import fresence.content.v1.TimeMode
import fresence.content.v1.TimePoint
import fresence.content.v1.TimeZone
import fresence.content.v1.Value
import fresence.content.v1.Weather
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import okio.ByteString
import kotlin.time.Instant

internal fun tile(
    kind: WidgetKind,
    place: Place = Place(col = 0, cols = 1, row = 0, rows = 1),
    form: Form? = null,
    source: String? = null,
    color: Color = Color.COLOR_UNSPECIFIED,
    shape: TileShape = TileShape.TILE_SHAPE_UNSPECIFIED,
    label: String = "",
    icon: String = "",
    timeMode: TimeMode = TimeMode.TIME_MODE_UNSPECIFIED,
    url: String = "",
    onMissing: OnMissing = OnMissing.ON_MISSING_UNSPECIFIED,
    background: Background? = null,
    flight: FlightTile? = null,
): Widget {
    fun ref(element: String) = ElementRef(element = element)
    return Widget(
        shape = shape,
        color = color,
        label = label,
        icon = icon,
        on_missing = onMissing,
        background = background,
        forms = listOfNotNull(form),
        measure = MeasureTile(ref = source?.let(::ref), time_mode = timeMode).takeIf { kind == WidgetKind.MEASURE },
        battery = BatteryTile(devices = listOf(ByteString.EMPTY)).takeIf { kind == WidgetKind.BATTERY },
        computer = ComputerTile().takeIf { kind == WidgetKind.COMPUTER },
        media = MediaTile(ref = ref(MEDIA_ELEMENT)).takeIf { kind == WidgetKind.MEDIA },
        game = GameTile(ref = ref(GAME_ELEMENT)).takeIf { kind == WidgetKind.GAME },
        weather = WeatherTile(ref = ref(WEATHER_ELEMENT)).takeIf { kind == WidgetKind.WEATHER },
        chess = ChessTile(ref = ref(CHESS_ELEMENT)).takeIf { kind == WidgetKind.CHESS },
        clock = ClockTile(ref = ref(TIME_ZONE_ELEMENT)).takeIf { kind == WidgetKind.CLOCK },
        photos = PhotosTile().takeIf { kind == WidgetKind.PHOTOS },
        image = ImageTile(url = url).takeIf { kind == WidgetKind.IMAGE },
        text = TextTile().takeIf { kind == WidgetKind.TEXT },
        air = AirTile(ref = ref(AIR_ELEMENT)).takeIf { kind == WidgetKind.AIR },
        flight = (flight ?: FlightTile(ref = ref(FLIGHT_ELEMENT))).takeIf { kind == WidgetKind.FLIGHT },
        season = SeasonTile(SeasonKind.SEASON_KIND_NEW_YEAR, 2027).takeIf { kind == WidgetKind.SEASON },
    ).withGridPlace(place)
}

internal fun flightEntry(number: String = "", callsign: String = "", date: LocalDate? = null, origin: String = "", destination: String = "") = FlightTile(
    ref = ElementRef(element = FLIGHT_ELEMENT),
    flight_number = number,
    callsign = callsign,
    date = date?.let { Date(year = it.year, month = it.month.number, day = it.day) },
    origin = origin,
    destination = destination,
)

internal class ElementsBuilder {
    private val items = LinkedHashMap<String, Element>()

    fun build(): Map<String, Element> = items

    fun element(element: Element) {
        items[element.id] = element
    }

    fun value(id: String, value: Value) = element(Element(id = id, value_ = value))

    fun text(id: String, text: String, subtext: String = "") = value(id, Value(text = TextValue(text = text, subtext = subtext)))

    fun fraction(id: String, text: String, fill: Double, parts: List<Double> = emptyList()) =
        value(id, Value(fraction = Fraction(label = TextValue(text = text), fill = fill.toFloat(), parts = parts.map(Double::toFloat))))

    fun time(id: String, at: Instant? = null, since: Instant? = null) = value(id, Value(time = TimePoint(time = at?.toWire(), since = since?.toWire())))

    fun media(media: Media) = element(Element(id = MEDIA_ELEMENT, media = media))

    fun game(game: Game) = element(Element(id = GAME_ELEMENT, game = game))

    fun weather(weather: Weather) = element(Element(id = WEATHER_ELEMENT, weather = weather))

    fun chess(chess: Chess) = element(Element(id = CHESS_ELEMENT, chess = chess))

    fun timeZone(utcOffsetS: Int) = element(Element(id = TIME_ZONE_ELEMENT, time_zone = TimeZone(utc_offset_s = utcOffsetS)))

    fun air(air: AirQuality) = element(Element(id = AIR_ELEMENT, air = air))

    fun photo(photo: Photo) = element(Element(id = "$PHOTO_PREFIX${photo.media_id.utf8()}", photo = photo))

    fun clip(clip: Clip) = element(Element(id = "$CLIP_PREFIX${clip.media_id.utf8()}", clip = clip))
}

internal fun elements(block: ElementsBuilder.() -> Unit): Map<String, Element> = ElementsBuilder().apply(block).build()

private val FixtureDevice = DeviceId(ByteString.EMPTY)
private val FixtureObservedAt = Instant.fromEpochSeconds(0)

internal fun resolved(element: Element, observedAt: Instant = FixtureObservedAt, stale: Boolean = false) =
    ResolvedElement(FixtureDevice, element, observedAt, stale)

internal fun shown(widget: Widget, elements: Map<String, Element>) = WidgetView(
    widget,
    WidgetState.Shown(elements.mapValues { resolved(it.value) }, null, offline = false),
    null,
    widget.battery?.devices.orEmpty().map { device ->
        BatteryRow(DeviceLabel(DeviceId(device), DeviceKind.DEVICE_KIND_PHONE, DeviceName("Pixel")), elements["battery"]?.let { resolved(it) })
    },
)
