package app.fresence.card.tile

import app.fresence.model.DeviceId
import app.fresence.model.FlightPhase
import app.fresence.model.FlightView
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.toWire
import fresence.content.v1.AirQuality
import fresence.content.v1.AirTile
import fresence.content.v1.BatteryTile
import fresence.content.v1.Chess
import fresence.content.v1.ChessTile
import fresence.content.v1.ClockTile
import fresence.content.v1.ComputerTile
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Flight
import fresence.content.v1.FlightTile
import fresence.content.v1.Form
import fresence.content.v1.Fraction
import fresence.content.v1.Game
import fresence.content.v1.GameTile
import fresence.content.v1.ImageTile
import fresence.content.v1.MeasureTile
import fresence.content.v1.Media
import fresence.content.v1.MediaTile
import fresence.content.v1.PhotosTile
import fresence.content.v1.Place
import fresence.content.v1.SeasonKind
import fresence.content.v1.SeasonTile
import fresence.content.v1.TextTile
import fresence.content.v1.TextValue
import fresence.content.v1.Value
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherHour
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import okio.ByteString
import kotlin.time.Instant

internal const val SAMPLE_TILES_PER_GRID = 4
internal const val SAMPLE_MOUNT_SCOPE_RUNS = 945
internal const val SAMPLE_REMOUNT_SCOPE_RUNS = 671
internal const val SAMPLE_READING_SCOPE_RUNS = 65

internal val SampleUndrawnKinds = setOf(WidgetKind.CLIPS, WidgetKind.SCENE, WidgetKind.UNKNOWN)

internal val SampleLive = LiveValues(flights = mapOf(FLIGHT_ELEMENT to FlightView(FlightPhase.Scheduled, null, null, 0f)))

internal fun sampleCard(now: Instant, figureFill: Float): List<WidgetView> {
    fun view(widget: Widget, vararg elements: Element) = WidgetView(
        widget,
        WidgetState.Shown(
            elements.associate { it.id to ResolvedElement(DeviceId(ByteString.EMPTY), it, now, stale = false) },
            null,
            offline = false,
        ),
        null,
    )

    fun measured(id: String, form: Form, fill: Float) = view(
        Widget(measure = MeasureTile(ref = ElementRef(element = id)), forms = listOf(form), label = "Load"),
        Element(id = id, value_ = Value(fraction = Fraction(label = TextValue(text = "${(fill * 100).toInt()}%"), fill = fill))),
    )

    val weather = Weather(place = "Kazan", hours = listOf(WeatherHour(at = now.toWire(), temp_c = 7f, condition = WeatherCondition.entries[1])))
    val views = listOf(
        measured("figure", Form.FORM_FIGURE, figureFill),
        measured("ring", Form.FORM_RING, 0.4f),
        view(Widget(battery = BatteryTile())),
        view(Widget(computer = ComputerTile())),
        view(Widget(media = MediaTile()), Element(id = MEDIA_ELEMENT, media = Media(title = "Track", artist = "Artist"))),
        view(Widget(game = GameTile()), Element(id = GAME_ELEMENT, game = Game(name = "Chess"))),
        view(Widget(weather = WeatherTile()), Element(id = WEATHER_ELEMENT, weather = weather)),
        view(Widget(chess = ChessTile()), Element(id = CHESS_ELEMENT, chess = Chess(rating = 1200))),
        view(Widget(clock = ClockTile()), Element(id = TIME_ZONE_ELEMENT)),
        view(Widget(photos = PhotosTile())),
        view(Widget(image = ImageTile())),
        view(Widget(text = TextTile(text = "Status", subtext = "until six"))),
        view(Widget(air = AirTile()), Element(id = AIR_ELEMENT, air = AirQuality())),
        view(Widget(flight = FlightTile(ref = ElementRef(element = FLIGHT_ELEMENT))), Element(id = FLIGHT_ELEMENT, flight = Flight())),
        view(Widget(season = SeasonTile(SeasonKind.SEASON_KIND_NEW_YEAR, 2027))),
    )
    return views.mapIndexed { index, view ->
        val at = index % SAMPLE_TILES_PER_GRID
        view.copy(widget = view.widget.copy(id = "w$index", place = Place(col = at % 2 * 2, row = at / 2 * 2, cols = 2, rows = 2)))
    }
}
