package app.fresence.ui.editor

import app.fresence.card.tile.AIR_ELEMENT
import app.fresence.card.tile.CHESS_ELEMENT
import app.fresence.card.tile.GAME_ELEMENT
import app.fresence.card.tile.LiveValues
import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.card.tile.TIME_ZONE_ELEMENT
import app.fresence.card.tile.WEATHER_ELEMENT
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.kind
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.PUSHED_PREFIX
import app.fresence.model.PersonCardView
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.model.toInstant
import app.fresence.model.toWire
import app.fresence.ui.onboarding.sample.chess
import app.fresence.ui.onboarding.sample.game
import app.fresence.ui.onboarding.sample.pastNights
import app.fresence.ui.onboarding.sample.ratingHistory
import app.fresence.ui.onboarding.sample.stepsPerHour
import app.fresence.ui.onboarding.sample.track
import fresence.content.v1.AirQuality
import fresence.content.v1.Bytes
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.Element
import fresence.content.v1.Fraction
import fresence.content.v1.GameArt
import fresence.content.v1.Layout
import fresence.content.v1.Sleep
import fresence.content.v1.TextValue
import fresence.content.v1.TimePoint
import fresence.content.v1.Value
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherDay
import fresence.content.v1.WeatherHour
import fresence.content.v1.Widget
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import okio.ByteString
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import app.fresence.card.resources.Res as CardRes
import fresence.content.v1.TimeZone as ZoneBody

internal class SampleElements(val elements: Map<String, Element>, val live: LiveValues = LiveValues(), val pushedFrom: ByteString? = null)

internal class PreviewedCard(val card: PersonCardView, val examples: Set<Widget>)

private val SampleDeviceId = DeviceId(ByteString.EMPTY)
private val SampleValidFor = 1.days
private enum class Preview(val owned: Boolean, val borrows: Boolean) {
    SAMPLE(owned = false, borrows = true),
    OWN_VALUE_ELSE_SAMPLE(owned = false, borrows = true),
    OWN(owned = true, borrows = false),
    OWN_SAMPLE_IN_GALLERY(owned = true, borrows = true),
}

private val WidgetKind.preview: Preview
    get() = when (this) {
        WidgetKind.BATTERY, WidgetKind.COMPUTER, WidgetKind.SCENE -> Preview.OWN_SAMPLE_IN_GALLERY

        WidgetKind.TEXT, WidgetKind.PHOTOS, WidgetKind.CLIPS, WidgetKind.UNKNOWN -> Preview.OWN

        WidgetKind.MEASURE -> Preview.OWN_VALUE_ELSE_SAMPLE

        WidgetKind.MEDIA, WidgetKind.GAME, WidgetKind.WEATHER, WidgetKind.CHESS, WidgetKind.CLOCK,
        WidgetKind.AIR, WidgetKind.FLIGHT, WidgetKind.IMAGE, WidgetKind.SEASON,
        -> Preview.SAMPLE
    }

private const val SAMPLE_GAME = "Mossmail"
private val SampleGameArt = GameArt(
    header_ = CardRes.getUri("drawable/demo_mossmail_header.png"),
    hero = CardRes.getUri("drawable/demo_mossmail_hero.png"),
    logo = CardRes.getUri("drawable/demo_mossmail_logo.png"),
    cover = CardRes.getUri("drawable/demo_mossmail_cover.png"),
)
private val SampleLaterRatings = listOf(
    1254, 1263, 1255, 1264, 1272, 1264, 1258, 1266, 1258, 1266, 1258, 1266, 1259, 1253, 1236, 1215, 1238, 1219, 1202, 1225,
)

internal fun previewCard(layout: Layout, own: OwnReadings, samples: SampleElements, now: Instant): PreviewedCard {
    val resolved = own.resolve(layout, now).let { card ->
        fun List<WidgetView>.unboundBatteries() = map { view ->
            if (view.widget.battery?.devices?.isEmpty() == true) view.copy(state = WidgetState.Absent) else view
        }
        card.copy(row = card.row.unboundBatteries(), detail = card.detail.unboundBatteries())
    }
    val examples = (resolved.row + resolved.detail).filter(samples::fills).map { it.widget }.toSet()
    if (examples.isEmpty()) return PreviewedCard(resolved, examples)
    val unbound = layout.unbound(SampleDeviceId.bytes)
    val sampleCard = Card(devices = listOf(Device(device_id = SampleDeviceId.bytes)), layout = unbound)
    val sampled = resolveCard(sampleCard, setOf(SampleDeviceId), mapOf(SampleDeviceId to samples.coveringIds(unbound, now)), now)
    val filled = resolved.copy(
        row = resolved.row.filledFrom(sampled.row, samples),
        detail = resolved.detail.filledFrom(sampled.detail, samples),
    )
    return PreviewedCard(filled, examples)
}

internal fun Widget.drawsAsOnCard(resolved: WidgetState): Boolean = kind.preview.owned || fallback != null || forms.size > 1 ||
    kind.preview == Preview.OWN_VALUE_ELSE_SAMPLE && measure?.ref?.element in (resolved as? WidgetState.Shown)?.elements.orEmpty()

internal fun previewTile(widget: Widget, samples: SampleElements, now: Instant): WidgetView =
    previewCard(Layout(detail = listOf(widget)), OwnReadings(), samples, now).card.detail.single()

internal fun editorTileView(widget: Widget, samples: SampleElements, now: Instant): WidgetView = previewTile(widget, samples, now)

private fun List<WidgetView>.filledFrom(sampled: List<WidgetView>, samples: SampleElements): List<WidgetView> = zip(sampled) { own, sample ->
    val shown = sample.state as? WidgetState.Shown
    if (!samples.fills(own) || !own.widget.kind.preview.borrows || shown == null || shown.elements.isEmpty()) {
        own
    } else {
        sample.copy(widget = own.widget, state = shown.copy(elements = shown.elements + samples.companions(own.widget.kind)))
    }
}

// A pushed value previews only the tile bound to its own device, which the gallery's empty readings do not list.
private fun SampleElements.fills(own: WidgetView): Boolean {
    if (own.widget.scene != null) return own.state !is WidgetState.Shown
    val bound = own.widget.measure?.ref?.takeIf { it.element.startsWith(PUSHED_PREFIX) && it.device.size != 0 }
        ?: return own.state == WidgetState.Absent
    return bound.device == pushedFrom && own.state !is WidgetState.Shown
}

private fun SampleElements.coveringIds(layout: Layout, now: Instant): Map<ElementId, Element> {
    val measured = (layout.row + layout.detail).mapNotNull { it.measure?.ref?.element?.takeIf(String::isNotEmpty) }
    val placeholders = measured.filter { it !in elements }.associateWith { placeholderElement(it, now) }
    return (elements + placeholders).mapKeys { ElementId(it.key) }
}

private fun SampleElements.companions(kind: WidgetKind): Map<String, ResolvedElement> {
    val extra = when (kind) {
        WidgetKind.GAME, WidgetKind.WEATHER -> listOfNotNull(elements[TIME_ZONE_ELEMENT])
        WidgetKind.CLOCK -> listOfNotNull(elements[WEATHER_ELEMENT]?.let { it.copy(weather = Weather(place = it.weather?.place.orEmpty())) })
        else -> emptyList()
    }
    return extra.associate { it.id to ResolvedElement(SampleDeviceId, it, it.observed_at?.toInstant() ?: Instant.fromEpochSeconds(0), stale = false) }
}

private fun placeholderElement(id: String, now: Instant) = observed(Element(id = id, value_ = fraction("42%", 0.42)), now)

internal fun sampleElements(now: Instant): SampleElements {
    val elements = listOf(
        Element(id = "cpu", value_ = fraction("23%", 0.23)),
        Element(id = "memory", value_ = memory()),
        Element(id = "disk", value_ = fraction("48%", 0.48)),
        Element(id = "uptime", value_ = time(now - 5.hours - 12.minutes)),
        Element(id = "status", value_ = text("writing code")),
        Element(id = "battery", battery = fresence.content.v1.Battery(level = 0.81f, charging = true)),
        Element(id = "steps", value_ = fraction("6240", 0.624, parts = shares(stepsPerHour))),
        Element(id = "sleep", sleep = Sleep(duration = (8.hours + 23.minutes).toWire(), past_minutes = pastNights)),
        Element(id = "app", value_ = text("Telegram")),
        Element(id = "alarm", value_ = time(now + 7.hours)),
        Element(id = TIME_ZONE_ELEMENT, time_zone = ZoneBody(utc_offset_s = TimeZone.currentSystemDefault().offsetAt(now).totalSeconds)),
        Element(id = MEDIA_ELEMENT, media = track(now)),
        Element(id = GAME_ELEMENT, game = game(now, title = SAMPLE_GAME, id = "mossmail", art = SampleGameArt)),
        Element(id = WEATHER_ELEMENT, weather = sampleWeather(now)),
        Element(id = CHESS_ELEMENT, chess = chess(now, ratingHistory + SampleLaterRatings)),
        Element(id = AIR_ELEMENT, air = AirQuality(us_aqi = 42, main_pollutant = "p2", city = "London")),
    )
    return SampleElements(elements.associate { it.id to observed(it, now) })
}

internal fun SampleElements.withElement(element: Element, now: Instant) = SampleElements(elements + (element.id to observed(element, now)), live, pushedFrom)

internal fun SampleElements.withPushed(pushed: Map<String, Value>, device: ByteString?, now: Instant): SampleElements =
    pushed.entries.fold(SampleElements(elements, live, device)) { acc, (name, value) ->
        acc.withElement(Element(id = PUSHED_PREFIX + name, value_ = value), now)
    }

private fun observed(element: Element, now: Instant) = element.copy(observed_at = now.toWire(), valid_for = SampleValidFor.toWire())

private fun text(text: String) = Value(text = TextValue(text = text))

private fun fraction(text: String, fill: Double, parts: List<Double> = emptyList()) =
    Value(fraction = Fraction(label = TextValue(text = text), fill = fill.toFloat(), parts = parts.map(Double::toFloat)))

private fun time(at: Instant) = Value(time = TimePoint(time = at.toWire()))

private fun memory() = Value(
    bytes = Bytes(
        fraction = Fraction(label = TextValue(text = "19.5/32.0 GB"), fill = 0.61f),
        used_bytes = 20_937_965_158,
        total_bytes = 34_359_738_368,
    ),
)

private fun shares(perHour: List<Int>): List<Double> = perHour.sum().let { total -> perHour.map { it / total.toDouble() } }

private fun sampleWeather(now: Instant): Weather {
    val upcoming = listOf(
        WeatherCondition.WEATHER_CONDITION_PARTLY to 12f,
        WeatherCondition.WEATHER_CONDITION_CLOUDS to 11f,
        WeatherCondition.WEATHER_CONDITION_CLOUDS to 10f,
        WeatherCondition.WEATHER_CONDITION_DRIZZLE to 9f,
        WeatherCondition.WEATHER_CONDITION_RAIN to 9f,
        WeatherCondition.WEATHER_CONDITION_RAIN to 8f,
    ).mapIndexed { index, (condition, tempC) -> WeatherHour(at = (now + (index + 1).hours).toWire(), temp_c = tempC, condition = condition) }
    val current = WeatherHour(
        at = now.toWire(),
        temp_c = 12f,
        condition = WeatherCondition.WEATHER_CONDITION_PARTLY,
        wind_kmh = 14,
        wind_dir_deg = 220,
    )
    return Weather(
        place = "London",
        hours = listOf(current) + upcoming,
        days = listOf(WeatherDay(sunrise = (now - 5.hours).toWire(), sunset = (now + 7.hours).toWire())),
    )
}
