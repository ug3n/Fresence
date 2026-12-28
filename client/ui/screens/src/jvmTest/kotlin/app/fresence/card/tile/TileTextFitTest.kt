@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.tile

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.cellSize
import app.fresence.card.geometry.overlaps
import app.fresence.card.geometry.size
import app.fresence.card.geometry.span
import app.fresence.card.media.endedAt
import app.fresence.card.media.fromVideoSite
import app.fresence.card.media.isBareVideo
import app.fresence.card.media.isLive
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.tile.LocalWeatherAwaited
import app.fresence.model.BatteryRow
import app.fresence.model.DeviceId
import app.fresence.model.DeviceLabel
import app.fresence.model.DeviceName
import app.fresence.model.FlightPhase
import app.fresence.model.FlightView
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.holdsDate
import app.fresence.model.toDuration
import app.fresence.model.toInstant
import app.fresence.model.toWire
import app.fresence.protocol.SlotCut
import app.fresence.protocol.SlotRole
import app.fresence.protocol.SlotStyle
import app.fresence.protocol.TileCondition
import app.fresence.protocol.TileRule
import app.fresence.protocol.TileRuleLayout
import app.fresence.protocol.TileRuleSlot
import app.fresence.protocol.TileRules
import app.fresence.protocol.WidgetType
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.ui.editor.preferredSizes
import app.fresence.uikit.LocalZone
import app.fresence.uikit.assertTextsLaidOut
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.flexFamily
import app.fresence.uikit.theme.fresenceTypography
import app.fresence.uikit.time.DayShift
import app.fresence.uikit.time.clockAt
import app.fresence.uikit.time.dayShift
import app.fresence.uikit.time.isNight
import app.fresence.uikit.time.mediaProgress
import fresence.content.v1.Bytes
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.Form
import fresence.content.v1.Fraction
import fresence.content.v1.MeasureTile
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.RecentTrack
import fresence.content.v1.SectionContent
import fresence.content.v1.TextValue
import fresence.content.v1.TileShape
import fresence.content.v1.TimeMode
import fresence.content.v1.TimePoint
import fresence.content.v1.Value
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherHour
import fresence.content.v1.Widget
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import fresence.content.v1.TimeZone as ZoneBody

private val NarrowPhoneCardWidth = 304.dp
private val WidestSingleColumnCardWidth = 671.dp
private const val LARGE_FONT_SCALE = 1.3f
private const val ROWS_PER_COMPOSITION = 100
private val Squeezes = listOf(0.dp, 4.dp, 8.dp)
private val RegistrySizes = (1..GRID_COLUMNS).map { GridSize(it, 1) }
private val DataVariants = listOf("absent" to "empty", "long" to LONG_EDGE, "maximal" to "extreme numbers", "stale" to FILLED_EDGE)
private const val PHONE_DENSITY = 2.75f
private val PhoneCell = cellSize(NarrowPhoneCardWidth)
private val WideCell = cellSize(WidestSingleColumnCardWidth)
private val TypicalPhoneCell = cellSize(328.dp)
private val NarrowPickerCardWidth = 272.dp
private val PickerCell = cellSize(NarrowPickerCardWidth)
private const val EDGE_SLACK_PX = 1f
private const val NO_BREAK_SPACE = ' '
private const val FONT_SIZE_SLACK_SP = 0.01f
private const val NUMERAL_SCALE = 0.72f
private const val NUMERAL_WIDTH = 100f
private const val NUMERAL_WEIGHT = 700
private const val NUMERAL_ROUND = 100f
private const val ANIMATIONS_MS = 2_000L
private val BATTERY_EDGES_TIMEOUT = 5.minutes
private val MATRIX_TIMEOUT = 3.minutes
private const val CASES_PER_COMPOSITION = 1000
private const val FILLED_EDGE = "filled"
private val RemovedSources = setOf("window", "alarm", "meeting", "battery")
private val UnruledEdges = listOf("empty", FILLED_EDGE, "evening, the alarm is tomorrow and the member is past midnight")
private val FormsOnRuleLayout = setOf(Form.FORM_PLAYER, Form.FORM_VINYL)
private const val LONG_EDGE = "long texts and labels"
private const val PASSED_EDGE = "date passed"
private const val ORDINARY_TEXT_LENGTH = 20
private val Russian = Locale.forLanguageTag("ru")

private val Labels = mapOf(
    "cpu" to "Процессор",
    "memory" to "Оперативная память",
    "disk" to "Диск",
    "battery" to "Батарея",
    "window" to "Окно",
    "app" to "Приложение",
    "uptime" to "Аптайм",
    "alarm" to "Будильник",
    "meeting" to "Встреча",
    "status" to "Статус",
)

private val Morning = Instant.parse("2026-09-30T09:00:00Z")
private val Evening = Instant.parse("2026-09-30T20:30:00Z")

private val WeatherCondition.wire: String get() = name.removePrefix("WEATHER_CONDITION_").lowercase()

private fun reading(
    text: String = "",
    fill: Double? = null,
    parts: List<Double>? = null,
    subtext: String = "",
    time: Instant? = null,
    usedBytes: Long? = null,
    totalBytes: Long? = null,
): Value {
    val label = TextValue(text = text, subtext = subtext)
    val fraction = fill?.let { Fraction(label = label, fill = it.toFloat(), parts = parts.orEmpty().map(Double::toFloat)) }
    return when {
        time != null -> Value(time = TimePoint(time = time.toWire()))
        usedBytes != null || totalBytes != null ->
            Value(bytes = Bytes(fraction = fraction ?: Fraction(label = label), used_bytes = usedBytes ?: 0, total_bytes = totalBytes ?: 0))
        fraction != null -> Value(fraction = fraction)
        else -> Value(text = label)
    }
}

private fun sectionOf(
    values: Map<String, Value>? = null,
    media: Media? = null,
    recent: List<RecentTrack>? = null,
    utcOffsetS: Int? = null,
    weather: Weather? = null,
) = SectionContent(
    listOfNotNull(
        utcOffsetS?.let { Element(id = TIME_ZONE_ELEMENT, time_zone = ZoneBody(utc_offset_s = it)) },
        weather?.let { Element(id = WEATHER_ELEMENT, weather = it) },
        (media ?: recent?.takeIf { it.isNotEmpty() }?.let { Media(recent = it) })?.let { Element(id = MEDIA_ELEMENT, media = it) },
    ) + values.orEmpty().map { (id, value) -> Element(id = id, value_ = value) },
)

private fun played(title: String, artist: String, endedAt: Instant) = RecentTrack(title = title, artist = artist, ended_at = endedAt.toWire())

private fun track(
    kind: MediaKind = MediaKind.MEDIA_KIND_UNSPECIFIED,
    playing: Boolean = false,
    title: String = "",
    artist: String = "",
    album: String = "",
    lengthMs: Long? = null,
    positionMs: Long? = null,
    positionAt: Instant? = null,
    recent: List<RecentTrack> = emptyList(),
    url: String = "",
    player: String = "",
) = Media(
    kind = kind,
    playing = playing,
    title = title,
    artist = artist,
    album = album,
    url = url,
    player = player,
    length = lengthMs?.milliseconds?.toWire(),
    position = positionMs?.milliseconds?.toWire(),
    position_at = positionAt?.toWire(),
    recent = recent,
)

private fun hourly(at: Instant, tempC: Double, condition: WeatherCondition) = WeatherHour(at = at.toWire(), temp_c = tempC.toFloat(), condition = condition)

private fun forecast(
    place: String,
    tempC: Double,
    condition: WeatherCondition,
    precipMm: Double,
    windKmh: Double,
    windDirDeg: Double,
    hours: List<WeatherHour> = emptyList(),
    at: Instant = Morning,
) = Weather(
    place = place,
    hours = listOf(
        WeatherHour(
            at = at.toWire(),
            temp_c = tempC.toFloat(),
            condition = condition,
            precip_mm = precipMm.toFloat(),
            wind_kmh = windKmh.roundToInt(),
            wind_dir_deg = windDirDeg.roundToInt(),
        ),
    ) + hours,
)

private val TypicalPlayed = listOf(
    listOf(
        played(title = "Bohemian Rhapsody", artist = "Queen", endedAt = Morning - 20.minutes),
        played(
            title = "Last Tram Aquarium",
            artist = "Glasswing Depot",
            endedAt =
            Morning - 26.minutes,
        ),
        played(title = "Let It Happen", artist = "Tame Impala", endedAt = Morning - 2.hours),
    ),
    listOf(played(title = "Группа крови", artist = "Кино", endedAt = Morning - 45.minutes)),
)

private val TypicalTracks = listOf(
    track(
        kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = "Bohemian Rhapsody", artist = "Queen", album = "A Night at the Opera", lengthMs = 354_000, positionMs = 120_000, positionAt = Morning,
        recent = listOf(
            played(title = "Last Tram Aquarium", artist = "Glasswing Depot", endedAt = Morning - 6.minutes),
            played(
                title = "Let It Happen",
                artist = "Tame Impala",
                endedAt =
                Morning - 14.minutes,
            ),
        ),
    ),
    track(
        kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = "Королева красоты", artist = "Муслим Магомаев", album = "Лучшее", lengthMs = 182_000, positionMs = 60_000, positionAt = Morning,
        recent = listOf(
            played(title = "Группа крови", artist = "Кино", endedAt = Morning - 4.minutes),
            played(
                title = "Пачка сигарет",
                artist = "Кино",
                endedAt =
                Morning - 9.minutes,
            ),
        ),
    ),
    track(
        kind = MediaKind.MEDIA_KIND_VIDEO,
        playing = true,
        title = "Как устроен виджет",
        artist = "Maya Travels",
        lengthMs = 1_104_000,
        positionMs = 374_000,
        positionAt = Morning,
        player = "com.google.android.youtube",
    ),
    track(
        kind = MediaKind.MEDIA_KIND_VIDEO,
        playing = false,
        title = "A weekend in Lisbon",
        artist = "Maya Travels",
        url = "https://www.youtube.com/watch?v=9-2CSJC114k",
        player = "plasma-browser-integration",
    ),
)

private const val LongCity = "Llanfairpwllgwyngyll"
private const val HOUR_S = 3600
private val ClockStretchedSizes = listOf(1 to 2, 3 to 1, 3 to 2, 2 to 3).map { (cols, rows) -> GridSize(cols, rows) }

private fun clockSizes(form: Form): List<GridSize> = (preferredSizes(WidgetKind.CLOCK, form) + ClockStretchedSizes).distinct()

private class ClockEdge(val name: String, val now: Instant, val utcOffsetS: Int?, val city: String? = "Novosibirsk")

private val ClockEdges = listOf(
    ClockEdge("typical", Evening, 4 * HOUR_S),
    ClockEdge("no weather", Evening, 4 * HOUR_S, city = null),
    ClockEdge("long city", Evening, 4 * HOUR_S, city = LongCity),
    ClockEdge("offset +5:30", Evening, 5 * HOUR_S + 30 * 60),
    ClockEdge("offset +14", Evening, 14 * HOUR_S),
    ClockEdge("offset -12", Evening, -12 * HOUR_S),
    ClockEdge("same offset", Evening, 0),
    ClockEdge("midnight", Instant.parse("2026-09-30T00:00:00Z"), 0),
    ClockEdge("23:59", Instant.parse("2026-09-30T23:59:00Z"), 0),
    ClockEdge("06:59", Instant.parse("2026-09-30T06:59:00Z"), 0),
    ClockEdge("07:00", Instant.parse("2026-09-30T07:00:00Z"), 0),
    ClockEdge("22:59", Instant.parse("2026-09-30T22:59:00Z"), 0),
    ClockEdge("23:00", Instant.parse("2026-09-30T23:00:00Z"), 0),
    ClockEdge("day ahead", Instant.parse("2026-09-30T20:30:00Z"), 5 * HOUR_S),
    ClockEdge("day behind", Instant.parse("2026-09-30T02:00:00Z"), -8 * HOUR_S),
)

private class LoadEdge(val name: String, val values: Map<String, Value>, val labels: Map<String, String> = emptyMap())

private const val GIB = 1L shl 30
private const val TIB = 1L shl 40

private fun bytes(used: Long, total: Long) = reading(text = "$used/$total", fill = used.toDouble() / total, usedBytes = used, totalBytes = total)

private val CalmLoad = mapOf(
    "cpu" to reading(text = "2%", fill = 0.02, parts = listOf(0.01, 0.03, 0.0, 0.09, 0.02, 0.01, 0.04, 0.0)),
    "memory" to bytes(10 * GIB, 16 * GIB),
    "disk" to bytes(838 * GIB, 1 * TIB),
)

private val LoadEdges = listOf(
    LoadEdge("calm", CalmLoad),
    LoadEdge(
        "full",
        mapOf(
            "cpu" to reading(text = "100%", fill = 1.0, parts = List(8) { 1.0 }),
            "memory" to bytes(32 * GIB, 32 * GIB),
            "disk" to bytes(1 * TIB, 1 * TIB),
        ),
    ),
    LoadEdge("zero", mapOf("cpu" to reading(text = "0%", fill = 0.0, parts = listOf(0.0)), "memory" to bytes(0, 8 * GIB), "disk" to bytes(0, 256 * GIB))),
    LoadEdge(
        "huge",
        mapOf(
            "cpu" to reading(text = "37%", fill = 0.37, parts = List(128) { it % 10 / 10.0 }),
            "memory" to bytes(1536 * GIB, 2 * TIB),
            "disk" to bytes(999 * TIB, 1000 * TIB),
        ),
    ),
    LoadEdge(
        "fill only",
        mapOf(
            "cpu" to reading(text = "23%", fill = 0.23),
            "memory" to reading(text = "19.5/32.0 GB", fill = 0.61),
            "disk" to reading(text = "48% used, 260.0 GB free", fill = 0.48),
        ),
    ),
    LoadEdge("labeled", CalmLoad, mapOf("cpu" to "CPU", "memory" to "RAM", "disk" to "SSD")),
    LoadEdge("long label", CalmLoad, mapOf("cpu" to "Рабочий ноутбук", "memory" to "Оперативная память", "disk" to "Игровой диск на работе")),
    LoadEdge("empty", emptyMap()),
)

private class MeetingEdge(val name: String, val value: Value?)

private val LongMeetingLabel = "Рабочий созвон с командой разработки"

private val MeetingEdges = listOf(
    MeetingEdge("free", null),
    MeetingEdge("ended", reading(time = Morning - 5.minutes)),
    MeetingEdge("30 s", reading(time = Morning + 30.seconds)),
    MeetingEdge("1 min", reading(time = Morning + 1.minutes)),
    MeetingEdge("40 min", reading(time = Morning + 40.minutes)),
    MeetingEdge("59 min", reading(time = Morning + 59.minutes)),
    MeetingEdge("100 min", reading(time = Morning + 100.minutes)),
    MeetingEdge("2 h", reading(time = Morning + 2.hours)),
    MeetingEdge("23 h", reading(time = Morning + 23.hours)),
    MeetingEdge("30 days", reading(time = Morning + 30.days)),
    MeetingEdge("huge", reading(time = Morning + 4000.days)),
)

private class StepsEdge(val name: String, val value: Value?)

private fun steps(count: Int, hours: Int?) = StepsEdge(
    "$count ${hours?.let { "$it hours" } ?: "no parts"}",
    reading(
        text = count.toString(),
        fill = count / 10_000.0,
        parts = hours?.let { n -> List(n) { if (count == 0) 0.0 else 1.0 / n } },
    ),
)

private val StepsEdges = listOf(
    steps(0, 10),
    steps(40, 1),
    steps(6_240, 18),
    steps(12_480, 24),
    steps(100_000, 12),
    steps(999_999, 24),
    steps(6_240, null),
    StepsEdge("empty", null),
)

private data class LegacyCase(val name: String, val widget: Widget, val state: SectionContent)

internal data class Axes(val fontScale: Float, val cardWidth: Dp) {
    val cell: Dp get() = cellSize(cardWidth)
    val unruledToo: Boolean get() = fontScale == 1f && cardWidth == NarrowPhoneCardWidth
}

private fun Widget.valueIn(state: SectionContent): Value? = source?.let { id -> state.elements.firstOrNull { it.id == id }?.value_ }

private fun SectionContent.body(id: String): Element? = elements.firstOrNull { it.id == id }

private val SectionContent.chess get() = body(CHESS_ELEMENT)?.chess

private val SectionContent.weather get() = body(WEATHER_ELEMENT)?.weather

private val SectionContent.media get() = body(MEDIA_ELEMENT)?.media

private val SectionContent.game get() = body(GAME_ELEMENT)?.game

private val SectionContent.values: Map<String, Value> get() = elements.filter { it.value_ != null }.associate { it.id to it.value_!! }

private val Weather.tempC get() = hours.first().temp_c.toDouble()

private val Value.fractionOrNull get() = fraction ?: bytes?.fraction

private val Value.timeOrNull get() = time?.time?.toInstant()

private fun Widget.shownFormFor(value: Value?): Form? {
    val form = shownForm
    val forms = value?.shape()?.forms ?: return form
    return if (form == Form.FORM_TEXT || form in forms) form else forms.first()
}

private val UnitCellSizes = setOf(GridSize(1, 1), GridSize(2, 2))

private fun Widget.legacyTarget(state: SectionContent, now: Instant): Target {
    val form = when (kind) {
        WidgetKind.MEASURE -> shownFormFor(valueIn(state)).let { form ->
            val directed = valueIn(state)?.timeOrNull?.let { app.fresence.uikit.time.direction(timeMode, it, now) } != null
            val unitCell = gridPlace.size in UnitCellSizes && shownShape != TileShape.TILE_SHAPE_ROUNDED
            form.takeUnless { it == Form.FORM_CLOCK && directed && !unitCell }
        }
        WidgetKind.MEDIA -> shownForm
        else -> shownForm
    }
    return Target(form, source, gridPlace.size, shownShape)
}

private fun legacyConditions(widget: Widget, state: SectionContent, now: Instant): Set<TileCondition> {
    val value = widget.valueIn(state)
    val offset = state.body(TIME_ZONE_ELEMENT)?.time_zone?.utc_offset_s
    val media = state.body(MEDIA_ELEMENT)?.media?.takeIf {
        widget.kind == WidgetKind.MEDIA &&
            !(it.kind == MediaKind.MEDIA_KIND_VIDEO && widget.shownForm == Form.FORM_VINYL)
    }
    return TileCondition.entries.filterTo(mutableSetOf()) { condition ->
        when (condition) {
            TileCondition.LABELED -> widget.label.isNotEmpty()
            TileCondition.ICON -> widget.icon.isNotEmpty() || widget.source?.let(::builtinSymbol) != null
            TileCondition.READING -> (
                value != null &&
                    (
                        widget.shownForm != Form.FORM_TIMER ||
                            value.timeOrNull?.let { app.fresence.uikit.time.direction(widget.timeMode, it, now) != null } == true
                        )
                ) ||
                widget.kind == WidgetKind.CHESS && (state.body(CHESS_ELEMENT)?.chess?.rating ?: 0) != 0 ||
                widget.kind == WidgetKind.AIR && state.body(AIR_ELEMENT)?.air != null ||
                widget.kind == WidgetKind.GAME && state.body(GAME_ELEMENT)?.game != null ||
                widget.kind == WidgetKind.WEATHER &&
                state.body(WEATHER_ELEMENT)?.weather?.let { widget.shownForm != Form.FORM_SUN || it.days.firstOrNull()?.sunrise != null } == true
            TileCondition.CHARGING -> !(value?.fractionOrNull?.label?.subtext ?: value?.text?.subtext).isNullOrEmpty()
            TileCondition.PARTS -> !value?.fractionOrNull?.parts.isNullOrEmpty()
            TileCondition.BYTES -> value?.bytes != null && value.bytes!!.total_bytes > 0
            TileCondition.NO_OFFSET -> offset == null
            TileCondition.NIGHT -> offset != null && isNight(clockAt(now, offset))
            TileCondition.OTHER_DAY -> offset != null && dayShift(now, offset, TimeZone.UTC) != DayShift.SAME
            TileCondition.SAME_TIME -> offset == 0
            TileCondition.VIDEO -> media?.fromVideoSite == true
            TileCondition.LIVE -> media?.isLive == true
            TileCondition.BARE_VIDEO -> media?.isBareVideo == true
            TileCondition.TRACKED -> media != null && mediaProgress(media, now) != null
            TileCondition.TIMED -> (media?.length?.toDuration()?.inWholeMilliseconds ?: 0) > 0
            TileCondition.AHEAD -> value?.timeOrNull?.let { it > now } == true ||
                widget.kind == WidgetKind.WEATHER && state.body(WEATHER_ELEMENT)?.weather?.hours?.any { it.at!!.toInstant() > now } == true
            TileCondition.NAMED -> widget.flight?.isNamed() == true
            TileCondition.DATED -> widget.measure?.holdsDate == true
            TileCondition.DIRECTED -> value?.timeOrNull?.let { app.fresence.uikit.time.direction(widget.timeMode, it, now) } != null
        }
    }
}

private fun Widget.caseKey() = "${kind.name.lowercase()}/${source ?: "-"}/${forms.firstOrNull()?.wire ?: if (flight?.isNamed() == true) "named" else "-"}"

internal class Partition(private val index: Int, private val of: Int) {
    fun <T> of(items: List<T>): List<T> = items.filterIndexed { at, _ -> at % of == index }

    companion object {
        val Whole = Partition(0, 1)
    }
}

internal data class Case(val name: String, val widget: Widget, val edge: Edge, val rule: TileRule?) {
    val conditions: Set<TileCondition> = legacyConditions(widget, edge.state, edge.now)
    val layout: TileRuleLayout? = rule?.layoutFor(widget.legacyTarget(edge.state, edge.now), conditions)
}

private data class Found(val node: SemanticsNode, val slot: String?)

private fun walk(node: SemanticsNode, slot: String?, out: MutableList<Found>) {
    node.children.forEach { child ->
        if (child.config.getOrNull(SemanticsProperties.HideFromAccessibility) != null) return@forEach
        val own = child.config.getOrNull(TileSlot) ?: slot
        out += Found(child, own)
        walk(child, own, out)
    }
}

@OptIn(ExperimentalTestApi::class)
class TileTextFitTest {
    @Test
    fun clockFitsEveryLayoutOnEdgeDataInRussian() = assertClockEdgesFit(Locale.forLanguageTag("ru"))

    @Test
    fun clockFitsEveryLayoutOnEdgeDataInEnglish() = assertClockEdgesFit(Locale.ENGLISH)

    private fun assertClockEdgesFit(locale: Locale) {
        withLocale(locale) {
            val cases = ClockEdges.flatMap { edge ->
                formsFor(WidgetKind.CLOCK).flatMap { form -> clockSizes(form).map { form to it } }.flatMap { (form, size) ->
                    shapesFor(size).map { shape ->
                        val widget = tile(WidgetKind.CLOCK, at(size), form = form, shape = shape)
                        val state =
                            sectionOf(
                                utcOffsetS = edge.utcOffsetS,
                                weather = edge.city?.let {
                                    forecast(
                                        place = it,
                                        tempC = 12.0,
                                        condition = WeatherCondition.WEATHER_CONDITION_CLEAR,
                                        precipMm = 0.0,
                                        windKmh = 0.0,
                                        windDirDeg = 0.0,
                                    )
                                },
                            )
                        Triple("clock ${form.wire} ${size.cols}x${size.rows} ${shape.wire} ${edge.name}", edge.now, stateView(widget, state))
                    }
                }
            }
            fitSweep(
                "TileTextFitClock${locale.language}",
                locale,
                cases.map {
                    it.first
                }.toSet(),
                "clock texts do not fit",
                ignore = { it.startsWith(LongCity) },
            ) { collector ->
                var problems = emptyList<String>()
                runComposeUiTest {
                    mainClock.autoAdvance = false
                    setContent {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            cases.forEachIndexed { index, (name, now, view) ->
                                Sheet(now) {
                                    if (index == 0) collector.numerals = flexFamily(NUMERAL_WIDTH, NUMERAL_WEIGHT, NUMERAL_ROUND)
                                    val size = Modifier.size(span(view.widget.cols, PhoneCell), span(view.widget.rows, PhoneCell))
                                    WidgetTile(view, null, null, dimmed = false, Modifier.testTag(name).then(size))
                                }
                            }
                        }
                    }
                    mainClock.advanceTimeBy(ANIMATIONS_MS)
                    problems = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult))
                        .fetchSemanticsNodes(atLeastOneRootRequired = false)
                        .mapNotNull { problem(it, emptySet(), LongCity) }
                    collectFits(collector, "", cases.map { it.first }, ::textCut)
                }
                problems
            }
        }
    }

    @Test
    fun chessRatingFitsEveryLayoutOnEdgeDataInRussian() = assertChessEdgesFit(Russian)

    @Test
    fun chessRatingFitsEveryLayoutOnEdgeDataInEnglish() = assertChessEdgesFit(Locale.ENGLISH)

    private fun assertChessEdgesFit(locale: Locale) {
        val previous = Locale.getDefault()
        Locale.setDefault(locale)
        try {
            val rule = TileRules.first { it.type == WidgetType.CHESS }
            val edges = TileCases.ruleEdges.getValue(WidgetKind.CHESS)
            val cases = edges.flatMap { edge ->
                preferredSizes(WidgetKind.CHESS, Form.FORM_RATING).map { size ->
                    Case("chess ${size.wire} ${edge.name}", tile(WidgetKind.CHESS, at(size), form = Form.FORM_RATING), edge, rule)
                }
            }
            val problems = mutableListOf<String>()
            runComposeUiTest {
                mainClock.autoAdvance = false
                var batch by mutableStateOf(emptyList<Case>())
                var scale by mutableFloatStateOf(1f)
                setContent {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        batch.forEach { case ->
                            key(case.name) {
                                Sheet(case.edge.now, Density(PHONE_DENSITY, scale)) {
                                    val size = Modifier.requiredSize(span(case.widget.cols, PhoneCell), span(case.widget.rows, PhoneCell))
                                    WidgetTile(stateView(case.widget, case.edge), null, null, dimmed = false, Modifier.testTag(case.name).then(size))
                                }
                            }
                        }
                    }
                }
                listOf(1f, LARGE_FONT_SCALE).forEach { fontScale ->
                    scale = fontScale
                    cases.chunked(CASES_PER_COMPOSITION).forEach { chunk ->
                        batch = chunk
                        mainClock.advanceTimeBy(ANIMATIONS_MS)
                        val roots = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag), useUnmergedTree = true).fetchSemanticsNodes()
                        chunk.forEach { case ->
                            val root = roots.single { it.config[SemanticsProperties.TestTag] == case.name }
                            val found = mutableListOf<Found>().also { walk(root, null, it) }
                            val slots = found.mapNotNull { it.node.config.getOrNull(TileSlot) }.toSet()
                            val texts = found.filter { it.node.text != null && it.slot != null }.associate { it.slot!! to it.node.text }
                            val where = "${case.name} x$fontScale"
                            fun expect(ok: Boolean, what: String) {
                                if (!ok) problems += "$where: $what"
                            }
                            found.mapNotNull { it.node.text?.let { text -> it.node to text } }.forEach { (node, text) ->
                                expect(node.config.getOrNull(TextCut) == null, "\"$text\" is cut")
                                expect(root.box.inflate(EDGE_SLACK_PX).contains(node.box), "\"$text\" sticks out of the tile")
                            }
                            val state = case.edge.state.chess
                            val rating = state?.rating?.takeIf { it != 0 }
                            val history = state?.history?.size ?: 0
                            val large = case.widget.cols * case.widget.rows >= 4
                            expect(rating == null || texts["rating"] == rating.toString(), "rating shows ${texts["rating"]}, expected $rating")
                            expect(rating != null || "rating" !in slots, "a rating is drawn without one")
                            expect(rating != null || state == null || "piece" in slots, "the lone king is missing")
                            expect(state != null || "missing" in slots || "piece" !in slots, "a king is drawn without data")
                            expect(
                                !(large && rating != null && (history > 1)) || "pawns" in slots && "piece" !in slots,
                                "pawns are missing or a king stands next to them",
                            )
                            expect(
                                !(large && rating != null && history <= 1) || "pawns" !in slots && "piece" in slots,
                                "no history leaves pawns or loses the king",
                            )
                            expect("mode" !in slots && "delta" !in slots, "the mode or delta label is back")
                        }
                    }
                }
            }
            if (problems.isNotEmpty()) fail("${problems.size} chess rating problems ($locale):\n" + problems.joinToString("\n"))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun aWeatherTileStillAwaitingItsReadingFitsEverySize() = withLocale(Russian) {
        val views = listOf(Form.FORM_TEMP, Form.FORM_SKY).flatMap { form ->
            preferredSizes(WidgetKind.WEATHER, form, null).flatMap { size ->
                (shapesFor(size) + TileShape.TILE_SHAPE_CIRCLE).distinct().map { shape ->
                    val widget = tile(WidgetKind.WEATHER, at(size), form = form, shape = shape)
                    "awaiting ${form.wire} ${size.wire} ${shape.wire}" to stateView(widget, sectionOf())
                }
            }
        }
        runComposeUiTest {
            var scale by mutableFloatStateOf(1f)
            setContent {
                Sheet(Morning, Density(PHONE_DENSITY, scale)) {
                    CompositionLocalProvider(LocalWeatherAwaited provides rememberUpdatedState(true)) {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            views.forEach { (name, view) ->
                                val cell = cellSize(NarrowPhoneCardWidth)
                                val size = Modifier.requiredSize(span(view.widget.cols, cell), span(view.widget.rows, cell))
                                WidgetTile(view, null, null, dimmed = false, Modifier.testTag(name).then(size))
                            }
                        }
                    }
                }
            }
            listOf(1f, LARGE_FONT_SCALE).forEach { fontScale ->
                scale = fontScale
                waitForIdle()
                val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
                assertEquals(views.size, texts.size, "x$fontScale: a tile without its text")
                val roots = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag), useUnmergedTree = true).fetchSemanticsNodes()
                val cut = roots.filter { root -> mutableListOf<Found>().also { walk(root, null, it) }.any { it.node.config.getOrNull(TextCut) != null } }
                assertEquals(emptyList(), cut.map { it.config[SemanticsProperties.TestTag] }, "x$fontScale: cut")
                assertEquals(setOf("Узнаем погоду", "Погода"), texts.map { it.text }.toSet())
            }
        }
    }

    @Test
    fun tempWindowKeepsWideTemperaturesAndLongPlacesReadable() {
        val edges = TileCases.ruleEdges.getValue(WidgetKind.WEATHER).filter { edge ->
            edge.state.weather?.tempC in listOf(-12.0, -40.0, 104.0)
        }
        assertEquals(setOf(-12.0, -40.0, 104.0), edges.map { it.state.weather!!.tempC }.toSet())
        val cases = preferredSizes(WidgetKind.WEATHER, Form.FORM_TEMP, null).flatMap { size ->
            (shapesFor(size) + TileShape.TILE_SHAPE_CIRCLE).distinct().flatMap { shape ->
                edges.map { edge ->
                    val widget = tile(WidgetKind.WEATHER, at(size), form = Form.FORM_TEMP, shape = shape)
                    Case("temp ${size.wire} ${shape.wire} ${edge.name}", widget, edge, null)
                }
            }
        }
        val passes = listOf(NarrowPhoneCardWidth, WidestSingleColumnCardWidth).flatMap { width -> listOf(1f, LARGE_FONT_SCALE).map { scale -> scale to width } }
        fun prefix(scale: Float, width: Dp) = "$scale/$width "
        val byName = cases.associateBy { it.name }
        fun tempProblems(tiles: List<TileFact>) = tiles.flatMap { tile ->
            val case = byName.getValue(tile.name.substringAfter(' '))
            val expected = "${case.edge.state.weather!!.tempC.roundToInt()}°"
            val inside = tile.box.inflate(EDGE_SLACK_PX)
            val numbers = tile.texts.filter { it.slot == "temp" && it.text == expected }
            listOfNotNull(
                "${tile.name}: no temp slot".takeIf { "temp" !in tile.shown },
                "${tile.name}: no $expected in ${tile.texts.filter { it.slot == "temp" }.map { it.text }}".takeIf { "temp" in tile.shown && numbers.size != 1 },
                "${tile.name}: condition word remains".takeIf { case.widget.cols == 2 && case.widget.rows == 2 && "word" in tile.shown },
                "${tile.name}: forecast remains".takeIf { case.widget.cols == 4 && case.widget.rows == 2 && "hours" in tile.shown },
            ) + tile.texts.flatMap { text ->
                listOfNotNull(
                    "${tile.name}: ${text.text} is cut".takeIf { text.cutTag },
                    "${tile.name}: ${text.text} outside tile".takeIf { !inside.contains(text.box) },
                )
            }
        }
        fitSweep(
            "TileTextFitTemp",
            Locale.ENGLISH,
            passes.flatMap { (scale, width) -> cases.map { prefix(scale, width) + it.name } }.toSet(),
            "temperature texts do not fit",
            scaleOf = { it.substringBefore('/').toFloat() },
            plain = ::tempProblems,
        ) { collector ->
            runComposeUiTest {
                mainClock.autoAdvance = false
                var batch by mutableStateOf(emptyList<Case>())
                var axes by mutableStateOf(Axes(1f, NarrowPhoneCardWidth))
                setContent {
                    Sheet(Morning, Density(PHONE_DENSITY, axes.fontScale)) {
                        collector.numerals = flexFamily(NUMERAL_WIDTH, NUMERAL_WEIGHT, NUMERAL_ROUND)
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            batch.forEach { case ->
                                key(case.name) {
                                    TileTime(case.edge.now) {
                                        WidgetTile(
                                            stateView(case.widget, case.edge),
                                            null,
                                            null,
                                            dimmed = false,
                                            Modifier.testTag(case.name).requiredSize(span(case.widget.cols, axes.cell), span(case.widget.rows, axes.cell)),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                passes.forEach { (scale, width) ->
                    axes = Axes(scale, width)
                    cases.chunked(50).forEach { chunk ->
                        batch = chunk
                        mainClock.advanceTimeBy(ANIMATIONS_MS)
                        val tiles = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag), useUnmergedTree = true).fetchSemanticsNodes()
                        chunk.forEach { case ->
                            val root = tiles.single { it.config[SemanticsProperties.TestTag] == case.name }
                            fun visible(node: SemanticsNode): List<SemanticsNode> =
                                if (node.config.getOrNull(SemanticsProperties.HideFromAccessibility) != null) {
                                    emptyList()
                                } else {
                                    listOf(node) + node.children.flatMap(::visible)
                                }
                            val nodes = visible(root)
                            val expected = "${case.edge.state.weather!!.tempC.roundToInt()}°"
                            val value = assertNotNull(nodes.singleOrNull { it.config.getOrNull(TileSlot) == "temp" }, "${case.name} $axes: no temp slot")
                            val number =
                                assertNotNull(
                                    visible(value).singleOrNull {
                                        it.text == expected
                                    },
                                    "${case.name} $axes: no $expected in ${visible(value).map { it.text }}",
                                )
                            assertNull(number.config.getOrNull(TextCut), "${case.name} $axes: $expected is cut")
                            assertTrue(root.box.inflate(EDGE_SLACK_PX).contains(number.box), "${case.name} $axes: number outside tile")
                            nodes.filter { it.text != null }.forEach { node ->
                                assertNull(node.config.getOrNull(TextCut), "${case.name} $axes: ${node.text} is cut")
                                assertTrue(root.box.inflate(EDGE_SLACK_PX).contains(node.box), "${case.name} $axes: text outside tile")
                            }
                            if (case.widget.cols == 2 && case.widget.rows == 2) {
                                assertTrue(nodes.none { it.config.getOrNull(TileSlot) == "word" }, "${case.name}: condition word remains")
                            }
                            if (case.widget.cols == 4 && case.widget.rows == 2) {
                                assertTrue(nodes.none { it.config.getOrNull(TileSlot) == "hours" }, "${case.name}: forecast remains")
                            }
                        }
                        collectTiles(collector, prefix(scale, width), chunk.map { it.name })
                    }
                }
            }
            emptyList()
        }
    }

    @Test
    fun weatherCaptionsFitEverySizeInRussian() = assertWeatherCaptionsFit(Russian, rain = "Дождь", sleet = "Мокрый снег", freezing = "Ледяной дождь")

    @Test
    fun weatherCaptionsFitEverySizeInEnglish() = assertWeatherCaptionsFit(Locale.ENGLISH, rain = "Rain", sleet = "Sleet", freezing = "Freezing rain")

    private fun assertWeatherCaptionsFit(locale: Locale, rain: String, sleet: String, freezing: String) = withLocale(locale) {
        val captions = mapOf(
            WeatherCondition.WEATHER_CONDITION_RAIN to rain,
            WeatherCondition.WEATHER_CONDITION_SLEET to sleet,
            WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN to freezing,
        )
        fun weather(condition: WeatherCondition, falling: Boolean): Weather {
            val now = if (falling) condition else WeatherCondition.WEATHER_CONDITION_CLEAR
            val later = if (falling) WeatherCondition.WEATHER_CONDITION_CLEAR else condition
            return forecast(
                place = "Oslo",
                tempC = -2.0,
                condition = now,
                precipMm = 1.0,
                windKmh = 8.0,
                windDirDeg = 90.0,
                hours = listOf(hourly(at = Morning + 2.hours, tempC = -2.0, condition = later)),
            )
        }
        val cases = listOf(Form.FORM_SKY, Form.FORM_TEMP).flatMap { form ->
            preferredSizes(WidgetKind.WEATHER, form, null).flatMap { size ->
                shapesFor(size).flatMap { shape ->
                    captions.keys.flatMap { condition ->
                        listOf(true, false).map { falling ->
                            val edge =
                                Edge(
                                    "${condition.wire} ${if (falling) "falling" else "arriving"}",
                                    Morning,
                                    state = sectionOf(utcOffsetS = 0, weather = weather(condition, falling)),
                                )
                            Case(
                                "weather ${form.wire} ${size.wire} ${shape.wire} ${edge.name}",
                                tile(WidgetKind.WEATHER, at(size), form = form, shape = shape),
                                edge,
                                null,
                            )
                        }
                    }
                }
            }
        }
        val passes = listOf(NarrowPhoneCardWidth, WidestSingleColumnCardWidth).flatMap { width -> listOf(1f, LARGE_FONT_SCALE).map { scale -> scale to width } }
        fun prefix(scale: Float, width: Dp) = "$scale/$width "
        val conditions = cases.associate {
            it.name to
                it.edge.state.weather!!.let { weather ->
                    val current = weather.hours.first().condition
                    weather.hours.getOrNull(1)?.condition?.takeIf { current == WeatherCondition.WEATHER_CONDITION_CLEAR } ?: current
                }
        }
        fun captionProblems(tiles: List<TileFact>): List<String> {
            val shownTexts = tiles.associate { tile -> tile.name to tile.texts.map { it.text.replace(NO_BREAK_SPACE, ' ') } }
            val textProblems = tiles.flatMap { tile ->
                tile.texts.flatMap { text ->
                    listOfNotNull(
                        "${tile.name}: \"${text.text}\" is cut".takeIf { text.cutTag },
                        "${tile.name}: \"${text.text}\" sticks out of the tile".takeIf { !tile.box.inflate(EDGE_SLACK_PX).contains(text.box) },
                    )
                }
            }
            val captionProblems = passes.flatMap { (scale, width) ->
                val pass = prefix(scale, width)
                cases.flatMap { case ->
                    val condition = conditions.getValue(case.name)
                    val texts = shownTexts[pass + case.name] ?: return@flatMap listOf("$pass${case.name}: no facts")
                    val asRain = shownTexts.getValue(pass + case.name.replace(condition.wire, WeatherCondition.WEATHER_CONDITION_RAIN.wire))
                    val caption = captions.getValue(condition)
                    listOfNotNull(
                        "$pass${case.name}: \"$caption\" is missing, the tile shows $texts".takeIf {
                            asRain.any { rain in it } && texts.none { caption in it }
                        },
                        "$pass${case.name}: still reads \"$rain\": $texts".takeIf {
                            condition != WeatherCondition.WEATHER_CONDITION_RAIN &&
                                texts.any { rain in it.split(' ', '\n') }
                        },
                    )
                }
            }
            return textProblems + captionProblems
        }
        fitSweep(
            "TileTextFitWeather${locale.language}",
            locale,
            passes.flatMap { (scale, width) -> cases.map { prefix(scale, width) + it.name } }.toSet(),
            "weather caption problems",
            scaleOf = { it.substringBefore('/').toFloat() },
            plain = ::captionProblems,
        ) { collector ->
            val problems = mutableListOf<String>()
            runComposeUiTest {
                mainClock.autoAdvance = false
                var batch by mutableStateOf(emptyList<Case>())
                var axes by mutableStateOf(Axes(1f, NarrowPhoneCardWidth))
                setContent {
                    Sheet(Morning, Density(PHONE_DENSITY, axes.fontScale)) {
                        collector.numerals = flexFamily(NUMERAL_WIDTH, NUMERAL_WEIGHT, NUMERAL_ROUND)
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            batch.forEach { case ->
                                key(case.name) {
                                    TileTime(case.edge.now) {
                                        WidgetTile(
                                            stateView(case.widget, case.edge.state, case.edge.now),
                                            null,
                                            null,
                                            dimmed = false,
                                            Modifier.testTag(case.name).requiredSize(span(case.widget.cols, axes.cell), span(case.widget.rows, axes.cell)),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                passes.forEach { (scale, width) ->
                    axes = Axes(scale, width)
                    val shownTexts = mutableMapOf<String, List<String>>()
                    cases.chunked(CASES_PER_COMPOSITION).forEach { chunk ->
                        batch = chunk
                        mainClock.advanceTimeBy(ANIMATIONS_MS)
                        val tiles = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag), useUnmergedTree = true).fetchSemanticsNodes()
                        chunk.forEach { case ->
                            val root = tiles.single { it.config[SemanticsProperties.TestTag] == case.name }
                            val found = mutableListOf<Found>().also { walk(root, null, it) }
                            val where = "${case.name} $axes"
                            found.map { it.node }.filter { it.text != null }.forEach { node ->
                                if (node.config.getOrNull(TextCut) != null) problems += "$where: \"${node.text}\" is cut"
                                if (!root.box.inflate(EDGE_SLACK_PX).contains(node.box)) problems += "$where: \"${node.text}\" sticks out of the tile"
                            }
                            shownTexts[case.name] = found.mapNotNull { it.node.text?.replace(NO_BREAK_SPACE, ' ') }
                        }
                        collectTiles(collector, prefix(scale, width), chunk.map { it.name })
                    }
                    cases.forEach { case ->
                        val condition = conditions.getValue(case.name)
                        val texts = shownTexts.getValue(case.name)
                        val asRain = shownTexts.getValue(case.name.replace(condition.wire, WeatherCondition.WEATHER_CONDITION_RAIN.wire))
                        val caption = captions.getValue(condition)
                        val where = "${case.name} ${Axes(scale, width)}"
                        if (asRain.any { rain in it } && texts.none { caption in it }) problems += "$where: \"$caption\" is missing, the tile shows $texts"
                        if (condition != WeatherCondition.WEATHER_CONDITION_RAIN &&
                            texts.any { rain in it.split(' ', '\n') }
                        ) {
                            problems += "$where: still reads \"$rain\": $texts"
                        }
                    }
                }
            }
            problems.distinct()
        }
    }

    @Test
    fun airAndFlightFitEverySizeInRussian() = assertLiveTilesFit(Russian)

    @Test
    fun airAndFlightFitEverySizeInEnglish() = assertLiveTilesFit(Locale.ENGLISH)

    private fun assertLiveTilesFit(locale: Locale) = withLocale(locale) {
        val now = Instant.parse("2026-11-10T12:00:00Z")
        val cases = liveTileCases(now)
        val scales = listOf(1f, LARGE_FONT_SCALE)
        val names = scales.flatMap { scale -> cases.map { "${it.name} x$scale" } }
        fitSweep(
            "TileTextFitLive${locale.language}",
            locale,
            names.toSet(),
            "air and flight texts do not fit",
            scaleOf = { it.substringAfterLast(" x").toFloat() },
            ignore = { it in UserFlightTexts },
        ) { collector ->
            var problems = emptyList<String>()
            runComposeUiTest {
                mainClock.autoAdvance = false
                setContent {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        scales.forEach { scale ->
                            Sheet(now, Density(PHONE_DENSITY, scale)) {
                                collector.numerals = flexFamily(NUMERAL_WIDTH, NUMERAL_WEIGHT, NUMERAL_ROUND)
                                cases.forEach { case ->
                                    val place = case.view.widget.place!!
                                    val size = Modifier.size(span(place.cols, PhoneCell), span(place.rows, PhoneCell))
                                    WidgetTile(
                                        case.view,
                                        null,
                                        null,
                                        dimmed = false,
                                        Modifier.testTag("${case.name} x$scale").then(size),
                                        liveValues = case.live,
                                    )
                                }
                            }
                        }
                    }
                }
                mainClock.advanceTimeBy(ANIMATIONS_MS)
                problems = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult))
                    .fetchSemanticsNodes(atLeastOneRootRequired = false)
                    .mapNotNull { problem(it, UserFlightTexts, null) }
                collectFits(collector, "", names, ::textCut)
            }
            problems
        }
    }

    @Test
    fun loadRingsFitEveryLayoutOnEdgeDataInRussian() = assertLoadEdgesFit(Locale.forLanguageTag("ru"))

    @Test
    fun loadRingsFitEveryLayoutOnEdgeDataInEnglish() = assertLoadEdgesFit(Locale.ENGLISH)

    private fun assertLoadEdgesFit(locale: Locale) {
        withLocale(locale) {
            val cases = LoadEdges.flatMap { edge ->
                LoadSources.flatMap { source ->
                    preferredSizes(WidgetKind.MEASURE, Form.FORM_RING, source).flatMap { size ->
                        shapesFor(size).map { shape ->
                            val widget =
                                tile(WidgetKind.MEASURE, at(size), form = Form.FORM_RING, source = source, shape = shape, label = edge.labels[source].orEmpty())
                            LegacyCase("$source ${size.cols}x${size.rows} ${shape.wire} ${edge.name}", widget, sectionOf(values = edge.values))
                        }
                    }
                }
            }
            val userTexts = LoadEdges.flatMap { it.labels.values + it.values.values.mapNotNull { value -> value.text?.text } }.toSet()
            legacySweep("TileTextFitLoad${locale.language}", locale, cases, "load texts do not fit", ignore = {
                it in userTexts
            }, cut = ::textCut) { problem(it, userTexts, null) }
        }
    }

    @Test
    fun batteryFitsEveryDeviceLayoutOnEdgeDataInRussian() = assertBatteryEdgesFit(Locale.forLanguageTag("ru"))

    @Test
    fun batteryFitsEveryDeviceLayoutOnEdgeDataInEnglish() = assertBatteryEdgesFit(Locale.ENGLISH)

    private fun assertBatteryEdgesFit(locale: Locale) {
        withLocale(locale) {
            val cases = TileCases.ruleEdges.getValue(WidgetKind.BATTERY).flatMap { edge ->
                (1..4).flatMap { count ->
                    preferredSizes(WidgetKind.BATTERY, null, deviceCount = count).map { size ->
                        val devices = List(count) { "battery-$it".encodeUtf8() }
                        val widget = tile(WidgetKind.BATTERY, at(size)).copy(battery = fresence.content.v1.BatteryTile(devices = devices))
                        val reading = edge.state.values["battery"]?.fractionOrNull
                        val element = reading?.let {
                            Element(
                                id = "battery",
                                battery = fresence.content.v1.Battery(level = it.fill, charging = !it.label?.subtext.isNullOrEmpty()),
                            )
                        }
                        val rows = devices.mapIndexed { index, device ->
                            val kind = listOf(
                                DeviceKind.DEVICE_KIND_PHONE,
                                DeviceKind.DEVICE_KIND_LAPTOP,
                                DeviceKind.DEVICE_KIND_TABLET,
                                DeviceKind.DEVICE_KIND_PHONE,
                            )[index]
                            BatteryRow(
                                DeviceLabel(DeviceId(device), kind, DeviceName(edge.labels["device"] ?: "Device $index")),
                                element?.let { resolved(it, edge.now - 3.hours, stale = edge.name == "offline").copy(device = DeviceId(device)) },
                            )
                        }
                        val view = WidgetView(widget, WidgetState.Shown(emptyMap(), edge.now - 3.hours, false), null, rows)
                        Triple("battery $count ${size.wire} ${edge.name}", edge.now, view)
                    }
                }
            }
            val passes = listOf(1f, LARGE_FONT_SCALE).flatMap { scale -> listOf(PhoneCell, cellSize(WidestSingleColumnCardWidth)).map { scale to it } }
            val views = cases.associate { (name, _, view) -> name to view }
            val layouts = views.mapValues { (_, view) ->
                val target = Target(null, null, GridSize(view.widget.cols, view.widget.rows), view.widget.shownShape)
                assertNotNull(TileRules.first { it.type == WidgetType.BATTERY }.layoutFor(target, emptySet())).slots.associateBy { it.id }
            }
            fun batteryProblems(tiles: List<TileFact>) = tiles.flatMap { tile ->
                val name = tile.name.substringAfter(' ')
                val slots = layouts.getValue(name)
                val missing = listOf("first", "second", "third", "fourth").take(views.getValue(name).batteries.size).flatMap { row ->
                    listOf("${row}_device", "${row}_value").filter { it !in tile.shown }.map { "${tile.name}: slot $it is missing" }
                }
                missing + tile.texts.mapNotNull { text ->
                    val slot = slots[text.slot]
                    val issue = when {
                        slot == null -> "text has no declared slot: ${text.text}"
                        !tile.bounds.inflate(EDGE_SLACK_PX).contains(text.bounds) -> "${slot.id} sticks out of the tile"
                        slot.cut != SlotCut.ELLIPSIS && (text.cutTag || text.measure?.fits == false) -> "${slot.id} is cut: ${text.text}"
                        else -> null
                    }
                    issue?.let { "${tile.name}: $it" }
                }
            }
            fitSweep(
                "TileTextFitBattery${locale.language}",
                locale,
                passes.flatMap { (scale, width) -> cases.map { "$scale/$width ${it.first}" } }.toSet(),
                "battery texts do not fit",
                scaleOf = { it.substringBefore('/').toFloat() },
                plain = ::batteryProblems,
            ) { collector ->
                val problems = mutableListOf<String>()
                runComposeUiTest(testTimeout = BATTERY_EDGES_TIMEOUT) {
                    mainClock.autoAdvance = false
                    var batch by mutableStateOf(emptyList<Triple<String, Instant, WidgetView>>())
                    var fontScale by mutableFloatStateOf(1f)
                    var cell by mutableStateOf(PhoneCell)
                    setContent {
                        Sheet(Morning, Density(PHONE_DENSITY, fontScale)) {
                            collector.numerals = flexFamily(NUMERAL_WIDTH, NUMERAL_WEIGHT, NUMERAL_ROUND)
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                batch.forEach { (name, now, view) ->
                                    TileTime(now) {
                                        WidgetTile(
                                            view,
                                            null,
                                            null,
                                            dimmed = false,
                                            Modifier.testTag(name).requiredSize(span(view.widget.cols, cell), span(view.widget.rows, cell)),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    passes.forEach { (scale, width) ->
                        fontScale = scale
                        cell = width
                        cases.chunked(1).forEach { chunk ->
                            batch = chunk
                            mainClock.advanceTimeBy(ANIMATIONS_MS)
                            val count = chunk.single().third.batteries.size
                            val slots = layouts.getValue(chunk.single().first)
                            onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag), useUnmergedTree = true)
                                .fetchSemanticsNodes(atLeastOneRootRequired = false)
                                .filter { it.config[SemanticsProperties.TestTag] == chunk.single().first }
                                .forEach { tile ->
                                    val found = mutableListOf<Found>().also { walk(tile, null, it) }
                                    val shown = found.mapNotNull { it.slot }.toSet()
                                    listOf("first", "second", "third", "fourth").take(count).forEach { row ->
                                        listOf("${row}_device", "${row}_value").filter { it !in shown }.forEach {
                                            problems += "$scale/$width ${chunk.single().first}: slot $it is missing"
                                        }
                                    }
                                    found.filter { it.node.text != null }.forEach { text ->
                                        val node = text.node
                                        val slot = slots[text.slot]
                                        val issue = when {
                                            slot == null -> "text has no declared slot: ${node.text}"
                                            !tile.boundsInRoot.inflate(EDGE_SLACK_PX).contains(node.boundsInRoot) -> "${slot.id} sticks out of the tile"
                                            slot.cut != SlotCut.ELLIPSIS && (node.config.getOrNull(TextCut) != null || node.textLayout()?.fits() == false) ->
                                                "${slot.id} is cut: ${node.text}"
                                            else -> null
                                        }
                                        if (issue != null) problems += "$scale/$width ${chunk.single().first}: $issue"
                                    }
                                }
                            collectTiles(collector, "$scale/$width ", listOf(chunk.single().first))
                        }
                    }
                }
                problems
            }
        }
    }

    @Test
    fun stepsFitEveryLayoutOnEdgeDataInRussian() = assertStepsEdgesFit(Locale.forLanguageTag("ru"))

    @Test
    fun stepsFitEveryLayoutOnEdgeDataInEnglish() = assertStepsEdgesFit(Locale.ENGLISH)

    private fun assertStepsEdgesFit(locale: Locale) {
        withLocale(locale) {
            val cases = StepsEdges.flatMap { edge ->
                preferredSizes(WidgetKind.MEASURE, Form.FORM_RING, "steps").flatMap { size ->
                    shapesFor(size).flatMap { shape ->
                        listOf(null, Labels["status"]).map { label ->
                            val widget = tile(WidgetKind.MEASURE, at(size), form = Form.FORM_RING, source = "steps", shape = shape, label = label.orEmpty())
                            LegacyCase(
                                "steps ${size.cols}x${size.rows} ${shape.wire} ${label ?: "-"} ${edge.name}",
                                widget,
                                sectionOf(
                                    values = edge.value?.let {
                                        mapOf("steps" to it)
                                    },
                                ),
                            )
                        }
                    }
                }
            }
            legacySweep("TileTextFitSteps${locale.language}", locale, cases, "steps texts do not fit", composed = ::overflowOrOutside)
        }
    }

    @Test
    fun ringAndDialLabelsAndValuesAreNotCutInRussian() = assertRingEdgesFit(Russian)

    @Test
    fun ringAndDialLabelsAndValuesAreNotCutInEnglish() = assertRingEdgesFit(Locale.ENGLISH)

    private fun assertRingEdgesFit(locale: Locale) {
        withLocale(locale) {
            val values = listOf(
                "23%" to reading(text = "23%", fill = 0.23),
                "full" to reading(text = "100%", fill = 1.0),
                "long" to reading(text = "1536.0/2048.0 GB", fill = 0.75),
                "missing" to null,
            )
            val labels = listOf("", "Громкость", "Внешний диск с фотографиями")
            val cases = listOf(Form.FORM_RING, Form.FORM_DIAL).flatMap { form ->
                preferredSizes(WidgetKind.MEASURE, form, "volume").flatMap { size ->
                    shapesFor(size).flatMap { shape ->
                        values.flatMap { (name, value) ->
                            labels.flatMap { label ->
                                listOf("", builtinSymbol("cpu").orEmpty()).map { icon ->
                                    val widget = tile(WidgetKind.MEASURE, at(size), form = form, source = "volume", shape = shape, label = label, icon = icon)
                                    LegacyCase(
                                        "${form.wire} ${size.wire} ${shape.wire} $name \"$label\" ${icon.ifEmpty {
                                            "-"
                                        }}",
                                        widget,
                                        sectionOf(values = value?.let { mapOf("volume" to it) }),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            legacySweep("TileTextFitRing${locale.language}", locale, cases, "ring texts are cut", FontAndWidthPasses, composed = ::overflowOrOutside)
        }
    }

    @Test
    fun figureAndStorageLabelsAndValuesAreNotCutInRussian() = assertFigureEdgesFit(Russian)

    @Test
    fun figureAndStorageLabelsAndValuesAreNotCutInEnglish() = assertFigureEdgesFit(Locale.ENGLISH)

    private fun assertFigureEdgesFit(locale: Locale) {
        withLocale(locale) {
            val labels = listOf("", "RAM", "Внешний диск с фотографиями")
            val cases = LoadEdges.filter { it.labels.isEmpty() }.flatMap { edge ->
                LoadSources.flatMap { source ->
                    preferredSizes(WidgetKind.MEASURE, Form.FORM_FIGURE, source).flatMap { size ->
                        shapesFor(size).flatMap { shape ->
                            labels.flatMap { label ->
                                listOf("", builtinSymbol("cpu").orEmpty()).map { icon ->
                                    val widget =
                                        tile(WidgetKind.MEASURE, at(size), form = Form.FORM_FIGURE, source = source, shape = shape, label = label, icon = icon)
                                    LegacyCase(
                                        "$source ${size.wire} ${shape.wire} ${edge.name} \"$label\" ${icon.ifEmpty {
                                            "-"
                                        }}",
                                        widget,
                                        sectionOf(values = edge.values),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            legacySweep(
                "TileTextFitFigure${locale.language}",
                locale,
                cases,
                "figure and storage texts are cut",
                FontAndWidthPasses,
                composed = ::overflowOrOutside,
            )
        }
    }

    private fun overflowOrOutside(node: SemanticsNode) = overflow(node) ?: problem(node, emptySet(), null)

    private fun legacySweep(
        goldenName: String,
        locale: Locale,
        cases: List<LegacyCase>,
        what: String,
        passes: List<Pair<Float, Dp>> = listOf(1f to PhoneCell),
        ignore: (String) -> Boolean = { false },
        cut: (SemanticsNode) -> Boolean = { overflow(it) != null },
        composed: (SemanticsNode) -> String?,
    ) = fitSweep(
        goldenName,
        locale,
        passes.flatMap { (scale, width) -> cases.map { "$scale/$width ${it.name}" } }.toSet(),
        what,
        scaleOf = { it.substringBefore('/').toFloat() },
        ignore = ignore,
    ) { collector ->
        val problems = mutableListOf<String>()
        runComposeUiTest {
            mainClock.autoAdvance = false
            var fontScale by mutableFloatStateOf(1f)
            var cell by mutableStateOf(PhoneCell)
            setContent {
                Sheet(Morning, Density(PHONE_DENSITY, fontScale)) {
                    collector.numerals = flexFamily(NUMERAL_WIDTH, NUMERAL_WEIGHT, NUMERAL_ROUND)
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        cases.forEach { case ->
                            val size = Modifier.requiredSize(span(case.widget.cols, cell), span(case.widget.rows, cell))
                            WidgetTile(stateView(case.widget, case.state), null, null, dimmed = false, Modifier.testTag(case.name).then(size))
                        }
                    }
                }
            }
            passes.forEach { (scale, width) ->
                fontScale = scale
                cell = width
                mainClock.advanceTimeBy(ANIMATIONS_MS)
                problems += onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult))
                    .fetchSemanticsNodes(atLeastOneRootRequired = false)
                    .filter { !it.boundsInRoot.isEmpty }
                    .mapNotNull { node -> composed(node)?.let { "$scale/$width $it" } }
                collectFits(collector, "$scale/$width ", cases.map { it.name }, cut)
            }
        }
        problems
    }

    @Test
    fun stepsCountGroupsThousandsByLocale() {
        val previous = Locale.getDefault()
        try {
            mapOf(Locale.forLanguageTag("ru") to "6\u00a0240", Locale.ENGLISH to "6,240").forEach { (locale, wanted) ->
                Locale.setDefault(locale)
                runComposeUiTest {
                    val widget = tile(WidgetKind.MEASURE, Place(col = 0, row = 0, cols = 2, rows = 2), form = Form.FORM_RING, source = "steps")
                    setContent {
                        Sheet(Morning) {
                            WidgetTile(
                                stateView(widget, sectionOf(values = mapOf("steps" to reading(text = "6240", fill = 0.624)))),
                                null,
                                null,
                                dimmed = false,
                                Modifier.size(span(2, PhoneCell), span(2, PhoneCell)),
                            )
                        }
                    }
                    onNode(hasText(wanted)).assertExists()
                }
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun sleepShowsTheNightAndItsMoodInRussian() = assertSleepTexts(Russian, "8 ч 23 м", "Норма", "Недосып", "4 ч 50 м", "Сон")

    @Test
    fun sleepShowsTheNightAndItsMoodInEnglish() = assertSleepTexts(Locale.ENGLISH, "8 h 23 m", "Enough sleep", "Short night", "4 h 50 m", "Sleep")

    private fun assertSleepTexts(locale: Locale, over: String, overMood: String, shortMood: String, short: String, missing: String) {
        val previous = Locale.getDefault()
        Locale.setDefault(locale)
        try {
            val widget = tile(WidgetKind.MEASURE, Place(col = 0, row = 0, cols = 4, rows = 1), form = Form.FORM_RING, source = SLEEP_SOURCE)
            fun shown(value: Value?, vararg texts: String) = runComposeUiTest {
                setContent {
                    Sheet(Morning) {
                        WidgetTile(
                            stateView(
                                widget,
                                sectionOf(
                                    values = value?.let {
                                        mapOf(SLEEP_SOURCE to it)
                                    },
                                ),
                            ),
                            null,
                            null,
                            dimmed = false,
                            Modifier.size(span(4, PhoneCell), span(1, PhoneCell)),
                        )
                    }
                }
                texts.forEach { onNode(hasText(it)).assertExists() }
            }
            shown(reading(text = "503", fill = 1.0), over, overMood)
            shown(reading(text = "290", fill = 0.604), short, shortMood)
            shown(null, missing)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun sleepTextThatIsNotMinutesIsShownWithoutAGauge() = runComposeUiTest {
        val widget = tile(WidgetKind.MEASURE, Place(col = 0, row = 0, cols = 2, rows = 2), form = Form.FORM_RING, source = SLEEP_SOURCE)
        setContent {
            Sheet(Morning) {
                WidgetTile(
                    stateView(widget, sectionOf(values = mapOf(SLEEP_SOURCE to reading(text = "n/a")))),
                    null,
                    null,
                    dimmed = false,
                    Modifier.size(span(2, PhoneCell), span(2, PhoneCell)),
                )
            }
        }
        onNode(hasText("n/a")).assertExists()
        onAllNodes(SemanticsMatcher("has a ring, gauge or bars") { it.config.getOrNull(TileSlot) in setOf("ring", "gauge", "nights") }).assertCountEquals(0)
    }

    @Test
    fun chipOneByOneKeepsThePercentSignOfAFullReading() {
        val state = sectionOf(values = mapOf("cpu" to reading(text = "100%", fill = 1.0)))
        val missing = shapesFor(GridSize(1, 1)).flatMap { shape ->
            val widget = tile(WidgetKind.MEASURE, Place(col = 0, row = 0, cols = 1, rows = 1), form = Form.FORM_CHIP, source = "cpu", shape = shape)
            listOf(1f, LARGE_FONT_SCALE).flatMap { fontScale ->
                listOf(PhoneCell, WideCell).mapNotNull { cell ->
                    var shown = emptyList<String>()
                    runComposeUiTest {
                        setContent {
                            Sheet(Morning, Density(PHONE_DENSITY, fontScale)) {
                                WidgetTile(stateView(widget, state), null, null, dimmed = false, Modifier.size(cell, cell))
                            }
                        }
                        shown =
                            onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().map {
                                it.config[SemanticsProperties.Text].joinToString("")
                            }
                    }
                    val known = shape.wire == "cookie" && fontScale == LARGE_FONT_SCALE && cell == PhoneCell
                    "${shape.wire} x$fontScale $cell: $shown".takeIf { "100%" !in shown && !known }
                }
            }
        }
        if (missing.isNotEmpty()) fail("1x1 chip lost the percent sign:\n" + missing.joinToString("\n"))
    }

    @Test
    fun unlabeledTwoByOneChipShowsItsSourceNameWholeWithLargeFont() {
        val values = mapOf(
            "cpu" to reading(text = "23%", fill = 0.23),
            "memory" to reading(text = "61%", fill = 0.61),
            "disk" to reading(text = "48%", fill = 0.48),
            "battery" to reading(text = "81%", fill = 0.81),
        )
        val cases = values.map { (source, value) ->
            val widget = tile(WidgetKind.MEASURE, Place(col = 0, row = 0, cols = 2, rows = 1), form = Form.FORM_CHIP, source = source)
            LegacyCase("chip 2x1 $source", widget, sectionOf(values = mapOf(source to value)))
        }
        assertNothingCut("unlabeled 2x1 chip", cases)
    }

    @Test
    fun batteryLabelOnRoundFormsIsWholeWithLargeFont() {
        val value = reading(text = "81%", fill = 0.81, subtext = "charging")
        val cases = listOf(Form.FORM_RING, Form.FORM_DIAL, Form.FORM_CHIP, Form.FORM_FIGURE, Form.FORM_NUMBER).flatMap { form ->
            preferredSizes(WidgetKind.MEASURE, form, BATTERY_SOURCE).flatMap { size ->
                shapesFor(size).flatMap { shape ->
                    listOf("Батарея", "Аккумулятор", "Battery").map { label ->
                        val widget = tile(WidgetKind.MEASURE, at(size), form = form, source = BATTERY_SOURCE, shape = shape, label = label)
                        LegacyCase("${form.wire} ${size.wire} ${shape.wire} \"$label\"", widget, sectionOf(values = mapOf(BATTERY_SOURCE to value)))
                    }
                }
            }
        }
        assertNothingCut("battery label", cases)
    }

    @Test
    fun longLabelOnATextTileTurnsIntoTheSourceNameOrIconInsteadOfAnEllipsis() {
        val value = reading(text = "Готово")
        val cases = preferredSizes(WidgetKind.MEASURE, Form.FORM_TEXT, "app").flatMap { size ->
            shapesFor(size).flatMap { shape ->
                listOf("", builtinSymbol("app").orEmpty()).map { icon ->
                    val widget =
                        tile(
                            WidgetKind.MEASURE,
                            at(size),
                            form = Form.FORM_TEXT,
                            source = "app",
                            shape = shape,
                            label = "Приложение, которое сейчас открыто на ноутбуке",
                            icon = icon,
                        )
                    LegacyCase("text ${size.wire} ${shape.wire} ${icon.ifEmpty { "-" }}", widget, sectionOf(values = mapOf("app" to value)))
                }
            }
        }
        assertNothingCut("text tile", cases)
    }

    @Test
    fun longLabelOnClockTimerAndNumberFormsTurnsIntoTheIconOrDropsInsteadOfAnEllipsis() {
        val passed = reading(time = Morning - 3.hours)
        val values = mapOf(
            Form.FORM_CLOCK to ("meeting" to passed),
            Form.FORM_TIMER to ("meeting" to passed),
            Form.FORM_NUMBER to ("cpu" to reading(text = "23%", fill = 0.23)),
        )
        val cases = values.flatMap { (form, reading) ->
            val (source, value) = reading
            preferredSizes(WidgetKind.MEASURE, form, source).flatMap { size ->
                shapesFor(size).flatMap { shape ->
                    listOf("", "event").map { icon ->
                        val widget = tile(
                            WidgetKind.MEASURE,
                            at(size),
                            form = form,
                            source = source,
                            shape = shape,
                            icon = icon,
                            timeMode = TimeMode.TIME_MODE_UNTIL,
                            label = "Встреча с командой по планированию квартала",
                        )
                        LegacyCase("${form.wire} ${size.wire} ${shape.wire} ${icon.ifEmpty { "-" }}", widget, sectionOf(values = mapOf(source to value)))
                    }
                }
            }
        }
        assertNothingCut("clock, timer and number", cases)
    }

    private fun assertNothingCut(what: String, cases: List<LegacyCase>) {
        val problems = mutableListOf<String>()
        runComposeUiTest {
            mainClock.autoAdvance = false
            var cell by mutableStateOf(PhoneCell)
            setContent {
                Sheet(Morning, Density(PHONE_DENSITY, LARGE_FONT_SCALE)) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        cases.forEach { case ->
                            val size = Modifier.requiredSize(span(case.widget.cols, cell), span(case.widget.rows, cell))
                            WidgetTile(stateView(case.widget, case.state), null, null, dimmed = false, Modifier.testTag(case.name).then(size))
                        }
                    }
                }
            }
            listOf(PhoneCell, WideCell).forEach { width ->
                cell = width
                mainClock.advanceTimeBy(ANIMATIONS_MS)
                problems += onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult))
                    .fetchSemanticsNodes(atLeastOneRootRequired = false)
                    .mapNotNull { node -> (overflow(node) ?: problem(node, emptySet(), null))?.let { "$width $it" } }
            }
        }
        if (problems.isNotEmpty()) fail("${problems.size} $what texts are cut at font scale $LARGE_FONT_SCALE:\n" + problems.joinToString("\n"))
    }

    private fun flightSlots(
        view: FlightView,
        config: fresence.content.v1.FlightTile,
        size: GridSize,
        now: Instant = FlightNow,
        cell: Dp = WideCell,
        fontScale: Float = 1f,
        locale: Locale = Locale.ENGLISH,
    ): Map<String, String> {
        val previous = Locale.getDefault()
        Locale.setDefault(locale)
        try {
            var slots = emptyMap<String, String>()
            runComposeUiTest {
                val widget = Widget(flight = config, place = fresence.content.v1.Place(cols = size.cols, rows = size.rows))
                setContent {
                    Sheet(now, Density(PHONE_DENSITY, fontScale)) {
                        WidgetTile(
                            WidgetView(widget, WidgetState.Absent, null),
                            null,
                            null,
                            dimmed = false,
                            Modifier.size(span(size.cols, cell), span(size.rows, cell)),
                            liveValues = LiveValues(flights = mapOf("flight" to view)),
                        )
                    }
                }
                waitForIdle()
                slots = onAllNodes(SemanticsMatcher.keyIsDefined(TileSlot), useUnmergedTree = true).fetchSemanticsNodes()
                    .filter { node -> generateSequence(node) { it.parent }.none { it.config.getOrNull(SemanticsProperties.HideFromAccessibility) != null } }
                    .associate { node ->
                        val texts = mutableListOf<String>()
                        fun collect(at: SemanticsNode) {
                            at.config.getOrNull(SemanticsProperties.Text)?.let { texts += it.joinToString("") }
                            at.children.forEach(::collect)
                        }
                        collect(node)
                        node.config[TileSlot] to texts.joinToString("|")
                    }
            }
            return slots
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun flightBoardingPassSeparatesThePhaseLabelFromTheHeroAndTheArrivalClock() {
        fun square(view: FlightView, config: fresence.content.v1.FlightTile = SampleFlightTomorrow) = flightSlots(view, config, GridSize(2, 2))
        val air = square(FlightView(FlightPhase.InAir, 65.minutes, FlightNow, 0.55f))
        assertEquals("Lands in", air["label"])
        assertEquals("1 h 05 min", air["hero"])
        assertEquals("Arrives 13:05", air["time"])
        assertNull(air["headline"])
        val longHaul = square(FlightView(FlightPhase.InAir, 12.hours + 55.minutes, FlightNow, 0.12f))
        assertEquals("12 h 55 min", longHaul["hero"])
        val late = square(FlightView(FlightPhase.InAir, 65.minutes, FlightNow - 20.minutes, 0.55f))
        assertEquals("45 min", late["hero"])
        assertEquals("Arrives 12:45", late["time"])
        val noEstimate = square(FlightView(FlightPhase.InAir, null, FlightNow, 0.5f))
        assertEquals("In the air", noEstimate["hero"])
        assertNull(noEstimate["time"])
        val scheduled = square(FlightView(FlightPhase.Scheduled, null, null, 0f))
        assertEquals("Departs in", scheduled["label"])
        assertEquals("1 day", scheduled["hero"])
        assertEquals("Wed, 11\u00A0Nov", scheduled["time"])
        val noDate = square(FlightView(FlightPhase.Scheduled, null, null, 0f), SampleFlightTomorrow.copy(date = null))
        assertEquals("Departure", noDate["label"])
        assertEquals("Scheduled", noDate["hero"])
        val landing = square(FlightView(FlightPhase.Landing, 5.minutes, FlightNow, 0.95f))
        assertEquals("Lands in", landing["label"])
        assertEquals("5 min", landing["hero"])
        assertEquals("Arrives 12:05", landing["time"])
        val landed = square(FlightView(FlightPhase.Landed, null, FlightNow - 20.minutes, 1f))
        assertEquals("Landed", landed["label"])
        assertEquals("20 min ago", landed["hero"])
        assertNull(landed["time"])
        val lost = square(FlightView(FlightPhase.LostSignal, 40.minutes, FlightNow - 3.hours, 0.5f))
        assertEquals("Signal lost", lost["label"])
        assertEquals("3 h ago", lost["hero"])
        assertNull(lost["time"])
    }

    @Test
    fun flightBoardingPassDropsDetailBeforeCuttingTheFlightNumberOnALargeFontPhone() {
        val slots = flightSlots(
            FlightView(FlightPhase.InAir, 65.minutes, FlightNow, 0.55f),
            SampleFlightTomorrow.copy(flight_number = "SU1234/AFL1234X".repeat(8)),
            GridSize(2, 2),
            cell = PhoneCell,
            fontScale = LARGE_FONT_SCALE,
        )
        assertNull(slots["number"])
        assertNull(slots["time"])
        assertEquals("Lands in", slots["label"])
        assertEquals("1 h 05 min", slots["hero"])
        assertTrue(setOf("origin", "destination", "perforation", "bar").all { it in slots })
    }

    @Test
    fun flightBoardingPassUsesRussianDayPlurals() {
        listOf(1 to "1 день", 2 to "2 дня", 5 to "5 дней", 21 to "21 день").forEach { (days, expected) ->
            val slots = flightSlots(
                FlightView(FlightPhase.Scheduled, null, null, 0f),
                SampleFlightTomorrow,
                GridSize(2, 2),
                now = FlightNow - (days - 1).days,
                locale = Russian,
            )
            assertEquals("Вылет через", slots["label"])
            assertEquals(expected, slots["hero"])
        }
    }

    @Test
    fun flightShowsOneRouteLineInsteadOfCodesOnlyWhenAnAirportNameIsLongerThanFourLetters() {
        val view = FlightView(FlightPhase.InAir, 65.minutes, FlightNow, 0.55f)
        listOf(GridSize(2, 1), GridSize(2, 2), GridSize(4, 1)).forEach { size ->
            val codes = flightSlots(view, SampleFlightTomorrow.copy(origin = "SVO", destination = "ABCD"), size)
            assertEquals(setOf("origin", "destination"), codes.keys.intersect(setOf("origin", "destination", "route")), "4 letters at ${size.wire}")
            val named = flightSlots(view, SampleFlightTomorrow.copy(origin = "SVO", destination = "ABCDE"), size)
            assertEquals(setOf("route"), named.keys.intersect(setOf("origin", "destination", "route")), "5 letters at ${size.wire}")
            assertEquals("SVO → ABCDE", named["route"])
        }
    }

    @Test
    fun typicalTracksFitWithoutCutsOrScrollingInRussian() = assertTypicalTracksFit("TileTextFitTypicalru", Locale.forLanguageTag("ru"), PhoneCell, ::overflow)

    @Test
    fun typicalTracksFitWithoutCutsOrScrollingInEnglish() = assertTypicalTracksFit("TileTextFitTypicalen", Locale.ENGLISH, PhoneCell, ::overflow)

    @Test
    fun typicalTracksAreNotClippedInThePackPickerOnANarrowPhone() =
        assertTypicalTracksFit("TileTextFitTypicalPickerru", Locale.forLanguageTag("ru"), PickerCell, ::clipped)

    private fun assertTypicalTracksFit(goldenName: String, locale: Locale, cell: Dp, verdict: (SemanticsNode) -> String?) {
        withLocale(locale) {
            val cases = formsFor(WidgetKind.MEDIA).flatMap { form ->
                preferredSizes(WidgetKind.MEDIA, form).flatMap { size ->
                    shapesFor(size).map { tile(WidgetKind.MEDIA, at(size), form = form, shape = it) }.filter { it.shownShape == it.shape }.flatMap { widget ->
                        val shape = widget.shownShape
                        TypicalTracks.map { track ->
                            LegacyCase("media/${form.wire} ${size.cols}x${size.rows} ${shape.wire} ${track.title}", widget, sectionOf(media = track))
                        } + TypicalPlayed.map { played ->
                            LegacyCase(
                                "media/${form.wire} ${size.cols}x${size.rows} ${shape.wire} played ${played.first().title}",
                                widget,
                                sectionOf(recent = played),
                            )
                        }
                    }
                }
            }
            val names = cases.map { it.name }
            fitSweep(goldenName, locale, names.toSet(), "typical texts are cut or scroll (cell $cell)") { collector ->
                var problems = emptyList<String>()
                runComposeUiTest {
                    mainClock.autoAdvance = false
                    setContent {
                        Sheet(Morning) {
                            collector.numerals = flexFamily(NUMERAL_WIDTH, NUMERAL_WEIGHT, NUMERAL_ROUND)
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                cases.forEach { case ->
                                    val size = Modifier.size(span(case.widget.cols, cell), span(case.widget.rows, cell))
                                    WidgetTile(stateView(case.widget, case.state), null, null, dimmed = false, Modifier.testTag(case.name).then(size))
                                }
                            }
                        }
                    }
                    mainClock.advanceTimeBy(ANIMATIONS_MS)
                    problems = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult))
                        .fetchSemanticsNodes(atLeastOneRootRequired = false)
                        .filter { !it.boundsInRoot.isEmpty }
                        .mapNotNull { verdict(it) ?: problem(it, emptySet(), null) }
                    collectFits(collector, "", names) { verdict(it) != null }
                }
                problems
            }
        }
    }

    private fun overflow(node: SemanticsNode): String? = textProblem(node) { layout ->
        when {
            node.config.getOrNull(
                TextCut,
            ) != null || layout.multiParagraph.didExceedMaxLines || (0 until layout.lineCount).any(layout::isLineEllipsized) -> "cut"
            layout.size.width > node.layoutInfo.width + EDGE_SLACK_PX -> "too wide"
            else -> tooTall(node, layout)
        }
    }

    private fun clipped(node: SemanticsNode): String? = textProblem(node) { tooTall(node, it) }

    private fun tooTall(node: SemanticsNode, layout: TextLayoutResult): String? =
        "too tall".takeIf { layout.multiParagraph.height > node.layoutInfo.height + EDGE_SLACK_PX }

    private fun textProblem(node: SemanticsNode, problem: (TextLayoutResult) -> String?): String? {
        val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") ?: return null
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val found = layouts.firstOrNull()?.let(problem) ?: return null
        val tile = generateSequence(node) { it.parent }.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) != null } ?: return null
        return "${tile.config[SemanticsProperties.TestTag]}: \"$text\" $found"
    }

    @Test
    fun smallPhotoAndClipTilesShowTimeLeft() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
        try {
            smallTilesShowTimeLeft()
        } finally {
            Locale.setDefault(previous)
        }
    }

    private fun smallTilesShowTimeLeft() = runComposeUiTest {
        val place = Place(col = 0, row = 0, cols = 1, rows = 1)
        val widget = tile(WidgetKind.PHOTOS, place)
        val photo = shown(widget, elements { photo(photoOf("p", Morning + 5.hours)) })
        val clip = shown(widget, elements { clip(clipOf("c", Morning + 3.hours)) })
        setContent {
            Sheet(Morning) {
                Column {
                    WidgetTile(photo, "photo.jpg", null, dimmed = false, Modifier.size(PhoneCell, PhoneCell))
                    WidgetTile(clip, null, "clip.mp4", dimmed = false, Modifier.size(PhoneCell, PhoneCell))
                }
            }
        }
        onNode(hasContentDescription("5 h left")).assertExists()
        onNode(hasContentDescription("3 h left")).assertExists()
    }

    @Test
    fun tallCountdownShowsItsWholeLabel() = runComposeUiTest {
        val label = "До конца отпуска"
        val widget =
            tile(
                WidgetKind.MEASURE,
                Place(col = 0, row = 0, cols = 1, rows = 2),
                form = Form.FORM_CLOCK,
                source = "vacation",
                timeMode = TimeMode.TIME_MODE_UNTIL,
                label = label,
            )
        mainClock.autoAdvance = false
        setContent {
            Sheet(Morning) {
                WidgetTile(
                    stateView(widget, sectionOf(values = mapOf("vacation" to reading(time = Morning + 4.days)))),
                    null,
                    null,
                    dimmed = false,
                    Modifier.size(span(1, TypicalPhoneCell), span(2, TypicalPhoneCell)),
                )
            }
        }
        mainClock.advanceTimeBy(ANIMATIONS_MS)
        val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes()
            .map { "${it.config[SemanticsProperties.Text].joinToString("")} cut=${it.config.getOrNull(TextCut) != null}" }
        assertTrue("$label cut=false" in texts, texts.toString())
    }

    @Test
    fun tallCountdownWithIconKeepsItsLongLabel() = runComposeUiTest {
        val label = "До конца конца света"
        val widget =
            tile(
                WidgetKind.MEASURE,
                Place(col = 0, row = 0, cols = 1, rows = 2),
                form = Form.FORM_CLOCK,
                source = "vacation",
                timeMode = TimeMode.TIME_MODE_UNTIL,
                label = label,
                icon = "monitor_heart",
            )
        mainClock.autoAdvance = false
        setContent {
            Sheet(Morning) {
                WidgetTile(
                    stateView(widget, sectionOf(values = mapOf("vacation" to reading(time = Morning + 4.days)))),
                    null,
                    null,
                    dimmed = false,
                    Modifier.size(span(1, PhoneCell), span(2, PhoneCell)),
                )
            }
        }
        mainClock.advanceTimeBy(ANIMATIONS_MS)
        val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes()
            .map { "${it.config[SemanticsProperties.Text].joinToString("")} cut=${it.config.getOrNull(TextCut) != null}" }
        assertTrue("$label cut=false" in texts, texts.toString())
    }

    @Test
    fun shapedTileWrapsALongSentenceInsteadOfCuttingIt() = runComposeUiTest {
        val text = "◑ Порог долгого нажатия поднят до полсекунды"
        val widget =
            tile(WidgetKind.MEASURE, Place(col = 0, row = 0, cols = 2, rows = 2), form = Form.FORM_TEXT, source = "status", shape = TileShape.TILE_SHAPE_COOKIE)
        setContent {
            Sheet(Morning) {
                WidgetTile(
                    stateView(widget, sectionOf(values = mapOf("status" to reading(text = text)))),
                    null,
                    null,
                    dimmed = false,
                    Modifier.size(span(2, PhoneCell), span(2, PhoneCell)),
                )
            }
        }
        val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes()
            .map { "${it.config[SemanticsProperties.Text].joinToString("")} cut=${it.config.getOrNull(TextCut) != null}" }
        assertTrue("$text cut=false" in texts, texts.toString())
    }

    @Test
    fun aLongLabelOnATimerClockOrDateTileShowsTheIconInsteadOfAnEllipsis() {
        val previous = Locale.getDefault()
        Locale.setDefault(Russian)
        try {
            val longest = TileCases.ruleEdges.getValue(WidgetKind.MEASURE).first { it.name == "date, long label" }
            val own = Instant.parse("2026-10-12T13:10:00Z")
            val problems = mutableListOf<String>()
            runComposeUiTest {
                mainClock.autoAdvance = false
                var shown by mutableStateOf<LabelCase?>(null)
                setContent {
                    shown?.let { case ->
                        TileTime(
                            longest.now,
                            LocalDensity provides Density(PHONE_DENSITY, case.fontScale),
                            LocalZone provides TimeZone.UTC,
                            LocalTileMotion provides false,
                        ) {
                            val scheme = fallbackColorScheme(dark = true)
                            MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                                CompositionLocalProvider(LocalContentColor provides scheme.onSurface) {
                                    WidgetTile(
                                        case.view,
                                        null,
                                        null,
                                        dimmed = false,
                                        Modifier.testTag("tile").requiredSize(span(case.widget.cols, PhoneCell), span(case.widget.rows, PhoneCell)),
                                    )
                                }
                            }
                        }
                    }
                }
                val sizes =
                    listOf(
                        Place(col = 0, row = 0, cols = 2, rows = 1),
                        Place(col = 0, row = 0, cols = 2, rows = 2),
                        Place(col = 0, row = 0, cols = 4, rows = 1),
                    )
                val labels = listOf("До конца испытательного срока", "День рождения бабушки")
                val builds = buildList<(Place, String, String) -> Pair<Widget, SectionContent>> {
                    add { place, label, icon ->
                        tile(
                            WidgetKind.MEASURE,
                            place,
                            form = Form.FORM_TIMER,
                            label = label,
                            icon = icon,
                        ).copy(measure = MeasureTile(at = own.toWire())) to
                            sectionOf()
                    }
                    add { place, label, icon ->
                        tile(
                            WidgetKind.MEASURE,
                            place,
                            form = Form.FORM_TIMER,
                            source = "meeting",
                            label = label,
                            icon = icon,
                            timeMode = TimeMode.TIME_MODE_UNTIL,
                        ) to
                            longest.state
                    }
                    add { place, label, icon ->
                        tile(
                            WidgetKind.MEASURE,
                            place,
                            form = Form.FORM_CLOCK,
                            source = "alarm",
                            label = label,
                            icon = icon,
                            timeMode = TimeMode.TIME_MODE_UNTIL,
                        ) to
                            longest.state
                    }
                    add { place, label, icon -> tile(WidgetKind.CLOCK, place, label = label, icon = icon) to sectionOf(utcOffsetS = 14400) }
                }
                builds.forEachIndexed { build, make ->
                    for (place in sizes) {
                        for (fontScale in listOf(1f, LARGE_FONT_SCALE)) {
                            for (label in labels) {
                                for (icon in listOf("", "flight")) {
                                    val (widget, state) = make(place, label, icon)
                                    shown = LabelCase(widget, stateView(widget, state, longest.now), fontScale)
                                    mainClock.advanceTimeBy(ANIMATIONS_MS)
                                    val tile = onNodeWithTag("tile").fetchSemanticsNode()
                                    val found = mutableListOf<Found>().also { walk(tile, null, it) }
                                    found.filter { it.slot == "label" && it.node.text != null }.forEach { label ->
                                        val layout = label.node.textLayout()
                                        val cut =
                                            label.node.config.getOrNull(TextCut) != null ||
                                                layout != null && (!layout.fits() || (0 until layout.lineCount).any(layout::isLineEllipsized))
                                        if (cut) {
                                            problems +=
                                                "build $build ${place.cols}x${place.rows} x$fontScale icon \"$icon\": \"${label.node.text}\" is cut"
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (problems.isNotEmpty()) fail("${problems.size} long labels end in an ellipsis:\n" + problems.joinToString("\n"))
        } finally {
            Locale.setDefault(previous)
        }
    }

    private class LabelCase(val widget: Widget, val view: WidgetView, val fontScale: Float)

    private fun problem(node: SemanticsNode, userTexts: Set<String>, opponent: String?): String? {
        if (node.config.getOrNull(SemanticsProperties.HideFromAccessibility) != null) return null
        val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") ?: return null
        if (text in userTexts || opponent != null && text.startsWith(opponent)) return null
        val tile = generateSequence(node) { it.parent }.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) != null } ?: return null
        val name = tile.config[SemanticsProperties.TestTag]
        return when {
            node.config.getOrNull(TextCut) != null -> "$name: \"$text\" is cut"
            !tile.boundsInRoot.inflate(EDGE_SLACK_PX).contains(node.boundsInRoot) -> "$name: \"$text\" sticks out of the tile"
            else -> null
        }
    }
}

private val FontAndWidthPasses = listOf(1f, LARGE_FONT_SCALE).flatMap { scale -> listOf(PhoneCell, WideCell).map { scale to it } }

private fun textCut(node: SemanticsNode) = node.config.getOrNull(TextCut) != null

private fun measureFactOf(node: SemanticsNode, layout: TextLayoutResult): MeasureFact {
    val input = layout.layoutInput
    val style = input.style
    return MeasureFact(
        fits = layout.fits(),
        lines = layout.lineCount,
        sizeSp = (node.config.getOrNull(FitFontSize)?.value ?: style.fontSize.value) * (input.density.density / PHONE_DENSITY),
        weight = style.fontWeight?.weight ?: FontWeight.Normal.weight,
        letterSpacing = style.letterSpacing,
        features = style.fontFeatureSettings,
        lineHeight = style.lineHeight,
        align = TextAlign.values().indexOf(style.textAlign),
        maxLines = input.maxLines,
        softWrap = input.softWrap,
        constraints = input.constraints,
        plainText = input.text.spanStyles.isEmpty() && input.text.paragraphStyles.isEmpty(),
        shape = StyleShape.of(style),
        flex = FlexAxes.of(style.fontFamily),
    )
}

private fun SemanticsNode.placedTexts(): List<SemanticsNode> = when {
    !layoutInfo.isPlaced -> emptyList()
    config.isClearingSemantics && listOf(SemanticsProperties.Text, SemanticsProperties.ContentDescription, SemanticsActions.OnClick).none {
        it in config
    } -> listOf(this)
    else -> listOf(this) + children.flatMap { it.placedTexts() }
}

private fun registryFact(name: String, tile: SemanticsNode?, numerals: FontFamily, cutLabels: Set<String>): TileFact {
    if (tile == null) return TileFact(name, Rect.Zero, Rect.Zero, emptySet(), emptyList())
    val texts = tile.placedTexts().distinctBy { it.id }.mapNotNull { node ->
        val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        if (node.boundsInRoot.isEmpty) return@mapNotNull null
        val layout = node.textLayout() ?: return@mapNotNull null
        TextFact(
            slot = null,
            text = text,
            bounds = node.boundsInRoot,
            box = node.box,
            sp = node.config.getOrNull(FitFontSize)?.value ?: layout.layoutInput.style.fontSize.value,
            cutTag = "\"$text\"" in cutLabels,
            numeral = layout.layoutInput.style.fontFamily == numerals,
            measure = measureFactOf(node, layout),
        )
    }
    return TileFact(name, tile.boundsInRoot, tile.box, emptySet(), texts)
}

internal class FitCollector {
    val facts = mutableListOf<TileFact>()
    lateinit var numerals: FontFamily
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.collectFits(into: FitCollector, prefix: String, names: Collection<String>, cut: (SemanticsNode) -> Boolean) {
    val known = names.toSet()
    val tags = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag)).fetchSemanticsNodes(atLeastOneRootRequired = false)
        .filter { it.config[SemanticsProperties.TestTag] in known }
    val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)).fetchSemanticsNodes(atLeastOneRootRequired = false)
        .filter { !it.boundsInRoot.isEmpty }
    val byTile = texts.groupBy { node -> generateSequence(node) { it.parent }.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.TestTag) } }
    tags.forEach { tag ->
        val name = tag.config[SemanticsProperties.TestTag]
        val facts = byTile[name].orEmpty().mapNotNull { node ->
            val layout = node.textLayout() ?: return@mapNotNull null
            TextFact(
                slot = null,
                text = node.config[SemanticsProperties.Text].joinToString(""),
                bounds = node.boundsInRoot,
                box = node.box,
                sp = node.config.getOrNull(FitFontSize)?.value ?: layout.layoutInput.style.fontSize.value,
                cutTag = cut(node),
                numeral = layout.layoutInput.style.fontFamily == into.numerals,
                measure = measureFactOf(node, layout),
            )
        }
        into.facts += TileFact(prefix + name, tag.boundsInRoot, tag.box, emptySet(), facts)
    }
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.collectTiles(into: FitCollector, prefix: String, names: Collection<String>) {
    val known = names.toSet()
    onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag), useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
        .filter { it.config[SemanticsProperties.TestTag] in known }
        .forEach { into.facts += tileFact(prefix + it.config[SemanticsProperties.TestTag], it, into.numerals) }
}

internal fun fitProblems(tile: TileFact, ignore: (String) -> Boolean = { false }): List<String> = tile.texts.filterNot { ignore(it.text) }.flatMap { text ->
    listOfNotNull(
        "\"${text.text}\" is cut".takeIf { text.cutTag },
        "\"${text.text}\" sticks out of the tile".takeIf { !tile.bounds.inflate(EDGE_SLACK_PX).contains(text.bounds) },
    )
}.map { "${tile.name}: $it" }

@OptIn(ExperimentalTestApi::class)
internal fun fitSweep(
    goldenName: String,
    locale: Locale,
    expected: Set<String>,
    what: String,
    scaleOf: (String) -> Float = { 1f },
    ignore: (String) -> Boolean = { false },
    plain: (List<TileFact>) -> List<String> = { tiles -> tiles.flatMap { fitProblems(it, ignore) } },
    compose: (FitCollector) -> List<String>,
) = withLocale(locale) {
    val stored = TileGolden.read(goldenName)
    if (stored?.key == TileGolden.key) {
        check(
            stored.tiles.map {
                it.name
            }.toSet() == expected,
        ) { "the golden of $goldenName holds other tiles than the test: run the test with the golden removed to record it" }
        val remeasured = stored.tiles.map { it.remeasured(Density(PHONE_DENSITY, scaleOf(it.name))) }
        val problems = remeasured.flatMap { it.disagreements() } + plain(remeasured.map { it.tile })
        if (problems.isNotEmpty()) fail("${problems.size} $what ($locale):\n" + problems.joinToString("\n"))
        return@withLocale
    }
    val collector = FitCollector()
    val composed = compose(collector)
    if (composed.isNotEmpty()) fail("${composed.size} $what ($locale):\n" + composed.joinToString("\n"))
    val flagged = plain(collector.facts)
    if (flagged.isNotEmpty()) fail("the plain check flags what the composed one accepts for $goldenName:\n" + flagged.joinToString("\n"))
    when (val verdict = TileGolden.verdict(goldenName, stored?.tiles, collector.facts, TileGolden.recording)) {
        GoldenVerdict.Keep -> TileGolden.restamp(goldenName, stored)
        GoldenVerdict.Record -> TileGolden.write(goldenName, collector.facts)
        is GoldenVerdict.Reject -> fail(verdict.message)
    }
}

private const val OVERLAP_TOLERANCE_DP = 2f

internal fun registryProblems(tile: TileFact): List<String> {
    val tolerance = OVERLAP_TOLERANCE_DP * PHONE_DENSITY
    val cut = tile.texts.filter { it.cutTag }.map { "\"${it.text}\" is cut" }
    val outside = tile.texts.filter { !tile.box.inflate(EDGE_SLACK_PX).contains(it.box) }.map { "\"${it.text}\" sticks out of the tile" }
    val overlaps = tile.texts.flatMapIndexed { index, a ->
        tile.texts.drop(index + 1).filter { b -> a.bounds.intersect(b.bounds).let { it.width > tolerance && it.height > tolerance } }
            .map { b -> "\"${a.text}\" ${a.bounds} overlaps \"${b.text}\" ${b.bounds}" }
    }
    return (cut + outside + overlaps).map { "${tile.name}: $it" }
}

private fun tileFact(name: String, tile: SemanticsNode, numerals: FontFamily): TileFact {
    val found = mutableListOf<Found>().also { walk(tile, null, it) }
    val shown = found.filter { it.node.config.getOrNull(TileSlot) != null && !it.node.box.isEmpty }.map { it.slot!! }.toSet()
    val texts = found.mapNotNull { (node, slot) ->
        val text = node.text ?: return@mapNotNull null
        val layout = node.textLayout()
        val input = layout?.layoutInput
        TextFact(
            slot = slot,
            text = text,
            bounds = node.boundsInRoot,
            box = node.box,
            sp = (node.config.getOrNull(FitFontSize)?.value ?: input?.style?.fontSize?.value) ?: 0f,
            cutTag = node.config.getOrNull(TextCut) != null,
            numeral = input?.style?.fontFamily == numerals,
            measure = layout?.let { measureFactOf(node, it) },
        )
    }
    return TileFact(name, tile.boundsInRoot, tile.box, shown, texts)
}

@OptIn(ExperimentalTestApi::class)
internal class FitMatrix(val locale: Locale, val axes: Axes, val part: Partition, val goldenName: String) {
    private val rules = TileRules.associateBy { it.type.toKind() }

    private fun widgets(): List<Widget> {
        val place = Place(col = 0, row = 0, cols = 1, rows = 1)
        val kinds =
            listOf(WidgetKind.MEDIA, WidgetKind.GAME, WidgetKind.WEATHER, WidgetKind.PHOTOS, WidgetKind.IMAGE, WidgetKind.CLOCK, WidgetKind.CHESS, WidgetKind.AIR, WidgetKind.FLIGHT)
        return TileCases.edge(FILLED_EDGE).state.values.filterKeys { it !in RemovedSources }.flatMap { (source, value) ->
            value.shape().forms.plus(listOfNotNull(Form.FORM_FIGURE.takeIf { figureOf(source) != null })).distinct().map { form ->
                tile(WidgetKind.MEASURE, place, form = form, source = source, icon = builtinSymbol(source).orEmpty())
            }
        } + tile(WidgetKind.MEASURE, place, form = Form.FORM_RING, source = SLEEP_SOURCE, icon = builtinSymbol(SLEEP_SOURCE).orEmpty()) +
            kinds.flatMap { kind ->
                formsFor(kind).ifEmpty { listOf(null) }.map { tile(kind, place, form = it, flight = SampleFlight.takeIf { kind == WidgetKind.FLIGHT }) }
            } + tile(WidgetKind.FLIGHT, place, flight = NamedFlight)
    }

    fun cases(axes: Axes): List<Case> = widgets().also { UnruledEdges.forEach(TileCases::edge) }.flatMap { widget ->
        val rule = rules[widget.kind]
        val edges = TileCases.edges + TileCases.ruleEdges[widget.kind].orEmpty()
        preferredSizes(widget.kind, widget.forms.firstOrNull(), widget.source).flatMap { size ->
            shapesFor(size).flatMap { shape ->
                edges.map { edge ->
                    val untilPassed = edge.name.startsWith(PASSED_EDGE)
                    val placed = widget.withGridPlace(at(size)).copy(
                        shape = shape,
                        label = widget.source?.let(edge.labels::get).orEmpty(),
                        measure = widget.measure?.let { if (untilPassed) it.copy(time_mode = TimeMode.TIME_MODE_UNTIL) else it },
                    )
                    Case("${widget.caseKey()} ${size.wire} ${shape.wire} \"${edge.name}\"", placed, edge, rule)
                }
            }
        }
    }.filter { it.layout != null || axes.unruledToo && it.edge.name in UnruledEdges }

    fun compose(cases: List<Case>): List<TileFact> {
        val facts = mutableListOf<TileFact>()
        val byName = cases.associateBy { it.name }
        runComposeUiTest(testTimeout = MATRIX_TIMEOUT) {
            mainClock.autoAdvance = false
            lateinit var numerals: FontFamily
            var batch by mutableStateOf(emptyList<Case>())
            setContent {
                Sheet(Morning, Density(PHONE_DENSITY, axes.fontScale)) {
                    numerals = flexFamily(NUMERAL_WIDTH, NUMERAL_WEIGHT, NUMERAL_ROUND)
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        batch.forEach { case ->
                            key(case.name) {
                                val size = Modifier.requiredSize(span(case.widget.cols, axes.cell), span(case.widget.rows, axes.cell))
                                TileTime(case.edge.now) {
                                    val live = stateLive(case.widget, case.edge)
                                    val view = stateView(case.widget, case.edge)
                                    WidgetTile(view, null, null, dimmed = false, Modifier.testTag(case.name).then(size), liveValues = live)
                                }
                            }
                        }
                    }
                }
            }
            cases.chunked(CASES_PER_COMPOSITION).forEach { chunk ->
                batch = chunk
                mainClock.advanceTimeBy(ANIMATIONS_MS)
                onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag), useUnmergedTree = true)
                    .fetchSemanticsNodes(atLeastOneRootRequired = false)
                    .filter { it.config[SemanticsProperties.TestTag] in byName }
                    .forEach { tile -> facts += tileFact(tile.config[SemanticsProperties.TestTag], tile, numerals) }
            }
        }
        return facts
    }

    fun problemsOf(case: Case, tile: TileFact, fontScale: Float): List<String> =
        case.layout?.let { ruledProblems(case, it, tile, fontScale) } ?: unruledProblems(case, tile)

    private fun unruledProblems(case: Case, tile: TileFact): List<String> {
        val state = case.edge.state
        val userTexts = setOfNotNull(state.media?.title, state.media?.artist, state.game?.name) +
            state.values.values.flatMap { listOfNotNull(it.text?.text, it.text?.subtext) } +
            state.media?.recent.orEmpty().map { it.title } + "${state.media?.artist} · ${state.media?.album}"
        val opponent = state.chess?.last?.opponent
        return tile.texts.mapNotNull { found ->
            val text = found.text
            when {
                text in userTexts || opponent != null && text.startsWith(opponent) -> null
                found.cutTag -> "${case.name}: \"$text\" is cut"
                !tile.bounds.inflate(EDGE_SLACK_PX).contains(found.bounds) -> "${case.name}: \"$text\" sticks out of the tile"
                else -> null
            }
        }
    }

    private fun ruledProblems(case: Case, layout: TileRuleLayout, tile: TileFact, fontScale: Float): List<String> {
        val slots = layout.activeSlots(case.conditions).associateBy { it.id }
        val shown = tile.shown
        val onRuleLayout = case.widget.kind == WidgetKind.CLOCK || case.widget.kind == WidgetKind.MEDIA && case.widget.shownForm in FormsOnRuleLayout ||
            case.widget.kind == WidgetKind.FLIGHT && case.widget.cols == 2 && case.widget.rows == 2
        val candidates = layout.candidates(case.conditions)
        val chosen = candidates.indexOfLast { it.containsAll(shown.intersect(slots.keys)) }
        val candidate = if (onRuleLayout) " [candidate ${chosen + 1} of ${candidates.size}: ${shown.sorted()}]" else ""
        val problems = mutableListOf<String>()
        fun problem(text: String) = problems.add("${case.name}: $text$candidate")
        (shown - slots.keys).forEach { problem("slot $it is shown, but the rule has no such slot here") }
        slots.values.filter { it.drop == null && it.id !in shown }.forEach { problem("slot ${it.id} never drops, but is not shown") }
        slots.values.filter { it.id in shown && it.drop != null }.forEach { kept ->
            slots.values.filter { (it.drop ?: 0) > kept.drop!! && it.id !in shown }
                .forEach { problem("slot ${it.id} (drop ${it.drop}) is gone while ${kept.id} (drop ${kept.drop}) is shown") }
        }
        val texts = tile.texts
        texts.filter { it.slot == null }.forEach { problem("\"${it.text}\" has no slot") }
        slots.values.filter { it.role != SlotRole.ICON && !it.graphic && it.cut != SlotCut.ICON && it.id in shown && texts.none { text -> text.slot == it.id } }
            .forEach { problem("slot ${it.id} shows no text") }
        texts.forEach { found ->
            val slot = slots[found.slot] ?: return@forEach
            val measure = found.measure ?: return@forEach
            val sp = found.sp
            val box = found.box
            val where = "slot ${slot.id} \"${found.text}\" (${(box.width / PHONE_DENSITY).roundToInt()}x${(box.height / PHONE_DENSITY).roundToInt()}dp, ${sp}sp)"
            if (!tile.box.inflate(EDGE_SLACK_PX).contains(box)) problem("$where sticks out of the tile")
            val cut = found.cutTag || !measure.fits || measure.lines > slot.maxLines
            if (cut && slot.cut != SlotCut.ELLIPSIS) problem("$where is cut")
            if (cut && slot.cut == SlotCut.ELLIPSIS && onRuleLayout && case.edge.name != LONG_EDGE &&
                found.text.length <= ORDINARY_TEXT_LENGTH
            ) {
                problem("$where is cut on ordinary data")
            }
            sizeProblem(slot, sp, Typography(), fontScale, found.numeral)?.let { problem("$where $it") }
        }
        return problems
    }

    private fun sizeProblem(slot: TileRuleSlot, sp: Float, typography: Typography, fontScale: Float, numeral: Boolean): String? {
        if (slot.graphic) return null
        val fit = slot.fit
        if (fit != null) {
            val largest = if (numeral) maxOf(fit[1] * NUMERAL_SCALE, fit[0]) else fit[1]
            val floor = if (numeral) minOf(floorSp(fit[0], fontScale), fit[1] * NUMERAL_SCALE) else floorSp(fit[0], fontScale)
            return if (sp < floor - FONT_SIZE_SLACK_SP || sp > largest + FONT_SIZE_SLACK_SP) "is ${sp}sp, outside $floor..$largest" else null
        }
        val role = when (slot.style) {
            SlotStyle.LABEL -> typography.labelMedium.fontSize.value
            SlotStyle.CAPTION -> typography.labelSmall.fontSize.value
            SlotStyle.VALUE, SlotStyle.SENTENCE, null -> return "has no size in the rule"
        }
        val floor = minOf(role, floorSp(MinFitSize.value, fontScale))
        return if (sp > role + FONT_SIZE_SLACK_SP || sp < floor - FONT_SIZE_SLACK_SP) "is ${sp}sp outside the ${slot.style} $floor..${role}sp" else null
    }
}

@OptIn(ExperimentalTestApi::class)
internal class FitRegistry(val locale: Locale, val axes: Axes, val part: Partition, val goldenName: String) {
    class Laid(val problems: List<String>, val facts: List<TileFact>, val disagreements: List<String>)

    class RegistryRow(val name: String, val view: WidgetView, val live: LiveValues?, val now: Instant, val size: GridSize, val squeeze: Dp)

    fun registryRows(): List<RegistryRow> {
        val place = Place(col = 0, row = 0, cols = 1, rows = 1)
        val sources = TileCases.edge(FILLED_EDGE).state.values.orEmpty().keys - RemovedSources + SLEEP_SOURCE
        val widgets = (WidgetKind.entries - WidgetKind.CLIPS - WidgetKind.SCENE).flatMap { kind ->
            val built = if (kind == WidgetKind.MEASURE) {
                sources.flatMap { source -> formsFor(kind).map { tile(kind, place, form = it, source = source, icon = builtinSymbol(source).orEmpty()) } }
            } else {
                formsFor(kind).ifEmpty { listOf(null) }.map { tile(kind, place, form = it, flight = SampleFlight.takeIf { kind == WidgetKind.FLIGHT }) }
            }
            built.onEach { check(it.kind == kind) { "the wire fixture builds no $kind widget" } }
        }
        return widgets.flatMap { base ->
            RegistrySizes.flatMap { size ->
                shapesFor(size).flatMap { shape ->
                    DataVariants.flatMap { (variant, edgeName) ->
                        val edge = TileCases.edge(edgeName)
                        val widget = base.withGridPlace(at(size)).copy(shape = shape, label = base.source?.let(edge.labels::get).orEmpty())
                        val view = stateView(widget, edge).let { if (variant == "stale") it.stale() else it }
                        Squeezes.map { squeeze ->
                            RegistryRow(
                                "${base.kind.name.lowercase()}/${base.source ?: "-"}/${base.forms.firstOrNull()?.wire ?: "-"} ${size.wire} ${shape.wire} $variant -${squeeze.value.roundToInt()}dp",
                                view,
                                stateLive(widget, edge),
                                edge.now,
                                size,
                                squeeze,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun WidgetView.stale(): WidgetView = (state as? WidgetState.Shown)
        ?.let { copy(state = it.copy(elements = it.elements.mapValues { (_, element) -> element.copy(stale = true) }, offline = true)) } ?: this

    fun layOut(rows: List<RegistryRow>, axes: Axes): Laid = try {
        var laid = Laid(emptyList(), emptyList(), emptyList())
        runComposeUiTest {
            mainClock.autoAdvance = false
            lateinit var numerals: FontFamily
            setContent {
                Sheet(Morning, Density(PHONE_DENSITY, axes.fontScale)) {
                    numerals = flexFamily(NUMERAL_WIDTH, NUMERAL_WEIGHT, NUMERAL_ROUND)
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        rows.forEach { row ->
                            key(row.name) {
                                val size = Modifier.requiredSize(span(row.size.cols, axes.cell) - row.squeeze, span(row.size.rows, axes.cell) - row.squeeze)
                                TileTime(row.now) {
                                    WidgetTile(row.view, null, null, dimmed = false, Modifier.testTag(row.name).then(size), liveValues = row.live)
                                }
                            }
                        }
                    }
                }
            }
            mainClock.advanceTimeBy(ANIMATIONS_MS)
            val problems = mutableListOf<String>()
            val facts = mutableListOf<TileFact>()
            val disagreements = mutableListOf<String>()
            rows.forEach { row ->
                val laidOut = runCatching { assertTextsLaidOut(hasTestTag(row.name)) }.exceptionOrNull()?.message.orEmpty().lines().drop(1)
                val tile = onAllNodes(hasTestTag(row.name), useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull()
                val outside = tile?.let {
                    mutableListOf<Found>().also { found -> walk(tile, null, found) }
                        .filter { found -> found.node.text != null && !tile.box.inflate(EDGE_SLACK_PX).contains(found.node.box) }
                        .map { found -> "\"${found.node.text}\" sticks out of the tile" }
                }.orEmpty()
                val composed = (laidOut + outside).map { "${row.name}: $it" }
                val fact = registryFact(row.name, tile, numerals, laidOut.filter { it.endsWith(" is cut") }.map { it.removeSuffix(" is cut") }.toSet())
                val plain = registryProblems(fact)
                if (composed.sorted() != plain.sorted()) disagreements += "${row.name}: composed $composed, plain $plain"
                problems += composed
                facts += fact
            }
            laid = Laid(problems, facts, disagreements)
        }
        laid
    } catch (thrown: Throwable) {
        if (rows.size == 1) {
            Laid(listOf("${rows.single().name}: throws $thrown"), emptyList(), emptyList())
        } else {
            rows.map {
                layOut(listOf(it), axes)
            }.let { parts -> Laid(parts.flatMap { it.problems }, parts.flatMap { it.facts }, parts.flatMap { it.disagreements }) }
        }
    }
}

private val SemanticsNode.text: String? get() =
    config.getOrNull(SemanticsProperties.Text)?.joinToString("")?.takeIf { config.getOrNull(SemanticsActions.GetTextLayoutResult) != null }

private fun SemanticsNode.textLayout(): TextLayoutResult? =
    config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.let { action -> mutableListOf<TextLayoutResult>().also { action(it) }.firstOrNull() }

private val SemanticsNode.box: Rect get() = Rect(positionInRoot, size.toSize())

private fun Rect.contains(other: Rect): Boolean = other.left >= left && other.top >= top && other.right <= right && other.bottom <= bottom

@Composable
private fun Sheet(now: Instant, density: Density = Density(PHONE_DENSITY), content: @Composable () -> Unit) {
    val scheme = fallbackColorScheme(dark = true)
    TileTime(now, LocalDensity provides density, LocalTileMotion provides false) {
        MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
            CompositionLocalProvider(LocalContentColor provides scheme.onSurface, content = content)
        }
    }
}

private class LiveCase(val name: String, val view: WidgetView, val live: LiveValues)

private val SampleFlight = flightEntry(number = "SU1234", callsign = "AFL1234", date = LocalDate(2026, 10, 3), origin = "SVO", destination = "LED")

private val FlightNow = Instant.parse("2026-11-10T12:00:00Z")

private val SampleFlightTomorrow = flightEntry(number = "SU1234", callsign = "AFL1234", date = LocalDate(2026, 11, 11), origin = "SVO", destination = "LED")

private val UserFlightTexts = setOf("Saint Petersburg → Moscow Sheremetyevo", "SU1234/AFL1234X")

private val NamedFlight = flightEntry(
    number = "SU1234/AFL1234X",
    callsign = "AFL1234",
    date = LocalDate(2026, 10, 3),
    origin = "Saint Petersburg",
    destination = "Moscow Sheremetyevo",
)

private fun at(size: GridSize) = Place(col = 0, cols = size.cols, row = 0, rows = size.rows)

private val LiveSizes = listOf(GridSize(1, 1), GridSize(2, 1), GridSize(2, 2), GridSize(4, 1))

private fun liveTileCases(now: Instant): List<LiveCase> {
    fun place(size: GridSize) = fresence.content.v1.Place(cols = size.cols, rows = size.rows)
    fun shown(element: fresence.content.v1.Element, age: kotlin.time.Duration, stale: Boolean = false) = WidgetState.Shown(
        mapOf(element.id to ResolvedElement(DeviceId(okio.ByteString.EMPTY), element, now - age, stale)),
        now - age,
        offline = stale,
    )
    val air = listOf(42, 125, 260, 350).flatMap { aqi ->
        listOf("Rio de Janeiro" to null, "Berlin" to "Alexandra").flatMap { (city, by) ->
            LiveSizes.take(3).map { size ->
                val element = fresence.content.v1.Element(id = "air", air = fresence.content.v1.AirQuality(us_aqi = aqi, main_pollutant = "p2", city = city))
                val widget = fresence.content.v1.Widget(
                    air = fresence.content.v1.AirTile(ref = fresence.content.v1.ElementRef(element = "air")),
                    place = place(size),
                )
                val live = LiveValues(refreshed = by?.let { mapOf("air" to RefreshedBy(it, now - 7.hours)) }.orEmpty())
                LiveCase("air $aqi $city ${size.wire}", WidgetView(widget, shown(element, 7.hours, stale = by != null), null), live)
            }
        }
    }
    val tile = fresence.content.v1.FlightTile(
        ref = fresence.content.v1.ElementRef(element = "flight"),
        flight_number = "SU1234",
        callsign = "AFL1234",
        date = fresence.content.v1.Date(year = 2026, month = 11, day = 14),
        origin = "SVO",
        destination = "LED",
    )
    val flights = listOf(
        FlightView(FlightPhase.Scheduled, null, null, 0f),
        FlightView(FlightPhase.InAir, 13.hours, now - 3.minutes, 0.1f),
        FlightView(FlightPhase.Landing, 5.minutes, now - 1.minutes, 0.95f),
        FlightView(FlightPhase.Landed, null, now - 11.hours, 1f),
        FlightView(FlightPhase.LostSignal, 2.hours, now - 23.hours, 0.5f),
    )
    val named = tile.copy(origin = "Saint Petersburg", destination = "Moscow Sheremetyevo", flight_number = "SU1234/AFL1234X")
    val flight = listOf("" to tile, "named " to named).flatMap { (prefix, config) ->
        flights.flatMap { view ->
            LiveSizes.drop(1).map { size ->
                val widget = fresence.content.v1.Widget(flight = config, place = place(size))
                LiveCase(
                    "flight $prefix${view.phase} ${size.wire}",
                    WidgetView(widget, WidgetState.Absent, null),
                    LiveValues(flights = mapOf("flight" to view)),
                )
            }
        }
    }
    return air + flight
}

private const val FLOOR_SP = 8.5f
private const val SAMPLE_STEP = 40
private const val FLOOR_SAMPLES = 6
private const val WORST_SHOWN = 30
private val Vowels = "aeiouyаеиоуыэюяAEIOUYАЕИОУЫЭЮЯ".toSet()

internal fun floorSp(min: Float, fontScale: Float) = if (fontScale > 1f) maxOf(min / fontScale, FLOOR_SP) else min

internal fun pseudoExpanded(text: String) = text.map { if (it in Vowels) "$it$it" else "$it" }.joinToString("")

private class MatrixAxis(val language: String, val locale: Locale, val fontScale: Float, val wide: Boolean) {
    val axes = Axes(fontScale, if (wide) WidestSingleColumnCardWidth else NarrowPhoneCardWidth)

    val parts: List<FitMatrix> = (0..1).map { part ->
        val width = if (wide) "AWide" else "ANarrow"
        val font = if (fontScale > 1f) "WithLargeFont" else ""
        FitMatrix(locale, axes, Partition(part, 2), "TileTextFit${language}On${width}Card${font}Part${part + 1}Test")
    }
}

private val MatrixAxes = listOf("Russian" to Russian, "English" to Locale.ENGLISH).flatMap { (language, locale) ->
    listOf(1f, LARGE_FONT_SCALE).flatMap { scale -> listOf(false, true).map { MatrixAxis(language, locale, scale, it) } }
}

private val RegistryAxes = listOf(
    FitRegistry(Locale.ENGLISH, Axes(1f, NarrowPhoneCardWidth), Partition.Whole, "TileTextFitRegistryEnglishOnANarrowCardTest"),
    FitRegistry(Locale.ENGLISH, Axes(LARGE_FONT_SCALE, NarrowPhoneCardWidth), Partition(0, 2), "TileTextFitRegistryEnglishOnANarrowCardWithLargeFontPart1Test"),
    FitRegistry(Locale.ENGLISH, Axes(LARGE_FONT_SCALE, NarrowPhoneCardWidth), Partition(1, 2), "TileTextFitRegistryEnglishOnANarrowCardWithLargeFontPart2Test"),
)

private fun FitMatrix.mine(): List<Case> = cases(axes).let { all -> part.of(all.chunked(CASES_PER_COMPOSITION)).flatten() }

private fun FitMatrix.golden(): Golden =
    TileGolden.read(goldenName) ?: fail("no golden for $goldenName: run TileTextFitGoldensTest with FRESENCE_RECORD_TILEFIT=1")

private fun FitMatrix.recordedProblems(): List<String> {
    val all = cases(axes)
    val mine = part.of(all.chunked(CASES_PER_COMPOSITION)).flatten()
    val golden = golden()
    val byName = mine.associateBy { it.name }
    check(golden.tiles.map { it.name }.toSet() == byName.keys) { "the golden of $goldenName holds other tiles than the matrix: record it" }
    val density = Density(PHONE_DENSITY, axes.fontScale)
    val problems = golden.tiles.flatMap { recorded ->
        val remeasured = recorded.remeasured(density)
        remeasured.disagreements() + problemsOf(byName.getValue(recorded.name), remeasured.tile, axes.fontScale)
    }
    return problems.withoutKnown(KnownMatrixBugs, axes.fontScale, all.map { it.name }, mine.map { it.name })
}

private fun FitMatrix.worstStringProblems(narrowerPx: Int = 0, floorOf: (Float, Float) -> Float = ::floorSp): List<String> {
    val byName = mine().associateBy { it.name }
    val tiles = golden().tiles
    val density = Density(PHONE_DENSITY, axes.fontScale)

    fun group(tile: TileFact) = tile.name.substringBefore(" \"")
    fun box(found: TextFact) = found.measure?.constraints?.let { it.maxWidth to it.maxHeight }
    val longest = tiles.flatMap { tile -> tile.texts.filter { it.slot != null }.map { Triple(group(tile), it.slot, box(it)) to it.text } }
        .groupBy({ it.first }, { it.second }).mapValues { (_, texts) -> texts.maxBy { it.length } }
    return tiles.flatMap { tile ->
        val case = byName[tile.name] ?: return@flatMap emptyList()
        val slots = case.layout?.activeSlots(case.conditions)?.associateBy { it.id } ?: return@flatMap emptyList()
        tile.texts.flatMap { found ->
            val slot = slots[found.slot]
            val measure = found.measure
            val fit = slot?.fit
            val holdsWhatever = slot == null || fit == null || measure == null || !measure.plainText || slot.graphic || slot.drop != null ||
                slot.cut != SlotCut.NEVER || slot.fallbacks.isNotEmpty()
            if (holdsWhatever) return@flatMap emptyList()
            val floor = floorOf(fit!![0], axes.fontScale)
            listOf(pseudoExpanded(found.text), pseudoExpanded(longest.getValue(Triple(group(tile), found.slot, box(found))))).distinct().mapNotNull { worst ->
                if (!fitsBundledFont(measure!!, worst)) return@mapNotNull null
                val layout = measureAs(measure, worst, floor, density, narrowerPx)
                val width = (measure.constraints.maxWidth - narrowerPx) / PHONE_DENSITY
                "${tile.name}: slot ${slot!!.id} cannot hold \"$worst\" at ${floor}sp in ${width}dp".takeIf { !layout.fits() }
            }
        }
    }.distinct().withoutKnown(KnownWorstStringBugs, axes.fontScale, emptyList(), emptyList())
}

private const val SLOT_TOLERANCE_PX = 2

internal fun slotDifferences(stored: List<TileFact>, fresh: List<TileFact>, byText: Boolean = false): List<String> {
    val before = stored.associateBy { it.name }
    return fresh.mapNotNull { tile ->
        val old = before[tile.name] ?: return@mapNotNull "${tile.name}: no golden"
        if (TileGolden.inHostFont(old) || TileGolden.inHostFont(tile)) return@mapNotNull null
        val reason = when {
            byText -> tile.texts.firstNotNullOfOrNull { b ->
                old.texts.firstOrNull { it.text == b.text && it.slot == b.slot }?.let { a -> textDifference(a, b) }
            }
            old.shown != tile.shown -> "shown slots ${old.shown} became ${tile.shown}"
            old.texts.size != tile.texts.size -> "${old.texts.size} texts became ${tile.texts.size}"
            else -> old.texts.zip(tile.texts).firstNotNullOfOrNull { (a, b) -> textDifference(a, b) }
        }
        reason?.let { "${tile.name}: $it" }
    }
}

private fun textDifference(a: TextFact, b: TextFact): String? {
    val ca = a.measure?.constraints
    val cb = b.measure?.constraints
    return when {
        a.slot != b.slot || a.text != b.text -> "text ${a.slot}/'${a.text}' became ${b.slot}/'${b.text}'"
        a.cutTag != b.cutTag -> "'${a.text}' cut ${a.cutTag} became ${b.cutTag}"
        abs(a.sp - b.sp) > FONT_SIZE_SLACK_SP -> "'${a.text}' ${a.sp}sp became ${b.sp}sp"
        (ca == null) != (cb == null) -> "'${a.text}' measure appeared or vanished"
        ca != null && cb != null && (abs(ca.maxWidth - cb.maxWidth) > SLOT_TOLERANCE_PX || abs(ca.maxHeight - cb.maxHeight) > SLOT_TOLERANCE_PX) ->
            "slot ${a.slot} of '${a.text}' was ${ca.maxWidth}x${ca.maxHeight}px, is ${cb.maxWidth}x${cb.maxHeight}px"
        else -> null
    }
}

private fun failWith(what: String, problems: List<String>) {
    if (problems.isNotEmpty()) fail("${problems.size} $what:\n" + problems.take(WORST_SHOWN).joinToString("\n"))
}

class TileTextFitSlotTest {
    private fun matrix(language: String) = MatrixAxes.filter { it.language == language }.flatMap { it.parts }

    @Test
    fun russianTilesKeepFittingOnEveryRecordedSlot() = failWith("tile problems (ru)", matrix("Russian").flatMap { it.recordedProblems() })

    @Test
    fun englishTilesKeepFittingOnEveryRecordedSlot() = failWith("tile problems (en)", matrix("English").flatMap { it.recordedProblems() })

    @Test
    fun registryRowsKeepLayingOutWithoutCutsOverlapsOrLeavingTheTile() = withLocale(Locale.ENGLISH) {
        failWith(
            "registry tile problems",
            RegistryAxes.flatMap { registry ->
                val golden = TileGolden.read(registry.goldenName) ?: fail("no golden for ${registry.goldenName}: record it")
                val rows = registry.registryRows()
                val mine = registry.part.of(rows.chunked(ROWS_PER_COMPOSITION)).flatten()
                check(
                    golden.tiles.map {
                        it.name
                    }.toSet() == mine.map { it.name }.toSet(),
                ) { "the golden of ${registry.goldenName} holds other rows than the registry: record it" }
                val density = Density(PHONE_DENSITY, registry.axes.fontScale)
                golden.tiles.flatMap { recorded ->
                    val remeasured = recorded.remeasured(density)
                    remeasured.disagreements() + registryProblems(remeasured.tile)
                }.withoutKnown(KnownRegistryBugs, registry.axes.fontScale, rows.map { it.name }, mine.map { it.name })
            },
        )
    }

    @Test
    fun theWorstStringsOfARuleSlotThatNeverCutsFitAtTheFloorInRussian() = failWith(
        "worst strings that do not fit",
        matrix("Russian").flatMap {
            it.worstStringProblems()
        },
    )

    @Test
    fun theWorstStringsOfARuleSlotThatNeverCutsFitAtTheFloorInEnglish() = failWith(
        "worst strings that do not fit",
        matrix("English").flatMap {
            it.worstStringProblems()
        },
    )
}

@OptIn(ExperimentalTestApi::class)
class TileTextFitCanaryTest {
    private fun sampled(matrix: FitMatrix): List<Case> {
        val golden = matrix.golden().tiles.map { it.name }.toSet()
        val atFloor = matrix.golden().tiles.filter { tile ->
            tile.texts.any { (it.measure?.sizeSp ?: Float.MAX_VALUE) <= FLOOR_SP }
        }.take(FLOOR_SAMPLES).map { it.name }.toSet()
        return matrix.mine().filter { it.name in golden }.filterIndexed { index, case -> index % SAMPLE_STEP == 0 || case.name in atFloor }
    }

    private fun canary(matrix: FitMatrix) = withLocale(matrix.locale) {
        val cases = sampled(matrix)
        val stored = matrix.golden().tiles.filter { tile -> cases.any { it.name == tile.name } }
        val fresh = matrix.compose(cases).sortedBy { tile -> cases.indexOfFirst { it.name == tile.name } }
        failWith(
            "sampled tiles whose composed slots differ from the golden the plain test reads (${matrix.goldenName}); record it",
            slotDifferences(stored, fresh),
        )
        val byName = cases.associateBy { it.name }
        val unexplained = fresh.flatMap { matrix.problemsOf(byName.getValue(it.name), it, matrix.axes.fontScale) }
            .withoutKnown(KnownMatrixBugs, matrix.axes.fontScale, byName.keys.toList(), byName.keys.toList())
        failWith("composed tile problems", unexplained)
    }

    @Test
    fun slotsOfEnglishTilesOnANarrowCardAreTheRecordedOnes() = canary(MatrixAxes.first { it.language == "English" && it.fontScale == 1f && !it.wide }.parts[0])

    @Test
    fun slotsOfRussianTilesOnAWideCardWithLargeFontAreTheRecordedOnes() = canary(
        MatrixAxes.first {
            it.language == "Russian" && it.fontScale > 1f && it.wide
        }.parts[1],
    )

    @Test
    fun registryRowsAreTheRecordedOnes() = withLocale(Locale.ENGLISH) {
        val registry = RegistryAxes[1]
        val golden = TileGolden.read(registry.goldenName) ?: fail("no golden for ${registry.goldenName}: record it")
        val rows = registry.part.of(registry.registryRows().chunked(ROWS_PER_COMPOSITION)).flatten().filterIndexed { index, _ -> index % SAMPLE_STEP == 0 }
        val laid = registry.layOut(rows, registry.axes)
        failWith("registry rows where the plain and the composed checks disagree", laid.disagreements)
        failWith(
            "sampled rows whose composed slots differ from the golden",
            slotDifferences(
                golden.tiles.filter { tile ->
                    rows.any { it.name == tile.name }
                },
                laid.facts,
                byText = true,
            ),
        )
    }
}

class TileTextFitGoldensTest {
    private fun settle(name: String, facts: List<TileFact>) {
        val stored = TileGolden.read(name)
        when (val verdict = TileGolden.verdict(name, stored?.tiles, facts, record = true)) {
            GoldenVerdict.Keep -> TileGolden.restamp(name, stored)
            GoldenVerdict.Record -> TileGolden.write(name, facts)
            is GoldenVerdict.Reject -> fail(verdict.message)
        }
    }

    private fun record(axis: MatrixAxis) = axis.parts.forEach { matrix ->
        withLocale(matrix.locale) {
            val cases = matrix.mine()
            settle(matrix.goldenName, matrix.compose(cases).sortedBy { tile -> cases.indexOfFirst { it.name == tile.name } })
        }
    }

    private fun recordMatrix(language: String, fontScale: Float, wide: Boolean) {
        if (TileGolden.recording) record(MatrixAxes.first { it.language == language && it.fontScale == fontScale && it.wide == wide })
    }

    @Test
    fun recordsRussianNarrow() = recordMatrix("Russian", 1f, false)

    @Test
    fun recordsRussianWide() = recordMatrix("Russian", 1f, true)

    @Test
    fun recordsRussianNarrowLargeFont() = recordMatrix("Russian", LARGE_FONT_SCALE, false)

    @Test
    fun recordsRussianWideLargeFont() = recordMatrix("Russian", LARGE_FONT_SCALE, true)

    @Test
    fun recordsEnglishNarrow() = recordMatrix("English", 1f, false)

    @Test
    fun recordsEnglishWide() = recordMatrix("English", 1f, true)

    @Test
    fun recordsEnglishNarrowLargeFont() = recordMatrix("English", LARGE_FONT_SCALE, false)

    @Test
    fun recordsEnglishWideLargeFont() = recordMatrix("English", LARGE_FONT_SCALE, true)

    @Test
    fun recordsTheRegistry() {
        if (!TileGolden.recording) return
        RegistryAxes.forEach { registry ->
            withLocale(registry.locale) {
                val laid = registry.part.of(registry.registryRows().chunked(ROWS_PER_COMPOSITION)).map { registry.layOut(it, registry.axes) }
                settle(registry.goldenName, laid.flatMap { it.facts })
            }
        }
    }
}
