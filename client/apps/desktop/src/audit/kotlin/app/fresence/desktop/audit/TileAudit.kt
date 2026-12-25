package app.fresence.desktop.audit

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.cellSize
import app.fresence.card.geometry.span
import app.fresence.card.tile.AIR_ELEMENT
import app.fresence.card.tile.CHESS_ELEMENT
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.GAME_ELEMENT
import app.fresence.card.tile.LiveValues
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.card.tile.TIME_ZONE_ELEMENT
import app.fresence.card.tile.WEATHER_ELEMENT
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.WidgetTile
import app.fresence.card.tile.builtinSymbol
import app.fresence.card.tile.fits
import app.fresence.card.tile.kind
import app.fresence.card.tile.providesWithMedia
import app.fresence.card.tile.source
import app.fresence.card.tile.takesShape
import app.fresence.card.tile.visibleTiles
import app.fresence.card.tile.withGridPlace
import app.fresence.desktop.InlineCloudSprites
import app.fresence.media.ClipDecoder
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
import app.fresence.ui.editor.preferredSizes
import app.fresence.ui.editor.retired
import app.fresence.ui.resources.Res
import app.fresence.uikit.LocalNow
import fresence.content.v1.BatteryTile
import fresence.content.v1.Chess
import fresence.content.v1.ChessColor
import fresence.content.v1.ChessEnding
import fresence.content.v1.ChessGame
import fresence.content.v1.ChessMode
import fresence.content.v1.ChessResult
import fresence.content.v1.Clip
import fresence.content.v1.ComputerTile
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.Form
import fresence.content.v1.GameArt
import fresence.content.v1.MeasureTile
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.OnMissing
import fresence.content.v1.Photo
import fresence.content.v1.PhotoMime
import fresence.content.v1.SeasonKind
import fresence.content.v1.SeasonTile
import fresence.content.v1.Sleep
import fresence.content.v1.TileShape
import fresence.content.v1.TimeMode
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.Widget
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import app.fresence.card.resources.Res as CardRes
import fresence.content.v1.Color as ColorRole
import org.jetbrains.skia.Image as SkiaImage

internal const val PHONE_CARD_DP = 304
private const val LARGE_FONT = 1.3f
private const val EMPTY = "empty"
private const val FILLED = "filled"
private const val EVENING = "evening"
private const val PASSED = "passed"
private const val LONG = "long"
private const val EXTREME = "extreme"
private const val ART = "art"
private const val YOUTUBE = "youtube"
private const val LONG_CITY = "Llanfairpwllgwyngyll"
private const val UMBRELLAS_ART = "drawable/onboarding_thirteen_umbrellas.jpg"
private const val WHEEL_ART = "drawable/demo_ferris_wheel.jpg"
private const val GAME_ART = "drawable/demo_kite_marshals_header.jpg"
private const val CLIP_FILE = "audit-clip.mp4"
private val PhotoFile = File("../../ui/card/src/commonMain/composeResources/drawable/demo_mountains.jpg").absolutePath
private val ClipFrameFile = File("../../ui/screens/src/commonMain/composeResources/drawable/demo_cat.jpg")
private val PostLifetime = 24.hours
internal val FontScales = listOf(1f, LARGE_FONT)
internal val PhoneCell = cellSize(PHONE_CARD_DP.dp)
private val EdgesFile = File("../../../protocol/tests/cases/edges.json")
private val EdgeNames = mapOf(
    EMPTY to EMPTY,
    FILLED to FILLED,
    "evening, the alarm is tomorrow and the member is past midnight" to EVENING,
    "long texts and labels" to LONG,
    "extreme numbers" to EXTREME,
)

internal val EnglishLabels = mapOf(
    "cpu" to "CPU", "memory" to "Memory", "battery" to "Battery", "steps" to "Steps", "app" to "App",
    "uptime" to "Uptime", "status" to "Status", "together" to "Together", "vacation" to "Vacation",
)

private fun edge(file: String, edgeName: String): AuditSnapshot {
    val json = Json.parseToJsonElement(EdgesFile.readText()).jsonArray.map { it.jsonObject }.first { it.getValue("name").jsonPrimitive.content == file }
    return auditSnapshot(json, edgeName)
}

private fun AuditSnapshot.adding(block: ElementsBuilder.() -> Unit) = with(elements(block))

private const val STEPS_GOAL = 10_000.0
private val StepsToday = listOf(0, 0, 0, 0, 0, 0, 0, 180, 1_420, 260, 120, 90, 310, 980, 240, 160, 420, 2_060)
private val StepsFullDay = listOf(0, 0, 0, 0, 0, 0, 0, 240, 1_510, 320, 150, 110, 360, 1_120, 280, 190, 460, 2_050, 940, 2_380, 1_610, 740)
private val StepsHuge = listOf(0, 0, 0, 0, 0, 0, 0, 8_000, 20_000, 15_000, 25_000, 32_000)
private val CoresToday = listOf(0.10, 0.40, 0.20, 0.87, 0.15, 0.30, 0.05, 0.22)
private const val MANY_CORES = 32
private const val MOST_CORES = 64

private fun ElementsBuilder.steps(perHour: List<Int>, withParts: Boolean = true) {
    val total = perHour.sum()
    fraction(
        "steps",
        total.toString(),
        (total / STEPS_GOAL).coerceAtMost(1.0),
        perHour.map { if (total == 0) 0.0 else it / total.toDouble() }.takeIf { withParts }.orEmpty(),
    )
}

private val PastNights = listOf(480, 350, 445, 500, 0, 415, 520, 455, 400)

private fun ElementsBuilder.sleep(minutes: Int, past: List<Int> = PastNights) =
    element(Element(id = "sleep", sleep = Sleep(duration = minutes.minutes.toWire(), past_minutes = past)))

@Suppress("ktlint:standard:max-line-length")
private fun AuditSnapshot.extended(): AuditSnapshot = when (name) {
    FILLED -> adding {
        time("together", now - 412.days - 7.hours)
        time("vacation", now + 91.days + 20.hours + 31.minutes)
        steps(StepsToday)
        sleep(503)
        fraction("cpu", "23%", 0.23, CoresToday)
    }
    EVENING -> adding {
        steps(StepsFullDay)
        sleep(290)
        fraction("battery", "0%", 0.0)
        time("vacation", now + 5.hours + 12.minutes + 40.seconds)
    }
    LONG -> adding {
        steps(List(10) { 0 })
        sleep(45, past = emptyList())
        fraction("battery", "15%", 0.15)
        fraction("cpu", "50%", 0.5, List(MANY_CORES) { CoresToday[it % CoresToday.size] })
        time("uptime", now - 3.days)
        time("together", now - 412.days)
        time("vacation", now + 12.days + 4.hours + 10.minutes)
        weather(weatherAt(now, LONG_CITY, 12.0, WeatherCondition.WEATHER_CONDITION_PARTLY))
    }.let { it.copy(labels = it.labels + ("vacation" to "До конца испытательного срока")) }
    EXTREME -> adding {
        steps(StepsHuge)
        sleep(840, past = List(PastNights.size) { 840 })
        fraction("cpu", "100%", 1.0, List(MOST_CORES) { 1.0 })
        time("together", now - 9999.days)
        time("vacation", now + 4000.days)
        weather(weatherAt(now, LONG_CITY, -45.7, WeatherCondition.WEATHER_CONDITION_SNOW, windKmh = 142.0, windDirDeg = 10.0))
        media(
            Media(
                kind = MediaKind.MEDIA_KIND_VIDEO,
                playing = true,
                title = "Stream",
                artist = "Live",
            ),
        )
    }.let { it.copy(labels = it.labels + ("steps" to "Шаги за день")) }
    else -> this
}

private fun passed(filled: AuditSnapshot) = filled.copy(
    name = PASSED,
    elements = filled.elements.filterValues { it.element.value_ == null }.minus(setOf(WEATHER_ELEMENT, MEDIA_ELEMENT)),
).adding {
    media(
        Media(
            recent = listOf(
                recentOf("Thirteen Umbrellas", "Cobalt Teaspoon", filled.now - 20.minutes, Res.getUri(UMBRELLAS_ART)),
                recentOf("Last Tram Aquarium", "Glasswing Depot", filled.now - 26.minutes),
                recentOf("Let It Happen", "Tame Impala", filled.now - 2.hours),
            ),
        ),
    )
    fraction("battery", "7%", 0.07)
    steps(StepsToday, withParts = false)
    sleep(480)
    time("together", filled.now - 2.hours)
    time("vacation", filled.now - 3.days)
}

private val AuditSnapshots = EdgeNames.map { (file, name) -> edge(file, name).extended() }.let { it + passed(it.first { snapshot -> snapshot.name == FILLED }) }

private val RulesDir = File("../../../protocol/tests/cases/rules")

private val AuditFlight = flightEntry("SU1234", "AFL1234", LocalDate(2026, 10, 3), "SVO", "LED")

private fun ruleSnapshots(type: String): List<AuditSnapshot> =
    Json.parseToJsonElement(File(RulesDir, "$type.json").readText()).jsonObject.getValue("edges").jsonArray
        .map { auditSnapshot(it.jsonObject, it.jsonObject.getValue("name").jsonPrimitive.content) }

internal val RussianLabels = (AuditSnapshots.first { it.name == FILLED }.labels + mapOf("together" to "Вместе", "vacation" to "Отпуск"))

private fun playingWithArt(base: AuditSnapshot) = base.copy(name = ART).adding {
    media(
        Media(
            kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = "Thirteen Umbrellas", artist = "Cobalt Teaspoon", album = "Forecast of One",
            art_url = Res.getUri(UMBRELLAS_ART), length = 369.seconds.toWire(), position = 132.seconds.toWire(), position_at = base.now.toWire(),
            player = "spotify",
        ),
    )
}

@Suppress("ktlint:standard:max-line-length")
private fun playingYoutube(base: AuditSnapshot) = base.copy(name = YOUTUBE).adding {
    media(
        Media(
            kind = MediaKind.MEDIA_KIND_VIDEO, playing = true, title = "48 hours in Lisbon: what to see", artist = "Maya Travels", url = "https://www.youtube.com/watch?v=9-2CSJC114k",
            art_url = CardRes.getUri(
                WHEEL_ART,
            ),
            length = 1_104.seconds.toWire(), position = 374.seconds.toWire(), position_at = base.now.toWire(), player = "plasma-browser-integration",
        ),
    )
}

internal class AuditTile(
    val name: String,
    val widget: Widget,
    val snapshots: List<AuditSnapshot>,
    val stripSnapshot: AuditSnapshot,
    val sizes: List<GridSize> =
        preferredSizes(widget.kind, widget.forms.firstOrNull(), widget.source)
            .filterNot { retired(widget.kind, widget.forms.firstOrNull(), widget.source, it) },
)

private val StretchedSizes = (1..GridKind.DETAIL.rows).flatMap { rows -> (1..GRID_COLUMNS).map { GridSize(it, rows) } }

private fun snapshotsWith(present: (Map<String, ResolvedElement>) -> Boolean) = AuditSnapshots.filter { it.name == EMPTY || present(it.elements) }

@Suppress("ktlint:standard:max-line-length")
private fun widgetOf(
    kind: WidgetKind,
    form: Form?,
    source: String? = null,
    color: ColorRole = ColorRole.COLOR_UNSPECIFIED,
    mode: TimeMode = TimeMode.TIME_MODE_UNSPECIFIED,
    icon: String = "",
    url: String = "",
) = tile(kind, form = form, source = source, color = color, timeMode = mode, icon = icon, url = url, onMissing = OnMissing.ON_MISSING_DIM)

internal fun filledOnly() = AuditSnapshots.first { it.name == FILLED }

@Suppress("ktlint:standard:max-line-length")
internal fun valueTile(
    name: String,
    form: Form,
    source: String,
    color: ColorRole = ColorRole.COLOR_UNSPECIFIED,
    mode: TimeMode = TimeMode.TIME_MODE_UNSPECIFIED,
    icon: String = builtinSymbol(source).orEmpty(),
) = widgetOf(WidgetKind.MEASURE, form, source, color, mode, icon).let { widget ->
    AuditTile(name, widget, snapshotsWith { source in it }, filledOnly())
}

internal fun dateTile(name: String, days: Int, label: String = ""): AuditTile {
    val filled = filledOnly()
    val day = filled.now.toLocalDateTime(TimeZone.UTC).date.plus(days, DateTimeUnit.DAY)
    val widget = widgetOf(WidgetKind.MEASURE, Form.FORM_TIMER, icon = "event").copy(
        label = label,
        measure = MeasureTile(at = day.atStartOfDayIn(TimeZone.UTC).toWire(), time_mode = TimeMode.TIME_MODE_UNTIL),
    )
    return AuditTile(name, widget, listOf(filled), filled)
}

internal fun batteryTile(count: Int): AuditTile {
    val filled = filledOnly()
    val snapshots = AuditSnapshots + ruleSnapshots("battery").filterNot { edge -> AuditSnapshots.any { it.name == edge.name } }
    return AuditTile(
        "battery-$count",
        Widget(
            battery = BatteryTile(devices = List(count) { "battery-$it".encodeUtf8() }),
            color = ColorRole.COLOR_SECONDARY_CONTAINER,
            on_missing = OnMissing.ON_MISSING_DIM,
        ),
        snapshots,
        filled,
        sizes = preferredSizes(WidgetKind.BATTERY, null, deviceCount = count),
    )
}

internal fun mediaTile(name: String, form: Form): AuditTile {
    val art = playingWithArt(filledOnly())
    return AuditTile(name, widgetOf(WidgetKind.MEDIA, form), snapshotsWith { MEDIA_ELEMENT in it } + art + playingYoutube(art), art)
}

internal fun weatherTile(name: String, form: Form = Form.FORM_TEMP) = AuditTile(
    name,
    widgetOf(WidgetKind.WEATHER, form),
    snapshotsWith { WEATHER_ELEMENT in it } + ruleSnapshots("weather"),
    filledOnly(),
)

internal fun weatherSkyTile(name: String, condition: WeatherCondition, night: Boolean): AuditTile {
    val filled = filledOnly()
    val sunrise = if (night) filled.now + 7.hours else filled.now - 5.hours
    val snapshot = filled.copy(name = name).adding {
        weather(weatherAt(filled.now, "London", 12.0, condition, windKmh = 8.0, sunrise = sunrise, sunset = sunrise + 12.hours))
    }
    return AuditTile(name, widgetOf(WidgetKind.WEATHER, Form.FORM_SKY), listOf(snapshot), snapshot)
}

internal fun gameTile(name: String, form: Form): AuditTile {
    val filled = filledOnly()
    val played = filled.elements.getValue(GAME_ELEMENT).element.game!!
    val art = filled.copy(name = ART).adding { game(played.copy(art = GameArt(header_ = CardRes.getUri(GAME_ART)))) }
    return AuditTile(name, widgetOf(WidgetKind.GAME, form), snapshotsWith { GAME_ELEMENT in it } + ruleSnapshots("game") + art, art)
}

internal fun computerTile(name: String, parts: List<String>, sizes: List<GridSize>) = AuditTile(
    name,
    widgetOf(WidgetKind.COMPUTER, null).copy(computer = ComputerTile(elements = parts)),
    snapshotsWith { parts.first() in it },
    filledOnly(),
    sizes,
)

private fun AuditSnapshot.withPost(name: String, postedAgo: Duration, clip: Boolean, downloaded: Boolean): AuditSnapshot {
    val id = "post_$name".replace(' ', '_')
    val postedAt = now - postedAgo
    val post = if (clip) {
        Element(
            id = CLIP_PREFIX + id,
            clip = Clip(
                media_id = id.encodeUtf8(),
                key = id.encodeUtf8(),
                expires_at = (postedAt + PostLifetime).toWire(),
                posted_at = postedAt.toWire(),
                thumbhash = ByteString.EMPTY,
            ),
        )
    } else {
        Element(
            id = PHOTO_PREFIX + id,
            photo = Photo(
                media_id = id.encodeUtf8(),
                key = id.encodeUtf8(),
                mime = PhotoMime.PHOTO_MIME_JPEG,
                width = 4,
                height = 3,
                expires_at = (postedAt + PostLifetime).toWire(),
                posted_at = postedAt.toWire(),
            ),
        )
    }
    val file = if (clip) CLIP_FILE else PhotoFile
    val shown = file.takeIf { downloaded }
    return copy(name = name, elements = emptyMap(), photoFile = shown.takeUnless { clip }, clipFile = shown.takeIf { clip }).adding { element(post) }
}

internal fun postsTile(name: String, clip: Boolean): AuditTile {
    val empty = filledOnly().copy(name = EMPTY, elements = emptyMap())
    val fresh = empty.withPost("fresh", 10.minutes, clip, downloaded = true)
    val expiring = empty.withPost("expiring", PostLifetime - 20.minutes, clip, downloaded = true)
    val snapshots = listOf(empty, fresh, expiring, empty.withPost("not downloaded", 10.minutes, clip, downloaded = false))
    return AuditTile(name, widgetOf(WidgetKind.PHOTOS, null), snapshots, fresh)
}

private object StillClips : ClipDecoder {
    private val frame by lazy { SkiaImage.makeFromEncoded(ClipFrameFile.readBytes()).toComposeImageBitmap() }

    override fun firstFrame(file: String): ImageBitmap = frame

    override suspend fun play(file: String, sound: Boolean, limit: Duration?, pausedAt: StateFlow<Duration?>, show: (ImageBitmap, Duration, Duration) -> Unit) {
        awaitCancellation()
    }
}

private val StillClipsAmbient by lazy { CardAmbient(StillClips) }

@Suppress("ktlint:standard:max-line-length")
internal fun clockTile(name: String, form: Form = Form.FORM_CLOCK) = AuditTile(
    name,
    widgetOf(WidgetKind.CLOCK, form),
    snapshotsWith { true }.filter {
        it.name !=
            PASSED
    },
    filledOnly(),
)

internal fun imageTile(name: String) = AuditTile(name, widgetOf(WidgetKind.IMAGE, null, url = CardRes.getUri(WHEEL_ART)), listOf(filledOnly()), filledOnly())

private fun AuditSnapshot.withChess(name: String, played: Chess) = copy(name = name).adding { chess(played) }

private fun lost(sample: Chess, now: Instant, opponent: String) = Chess(
    user = sample.user,
    mode = ChessMode.CHESS_MODE_DAILY,
    rating = 1987,
    best = 2240,
    history = listOf(2010, 1987),
    last = ChessGame(
        fen = sample.last!!.fen, color = ChessColor.CHESS_COLOR_BLACK, result = ChessResult.CHESS_RESULT_LOSS, ending = ChessEnding.CHESS_ENDING_TIMEOUT,
        opponent = opponent, opponent_rating = 2187, moves = 148, delta = -12, ended_at = (now - 3.hours).toWire(),
    ),
)

private fun chessSnapshots(): List<AuditSnapshot> {
    val filled = filledOnly()
    val sample = filled.elements.getValue(CHESS_ELEMENT).element.chess!!
    val now = filled.now
    return listOf(
        AuditSnapshots.first { it.name == EMPTY },
        filled,
        filled.withChess("loss", lost(sample, now, "KnightRider99")),
        filled.withChess(LONG, lost(sample, now, "Grandmaster_Wannabe_2024")),
        filled.withChess(
            "big",
            Chess(
                user = sample.user,
                mode = ChessMode.CHESS_MODE_BLITZ,
                rating = 3412,
                best = 3450,
                history = sample.history.map { it + 2200 },
                last = ChessGame(
                    fen = sample.last!!.fen, color = ChessColor.CHESS_COLOR_WHITE, result = ChessResult.CHESS_RESULT_DRAW,
                    ending = ChessEnding.CHESS_ENDING_DRAW,
                    opponent = "Hikaru", opponent_rating = 3398, moves = 312, delta = -100, ended_at = (now - 2.minutes).toWire(),
                ),
            ),
        ),
        filled.withChess(
            "bare",
            Chess(
                user = sample.user,
                mode = ChessMode.CHESS_MODE_BULLET,
                rating = 800,
                last = ChessGame(
                    fen = sample.last!!.fen,
                    color = ChessColor.CHESS_COLOR_WHITE,
                    result = ChessResult.CHESS_RESULT_WIN,
                    ended_at = (now - 1.days).toWire(),
                ),
            ),
        ),
    )
}

internal fun chessTile(name: String, form: Form) = AuditTile(name, widgetOf(WidgetKind.CHESS, form), chessSnapshots(), filledOnly(), StretchedSizes)

internal fun airTile() = ruleSnapshots("air").let {
    AuditTile("air", widgetOf(WidgetKind.AIR, null), listOf(AuditSnapshots.first { s -> s.name == EMPTY }) + it, it.first())
}

internal fun flightTile() = ruleSnapshots("flight").let {
    AuditTile("flight", widgetOf(WidgetKind.FLIGHT, null).copy(flight = AuditFlight), it, it[1])
}

private const val FARTHEST_NEW_YEAR = 2100

private val SeasonMoments = listOf(
    "days" to "2099-12-20T12:00",
    "hours" to "2099-12-31T15:00",
    "one-hour" to "2099-12-31T23:30",
    "keepsake" to "2100-01-02T10:00",
    "five-digit" to "2027-01-01T00:00",
)

internal fun seasonTile(name: String, form: Form): AuditTile {
    val filled = filledOnly()
    val snapshots = SeasonMoments.map { (moment, at) -> filled.copy(name = moment, now = LocalDateTime.parse(at).toInstant(TimeZone.UTC)) }
    val widget = widgetOf(WidgetKind.SEASON, form).copy(season = SeasonTile(SeasonKind.SEASON_KIND_NEW_YEAR, FARTHEST_NEW_YEAR))
    return AuditTile(name, widget, snapshots, snapshots.first())
}

internal fun formTile(name: String, kind: WidgetKind, form: Form) = AuditTile(name, widgetOf(kind, form), listOf(filledOnly()), filledOnly())

private val KnownShapes = listOf(
    TileShape.TILE_SHAPE_ROUNDED,
)

internal val TileShape.wire get() = name.removePrefix("TILE_SHAPE_").lowercase()

@Suppress("ktlint:standard:max-line-length")
internal fun AuditTile.shapes(size: GridSize) = if (size.cols == size.rows && widget.takesShape && widget.kind != WidgetKind.COMPUTER) {
    KnownShapes.filter {
        (it != TileShape.TILE_SHAPE_HEART || widget.copy(place = widget.place?.copy(cols = size.cols, rows = size.rows)).fits(it)) &&
            !retired(widget.kind, widget.forms.firstOrNull(), widget.source, size, it)
    }
} else {
    listOf(TileShape.TILE_SHAPE_ROUNDED)
}

internal val GridSize.label get() = "${cols}x$rows"

internal fun auditTag(tile: AuditTile, size: GridSize, shape: TileShape, snapshot: AuditSnapshot, fontScale: Float) =
    "${tile.name} ${size.label} ${shape.wire} ${snapshot.name} f$fontScale"

private fun auditView(widget: Widget, snapshot: AuditSnapshot): WidgetView {
    widget.battery?.let { battery ->
        val kinds = listOf(DeviceKind.DEVICE_KIND_PHONE, DeviceKind.DEVICE_KIND_LAPTOP, DeviceKind.DEVICE_KIND_TABLET, DeviceKind.DEVICE_KIND_PHONE)
        val names = listOf("Pixel 8", "Laptop", "iPad", "Galaxy A54")
        val rows = battery.devices.mapIndexed { index, id ->
            val reading = snapshot.elements["battery"]?.copy(device = DeviceId(id), observedAt = snapshot.now - 3.hours, stale = snapshot.name == "offline")
            BatteryRow(DeviceLabel(DeviceId(id), kinds[index], DeviceName(snapshot.labels["device"] ?: names[index])), reading)
        }
        val found = rows.mapNotNull { it.element }.associateBy { it.device.bytes.hex() }
        val state = if (found.isEmpty()) WidgetState.Absent else WidgetState.Shown(found, snapshot.now - 3.hours, rows.all { it.offline })
        return WidgetView(widget, state, null, rows)
    }
    val have = snapshot.elements
    val kind = widget.kind
    val form = widget.forms.firstOrNull()
    val vinylOfVideo = kind == WidgetKind.MEDIA && form == Form.FORM_VINYL && have[MEDIA_ELEMENT]?.element?.media?.kind == MediaKind.MEDIA_KIND_VIDEO
    val companions = when (kind) {
        WidgetKind.BATTERY -> listOf("battery")
        WidgetKind.MEASURE -> listOfNotNull(widget.source)
        WidgetKind.GAME -> listOf(GAME_ELEMENT, TIME_ZONE_ELEMENT)
        WidgetKind.WEATHER -> listOf(WEATHER_ELEMENT, TIME_ZONE_ELEMENT)
        WidgetKind.MEDIA -> listOf(MEDIA_ELEMENT).filterNot { vinylOfVideo }
        WidgetKind.CHESS -> listOf(CHESS_ELEMENT)
        WidgetKind.CLOCK -> listOf(TIME_ZONE_ELEMENT)
        WidgetKind.AIR -> listOf(AIR_ELEMENT)
        WidgetKind.COMPUTER -> widget.computer?.elements.orEmpty()
        WidgetKind.PHOTOS -> have.keys.filter { it.startsWith(PHOTO_PREFIX) || it.startsWith(CLIP_PREFIX) }
        else -> emptyList()
    }
    val placeOnly = have[WEATHER_ELEMENT]?.element?.weather?.place?.takeIf { kind == WidgetKind.CLOCK && it.isNotEmpty() }?.let {
        mapOf(WEATHER_ELEMENT to resolved(Element(id = WEATHER_ELEMENT, weather = Weather(place = it))))
    }.orEmpty()
    val picked = companions.mapNotNull { id -> have[id]?.let { id to it } }.toMap() + placeOnly
    val missing = when (kind) {
        WidgetKind.BATTERY -> "battery" !in picked
        WidgetKind.MEASURE -> widget.source != null && picked.isEmpty()
        WidgetKind.GAME -> GAME_ELEMENT !in picked
        WidgetKind.CHESS -> CHESS_ELEMENT !in picked
        WidgetKind.MEDIA -> MEDIA_ELEMENT !in picked
        WidgetKind.CLOCK -> TIME_ZONE_ELEMENT !in picked
        WidgetKind.WEATHER -> form != Form.FORM_MOON && WEATHER_ELEMENT !in picked
        WidgetKind.AIR -> AIR_ELEMENT !in picked
        else -> false
    }
    return WidgetView(
        widget,
        if (missing) WidgetState.Absent else WidgetState.Shown(picked, snapshot.now - 2.hours, offline = snapshot.name == "offline"),
        null,
    )
}

private fun AuditSnapshot.liveFor(kind: WidgetKind): LiveValues? = when (kind) {
    WidgetKind.AIR -> live.refreshed.takeIf { it.isNotEmpty() }?.let { LiveValues(refreshed = it) }
    WidgetKind.FLIGHT -> live.flights.takeIf { it.isNotEmpty() }?.let { LiveValues(flights = it) }
    else -> null
}

@Composable
@Suppress("ktlint:compose:remember-missing-check")
internal fun AuditCell(tile: AuditTile, size: GridSize, shape: TileShape, snapshot: AuditSnapshot, labels: Map<String, String>, cell: Dp, fontScale: Float) {
    val widget = tile.widget.withGridPlace(Place(col = 0, row = 0, cols = size.cols, rows = size.rows)).copy(
        shape = shape,
        label = tile.widget.source?.let { snapshot.labels[it] ?: labels[it] } ?: tile.widget.label,
    )
    val shown = listOf(auditView(widget, snapshot)).visibleTiles(GridKind.DETAIL).firstOrNull() ?: return
    val tag = auditTag(tile, size, shape, snapshot, fontScale)
    CompositionLocalProvider(
        LocalDensity provides Density(LocalDensity.current.density, fontScale),
        LocalNow provides mutableStateOf(snapshot.now),
        *LocalCardAmbient providesWithMedia StillClipsAmbient,
        InlineCloudSprites,
    ) {
        val live = snapshot.liveFor(widget.kind)
        val modifier = Modifier.testTag(tag).size(span(size.cols, cell), span(size.rows, cell))
        WidgetTile(shown.view, snapshot.photoFile, snapshot.clipFile, shown.dimmed, modifier, liveValues = live)
    }
}

internal val AuditSnapshot.overflowsOnPurpose get() = name == LONG || name == EXTREME

internal val AuditTiles by lazy {
    listOf(
        batteryTile(1),
        batteryTile(2),
        batteryTile(3),
        batteryTile(4),
        mediaTile("media-cover", Form.FORM_COVER),
        mediaTile("media-vinyl", Form.FORM_VINYL),
        mediaTile("media-player", Form.FORM_PLAYER),
        valueTile("text-app", Form.FORM_TEXT, "app", ColorRole.COLOR_PRIMARY_CONTAINER),
        valueTile("text-status", Form.FORM_TEXT, "status"),
        valueTile("ring-steps", Form.FORM_RING, "steps", ColorRole.COLOR_SECONDARY_CONTAINER),
        valueTile("ring-sleep", Form.FORM_RING, "sleep", ColorRole.COLOR_SECONDARY_CONTAINER),
        valueTile("since-together", Form.FORM_TIMER, "together", mode = TimeMode.TIME_MODE_SINCE, icon = "favorite"),
        valueTile("text-uptime", Form.FORM_TEXT, "uptime", icon = "power_settings_new"),
        valueTile("since-until", Form.FORM_TIMER, "vacation", mode = TimeMode.TIME_MODE_UNTIL),
        valueTile("clock-until", Form.FORM_CLOCK, "vacation", mode = TimeMode.TIME_MODE_UNTIL),
        valueTile("clock-since", Form.FORM_CLOCK, "together", mode = TimeMode.TIME_MODE_SINCE, icon = "favorite"),
        dateTile("date-until", 30),
        dateTile("date-passed", -3),
        dateTile("date-named", 30, "Отпуск"),
        dateTile("date-long", 30, "День рождения бабушки"),
        dateTile("date-longest", 30, "До конца испытательного срока"),
        weatherTile("weather-temp"),
        weatherTile("weather-moon", Form.FORM_MOON),
        computerTile("computer-two", listOf("cpu", "memory"), listOf(GridSize(2, 1))),
        computerTile("computer-three", listOf("cpu", "memory", "disk"), listOf(GridSize(3, 1))),
        postsTile("photos", clip = false),
        postsTile("clips", clip = true),
        clockTile("clock"),
        clockTile("clock-face", Form.FORM_FACE),
        imageTile("image"),
        chessTile("chess-rating", Form.FORM_RATING),
        airTile(),
        flightTile(),
        seasonTile("season-globe", Form.FORM_GLOBE),
        seasonTile("season-tangerine", Form.FORM_TANGERINE),
        seasonTile("season-fir", Form.FORM_FIR),
        gameTile("game-banner", Form.FORM_BANNER),
    )
}

internal val TilesWithKnownCuts by lazy {
    listOf(
        weatherTile("weather-sky", Form.FORM_SKY),
        weatherTile("weather-sun", Form.FORM_SUN),
    )
}

internal fun auditTile(name: String) = (AuditTiles + TilesWithKnownCuts).first { it.name == name }

private const val CUT_TOLERANCE_PX = 1f

internal fun SemanticsNode.textLayout(): TextLayoutResult? {
    val results = mutableListOf<TextLayoutResult>()
    config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
    return results.firstOrNull()
}

internal fun TextLayoutResult.isCut(): Boolean {
    val paragraph = multiParagraph
    return paragraph.didExceedMaxLines || (0 until lineCount).any(::isLineEllipsized) ||
        lineCount == 1 && paragraph.intrinsics.maxIntrinsicWidth - size.width > CUT_TOLERANCE_PX ||
        paragraph.height - size.height > CUT_TOLERANCE_PX
}
