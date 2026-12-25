package app.fresence.ui.onboarding.sample

import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.DeviceName
import app.fresence.model.DeviceView
import app.fresence.model.ElementId
import app.fresence.model.FlightPhase
import app.fresence.model.FlightView
import app.fresence.model.MemberCard
import app.fresence.model.PersonView
import app.fresence.model.RefreshedFrom
import app.fresence.model.RoomId
import app.fresence.model.withFallback
import fresence.content.v1.AirQuality
import fresence.content.v1.App
import fresence.content.v1.Battery
import fresence.content.v1.Card
import fresence.content.v1.Chess
import fresence.content.v1.ChessColor
import fresence.content.v1.ChessEnding
import fresence.content.v1.ChessGame
import fresence.content.v1.ChessMode
import fresence.content.v1.ChessResult
import fresence.content.v1.Clip
import fresence.content.v1.Color
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Dnd
import fresence.content.v1.Element
import fresence.content.v1.Flight
import fresence.content.v1.Form
import fresence.content.v1.Game
import fresence.content.v1.GameArt
import fresence.content.v1.GameSession
import fresence.content.v1.GameSource
import fresence.content.v1.Incognito
import fresence.content.v1.Layout
import fresence.content.v1.Load
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.Photo
import fresence.content.v1.PhotoMime
import fresence.content.v1.RecentTrack
import fresence.content.v1.Sleep
import fresence.content.v1.Steps
import fresence.content.v1.Storage
import fresence.content.v1.TextValue
import fresence.content.v1.TimeMode
import fresence.content.v1.TimeZone
import fresence.content.v1.Uptime
import fresence.content.v1.Value
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherDay
import fresence.content.v1.WeatherHour
import fresence.content.v1.Widget
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

object Sample {
    const val SERVER = "https://fresence.example"
    const val ME_NAME = "Nika"

    val me = account(1)
    val desktop = device(2)
    val phone = device(3)

    val theo = account(10)
    val theoPc = device(11)
    val theoPhone = device(12)
    val theoSpare = device(13)

    val maya = account(20)
    val mayaLaptop = device(21)
    val mayaPhone = device(22)

    val jonas = account(30)
    val jonasPhone = device(31)

    val ilya = account(40)
    val ilyaPhone = device(41)

    val nora = account(50)
    val noraPhone = device(51)
    val noraTablet = device(52)

    val mira = account(60)

    val anton = account(70)
    val antonPc = device(71)

    val lena = account(80)
    val lenaPhone = device(81)
    val lenaOld = device(82)
    val lenaTablet = device(83)

    val sasha = account(90)
    val pavel = account(100)

    val friends = room(200)
    val weekend = room(201)
    val office = room(202)
    val bookClub = room(203)
    val oldCrew = room(204)

    private fun account(seed: Int) = AccountId(sampleBytes(seed))

    private fun device(seed: Int) = DeviceId(sampleBytes(seed))

    private fun room(seed: Int) = RoomId(sampleBytes(seed))
}

fun deviceEntry(id: DeviceId, name: String, kind: DeviceKind) = Device(device_id = id.bytes, name = name, kind = kind)

class Member(
    val account: AccountId,
    val name: String,
    val devices: List<Device>,
    val active: List<DeviceId>,
    val row: List<Widget>,
    val detail: List<Widget>,
    val elements: Map<DeviceId, List<Element>>,
    val online: Boolean,
    val lastSeen: Instant?,
    val incognito: Incognito? = null,
    val refreshed: Map<ElementId, RefreshedFrom> = emptyMap(),
    val flights: Map<ElementId, FlightView> = emptyMap(),
) {
    fun card(): Card = Card(
        name = name,
        devices = devices,
        incognito = incognito,
        layout = Layout(row = row, detail = detail).withSampleIds(),
    ).withFallback()

    fun memberCard(seq: Long = 1): MemberCard =
        MemberCard(card(), seq, elements.mapValues { (_, list) -> list.associateBy { ElementId(it.id) } }, refreshed = refreshed, flights = flights)

    fun person(): PersonView = PersonView(account, online, lastSeen, 1, deviceViews())

    fun deviceViews(): List<DeviceView> = active.map { id ->
        val device = devices.firstOrNull { it.device_id == id.bytes }
        DeviceView(id, DeviceName(device?.name.orEmpty()), device?.kind ?: DeviceKind.DEVICE_KIND_UNSPECIFIED)
    }
}

private val thumbhash: ByteString = "GAgKDwKPeXetiGach5dpSIaIx_VXj64C".decodeBase64() ?: ByteString.EMPTY

private val ilyaFlight = Flight(callsign = "ZZZ1234", lat_deg = 57.9f, lon_deg = 33.6f, altitude_m = 10_970f, ground_speed_kmh = 790f, track_deg = 320f)

internal val stepsPerHour = listOf(0, 0, 0, 0, 0, 0, 0, 180, 1_420, 260, 120, 90, 310, 980, 240, 160, 420, 2_060)

internal val pastNights = listOf(480, 350, 445, 500, 470, 415, 520, 455, 400)

internal val ratingHistory = listOf(1217, 1226, 1236, 1245, 1254, 1246, 1254, 1246, 1238, 1239, 1248, 1257, 1249, 1241, 1250, 1243, 1251, 1245, 1253, 1245)

fun weatherOf(now: Instant, place: String, temp: Float, condition: WeatherCondition) = Weather(
    place = place,
    hours = (1..6).map { WeatherHour(at = wire(now + it.hours), temp_c = temp - it / 2f, condition = condition) },
    days = listOf(WeatherDay(sunrise = wire(now - 5.hours), sunset = wire(now + 7.hours))),
)

fun photoElement(s: Stamp, now: Instant, seed: Int, image: SampleImage, postedAgo: Duration, left: Duration, notifyAgo: Duration? = null): Element {
    val id = sampleMediaId(SampleImages.photos.indexOf(image), seed)
    val photo = Photo(
        media_id = id.bytes,
        key = sampleBytes(seed),
        mime = PhotoMime.PHOTO_MIME_JPEG,
        width = image.width,
        height = image.height,
        expires_at = wire(now + left),
        notify_at = notifyAgo?.let { wire(now - it) },
        posted_at = wire(now - postedAgo),
    )
    return s.element("photo:" + id.bytes.hex(), postedAgo, Element(photo = photo), postedAgo + left)
}

fun clipElement(s: Stamp, now: Instant, seed: Int, postedAgo: Duration, left: Duration): Element {
    val id = sampleMediaId(0, seed)
    val clip = Clip(
        media_id = id.bytes,
        key = sampleBytes(seed),
        expires_at = wire(now + left),
        thumbhash = thumbhash,
        posted_at = wire(now - postedAgo),
    )
    return s.element("clip:" + id.bytes.hex(), postedAgo, Element(clip = clip), postedAgo + left)
}

fun track(now: Instant) = Media(
    kind = MediaKind.MEDIA_KIND_MUSIC,
    playing = true,
    title = "Last Tram Aquarium",
    artist = "Glasswing Depot",
    album = "Night Timetable",
    art_url = SampleImages.albumArt.uri,
    player = "spotify",
    length = wire(243.seconds),
    position = wire(81.seconds),
    position_at = wire(now),
    recent = listOf(
        RecentTrack(title = "Thirteen Umbrellas", artist = "Cobalt Teaspoon", art_url = SampleImages.trackArt.uri, ended_at = wire(now - 6.minutes)),
        RecentTrack(title = "Fogged Window", artist = "Glasswing Depot", ended_at = wire(now - 14.minutes)),
    ),
)

private const val MOTHWICK = "Mothwick"

private val MothwickArt = GameArt(
    header_ = SampleImages.mothwickHeader.uri,
    hero = SampleImages.mothwickHero.uri,
    logo = SampleImages.mothwickLogo.uri,
    cover = SampleImages.mothwickCover.uri,
)

fun game(now: Instant, playing: Duration = 67.minutes, title: String = MOTHWICK, id: String = "mothwick", art: GameArt = MothwickArt) = Game(
    name = title,
    source = GameSource.GAME_SOURCE_STEAM,
    id = id,
    started_at = wire(now - playing),
    art = art,
    today = listOf(
        GameSession(name = title, started_at = wire(now - 4.hours), ended_at = wire(now - 3.hours - 15.minutes)),
        GameSession(name = title, started_at = wire(now - playing)),
    ),
)

fun chess(now: Instant, history: List<Int> = ratingHistory) = Chess(
    user = "pawnstorm",
    mode = ChessMode.CHESS_MODE_RAPID,
    rating = 1225,
    best = 1272,
    history = history,
    last = ChessGame(
        fen = "r7/p7/R5p1/2R2b2/kB6/5P2/P1N1r1PP/6K1 b - - 0 31",
        color = ChessColor.CHESS_COLOR_WHITE,
        result = ChessResult.CHESS_RESULT_WIN,
        ending = ChessEnding.CHESS_ENDING_CHECKMATE,
        opponent = "rookie42",
        opponent_rating = 1283,
        moves = 31,
        delta = 23,
        ended_at = wire(now - 25.minutes),
    ),
)

fun myElements(now: Instant, photoInRoom: Boolean): Map<DeviceId, List<Element>> {
    val s = Stamp(now)
    val desktop = listOf(
        s.element("cpu", 20.seconds, Element(load = Load(fraction = 0.23f))),
        s.element("memory", 20.seconds, Element(storage = Storage(used_bytes = 20_937_965_158, total_bytes = 34_359_738_368))),
        s.element("disk", 5.minutes, Element(storage = Storage(used_bytes = 240_000_000_000, total_bytes = 500_000_000_000))),
        s.element("uptime", 20.seconds, Element(uptime = Uptime(since = wire(now - 5.hours - 12.minutes)))),
        s.element("media", 10.seconds, Element(media = track(now))),
        s.element("cmd_vpn", 30.seconds, Element(value_ = Value(text = TextValue(text = "On", subtext = "WireGuard"))), 3.minutes),
    )
    val phone = listOfNotNull(
        s.element("battery", 1.minutes, Element(battery = Battery(level = 0.81f))),
        s.element("weather", 10.minutes, Element(weather = weatherOf(now, "Londinium", 12f, WeatherCondition.WEATHER_CONDITION_PARTLY))),
        s.element("steps", 5.minutes, Element(steps = Steps(count = 6240, goal = 8000, per_hour = stepsPerHour))),
        s.element("sleep", 2.hours, Element(sleep = Sleep(duration = wire(8.hours + 23.minutes), past_minutes = pastNights))),
        s.element("app", 30.seconds, Element(app = App(name = "Telegrom"))),
        s.element("time_zone", 1.minutes, Element(time_zone = TimeZone(utc_offset_s = 0))),
        if (photoInRoom) photoElement(s, now, 40, SampleImages.cat, 20.minutes, 10.hours, notifyAgo = 19.minutes) else null,
        if (photoInRoom) photoElement(s, now, 48, SampleImages.mountains, 3.hours, 4.hours) else null,
    )
    return mapOf(Sample.desktop to desktop, Sample.phone to phone)
}

fun theo(now: Instant): Member {
    val s = Stamp(now)
    return Member(
        account = Sample.theo,
        name = "Theo",
        devices = listOf(
            deviceEntry(Sample.theoPc, "Gaming PC", DeviceKind.DEVICE_KIND_DESKTOP),
            deviceEntry(Sample.theoPhone, "Pixel 8", DeviceKind.DEVICE_KIND_PHONE),
            deviceEntry(Sample.theoSpare, "Galaxy S", DeviceKind.DEVICE_KIND_PHONE),
        ),
        active = listOf(Sample.theoPc, Sample.theoPhone, Sample.theoSpare),
        row = listOf(
            gameTile(place(0, 0, 3, 1)),
            batteryTile(Sample.theoPhone, place(3, 0, 1, 1), Look(Color.COLOR_SECONDARY_CONTAINER)),
        ),
        detail = listOf(
            computerTile(Sample.theoPc, listOf("cpu", "memory"), place(0, 0, 2, 1)),
            batteryTile(Sample.theoSpare, place(2, 0, 1, 1)),
            measure("steps", place(3, 0, 1, 1), Look(Color.COLOR_TERTIARY_CONTAINER, form = Form.FORM_RING)),
            chessTile(place(0, 1, 2, 2)),
            clockTile(place(2, 1, 2, 1)),
            textTile("Squad night", "Back after midnight", place(2, 2, 2, 1)),
        ),
        elements = mapOf(
            Sample.theoPc to listOf(
                s.element("game", 15.seconds, Element(game = game(now))),
                s.element("cpu", 15.seconds, Element(load = Load(fraction = 0.64f))),
                s.element("memory", 15.seconds, Element(storage = Storage(used_bytes = 22_000_000_000, total_bytes = 32_000_000_000))),
                s.element("chess", 10.minutes, Element(chess = chess(now))),
                s.element("time_zone", 1.minutes, Element(time_zone = TimeZone(utc_offset_s = 3600))),
            ),
            Sample.theoPhone to listOf(
                s.element("battery", 2.minutes, Element(battery = Battery(level = 0.34f, charging = true))),
                s.element("steps", 5.minutes, Element(steps = Steps(count = 3100, goal = 8000, per_hour = stepsPerHour))),
            ),
            Sample.theoSpare to listOf(
                s.element("battery", 4.minutes, Element(battery = Battery(level = 0.82f))),
            ),
        ),
        online = true,
        lastSeen = now - 5.seconds,
    )
}

fun maya(now: Instant, small: Boolean = false): Member {
    val s = Stamp(now)
    return Member(
        account = Sample.maya,
        name = "Maya",
        devices = listOf(
            deviceEntry(Sample.mayaLaptop, "MacBook", DeviceKind.DEVICE_KIND_LAPTOP),
            deviceEntry(Sample.mayaPhone, "iPhone", DeviceKind.DEVICE_KIND_PHONE),
        ),
        active = listOf(Sample.mayaLaptop, Sample.mayaPhone),
        row = if (small) {
            listOf(batteryTile(Sample.mayaPhone, place(0, 0, 1, 1)), mediaTile(place(1, 0, 2, 1), Look(form = Form.FORM_COVER)))
        } else {
            listOf(
                mediaTile(place(0, 0, 2, 1), Look(form = Form.FORM_VINYL)),
                measure("app", place(2, 0, 2, 1), Look(Color.COLOR_TERTIARY_CONTAINER, form = Form.FORM_TEXT, icon = "palette")),
            )
        },
        detail = if (small) {
            emptyList()
        } else {
            listOf(
                weatherTile(place(0, 0, 2, 2)),
                imageTile(SampleImages.ferrisWheel.uri, place(2, 0, 2, 2)),
                photosTile(place(1, 2, 2, 2)),
            )
        },
        elements = mapOf(
            Sample.mayaLaptop to listOfNotNull(
                s.element(
                    "media",
                    3.seconds,
                    Element(media = track(now).copy(title = "Thirteen Umbrellas", artist = "Cobalt Teaspoon", art_url = SampleImages.trackArt.uri)),
                ),
                s.element("app", 20.seconds, Element(app = App(name = "Figmo"))),
                s.element("weather", 5.minutes, Element(weather = weatherOf(now, "Reykjanik", -7f, WeatherCondition.WEATHER_CONDITION_SNOW))),
                photoElement(s, now, 41, SampleImages.mountains, 90.minutes, 6.hours),
                photoElement(s, now, 42, SampleImages.ferrisWheel, 30.minutes, 9.hours),
                clipElement(s, now, 43, 12.minutes, 18.hours),
            ),
            Sample.mayaPhone to listOf(s.element("battery", 40.seconds, Element(battery = Battery(level = 0.57f)))),
        ),
        online = true,
        lastSeen = now - 2.seconds,
    )
}

fun jonas(now: Instant): Member {
    val s = Stamp(now)
    return Member(
        account = Sample.jonas,
        name = "Jonas",
        devices = listOf(deviceEntry(Sample.jonasPhone, "Pixel", DeviceKind.DEVICE_KIND_PHONE)),
        active = listOf(Sample.jonasPhone),
        row = listOf(batteryTile(Sample.jonasPhone, place(0, 0, 1, 1))),
        detail = emptyList(),
        elements = mapOf(Sample.jonasPhone to listOf(s.element("battery", 1.minutes, Element(battery = Battery(level = 0.9f))))),
        online = true,
        lastSeen = now - 8.seconds,
        incognito = Incognito(note = "In class", until = wire(now + 50.minutes)),
    )
}

fun ilya(now: Instant): Member {
    val s = Stamp(now)
    return Member(
        account = Sample.ilya,
        name = "Ilya",
        devices = listOf(deviceEntry(Sample.ilyaPhone, "Phone", DeviceKind.DEVICE_KIND_PHONE)),
        active = listOf(Sample.ilyaPhone),
        row = listOf(
            batteryTile(Sample.ilyaPhone, place(0, 0, 1, 1)),
            measure("app", place(1, 0, 2, 1), Look(Color.COLOR_PRIMARY_CONTAINER, form = Form.FORM_TEXT)),
            measure("steps", place(3, 0, 1, 1), Look(form = Form.FORM_RING)),
        ),
        detail = listOf(
            mediaTile(place(0, 0, 2, 1)),
            weatherTile(place(0, 1, 2, 2)),
            measure("sleep", place(2, 1, 2, 1), Look(form = Form.FORM_RING, icon = "bedtime")),
            chessTile(place(2, 2, 2, 1), Look(form = Form.FORM_RATING)),
            airTile(place(2, 0, 2, 1)),
            flightTile(place(0, 3, 4, 1), dateOf(now)),
        ),
        refreshed = mapOf(ElementId("air") to RefreshedFrom(Sample.maya, now - 25.minutes)),
        flights = mapOf(ElementId("flight") to FlightView(FlightPhase.InAir, eta = 90.minutes, lastSeen = now - 10.minutes, progress = 0.45f)),
        elements = mapOf(
            Sample.ilyaPhone to listOf(
                s.element(
                    "air",
                    25.minutes,
                    Element(air = AirQuality(us_aqi = 42, main_pollutant = "p2", lat_e1 = 563, lon_e1 = 440, city = "Nizhny Newgrad")),
                ),
                s.element("flight", 10.minutes, Element(flight = ilyaFlight)),
                s.element("battery", 3.hours, Element(battery = Battery(level = 0.23f))),
                s.element("app", 3.hours, Element(app = App(name = "Mapz"))),
                s.element("steps", 3.hours, Element(steps = Steps(count = 5200, goal = 8000))),
                s.element("media", 30.hours, Element(media = track(now).copy(playing = false))),
                s.element("weather", 3.hours, Element(weather = weatherOf(now, "Nizhny Newgrad", 24f, WeatherCondition.WEATHER_CONDITION_CLEAR))),
                photoElement(s, now, 44, SampleImages.ferrisWheel, 40.minutes, 8.hours),
                photoElement(s, now, 47, SampleImages.mountains, 2.hours, 5.hours),
            ),
        ),
        online = false,
        lastSeen = now - 3.hours,
    )
}

fun nora(now: Instant): Member {
    val s = Stamp(now)
    return Member(
        account = Sample.nora,
        name = "Nora",
        devices = listOf(
            deviceEntry(Sample.noraPhone, "Phone", DeviceKind.DEVICE_KIND_PHONE),
            deviceEntry(Sample.noraTablet, "Tablet", DeviceKind.DEVICE_KIND_TABLET),
        ),
        active = listOf(Sample.noraPhone, Sample.noraTablet),
        row = listOf(
            batteryTile(Sample.noraPhone, place(0, 0, 2, 1), Look(Color.COLOR_TERTIARY_CONTAINER), others = listOf(Sample.noraTablet)),
            measure("steps", place(2, 0, 1, 1), Look(form = Form.FORM_RING), mode = TimeMode.TIME_MODE_AUTO),
        ),
        detail = listOf(
            photosTile(place(1, 0, 2, 2)),
        ),
        elements = mapOf(
            Sample.noraPhone to listOfNotNull(
                s.element("battery", 1.minutes, Element(battery = Battery(level = 0.67f))),
                s.element("dnd", 1.minutes, Element(dnd = Dnd())),
                s.element("steps", 10.minutes, Element(steps = Steps(count = 8400, goal = 8000, per_hour = stepsPerHour))),
                clipElement(s, now, 45, 25.minutes, 19.hours),
                photoElement(s, now, 46, SampleImages.cat, 50.minutes, 7.hours),
            ),
            Sample.noraTablet to listOf(s.element("battery", 2.minutes, Element(battery = Battery(level = 0.31f, charging = true)))),
        ),
        online = true,
        lastSeen = now - 9.seconds,
    )
}

fun anton(now: Instant): Member {
    val s = Stamp(now)
    return Member(
        account = Sample.anton,
        name = "Anton",
        devices = listOf(deviceEntry(Sample.antonPc, "Office PC", DeviceKind.DEVICE_KIND_DESKTOP)),
        active = listOf(Sample.antonPc),
        row = listOf(
            computerTile(Sample.antonPc, listOf("cpu", "disk"), place(0, 0, 2, 1)),
            measure("uptime", place(2, 0, 2, 1), Look(Color.COLOR_PRIMARY_CONTAINER, form = Form.FORM_TEXT, icon = "power_settings_new")),
        ),
        detail = emptyList(),
        elements = mapOf(
            Sample.antonPc to listOf(
                s.element("cpu", 20.seconds, Element(load = Load(fraction = 0.41f))),
                s.element("memory", 20.seconds, Element(storage = Storage(used_bytes = 12_000_000_000, total_bytes = 32_000_000_000))),
                s.element("disk", 20.minutes, Element(storage = Storage(used_bytes = 610_000_000_000, total_bytes = 1_000_000_000_000))),
                s.element("uptime", 20.seconds, Element(uptime = Uptime(since = wire(now - 2.days)))),
            ),
        ),
        online = true,
        lastSeen = now - 20.seconds,
    )
}

fun lena(now: Instant): Member {
    val s = Stamp(now)
    return Member(
        account = Sample.lena,
        name = "Lena",
        devices = listOf(
            deviceEntry(Sample.lenaPhone, "Phone", DeviceKind.DEVICE_KIND_PHONE),
            deviceEntry(Sample.lenaOld, "Old phone", DeviceKind.DEVICE_KIND_PHONE),
        ),
        active = listOf(Sample.lenaPhone, Sample.lenaTablet),
        row = listOf(clockTile(place(0, 0, 2, 1)), batteryTile(Sample.lenaPhone, place(2, 0, 1, 1))),
        detail = listOf(
            batteryTile(Sample.lenaOld, place(0, 0, 1, 1)),
            batteryTile(Sample.lenaTablet, place(1, 0, 1, 1)),
            unknownTile(place(2, 0, 1, 1)),
        ),
        elements = mapOf(
            Sample.lenaPhone to listOf(
                s.element("time_zone", 1.minutes, Element(time_zone = TimeZone(utc_offset_s = 7200))),
                s.element("battery", 1.minutes, Element(battery = Battery(level = 0.45f))),
            ),
        ),
        online = true,
        lastSeen = now - 4.seconds,
    )
}

fun newcomer(now: Instant, account: AccountId, name: String): Member {
    val s = Stamp(now)
    val device = DeviceId(account.bytes)
    return Member(
        account = account,
        name = name,
        devices = listOf(deviceEntry(device, "Phone", DeviceKind.DEVICE_KIND_PHONE)),
        active = listOf(device),
        row = listOf(batteryTile(device, place(0, 0, 1, 1)), measure("app", place(1, 0, 2, 1), Look(form = Form.FORM_TEXT))),
        detail = emptyList(),
        elements = mapOf(
            device to listOf(
                s.element("battery", 10.seconds, Element(battery = Battery(level = 0.7f))),
                s.element("app", 10.seconds, Element(app = App(name = "Notes"))),
            ),
        ),
        online = true,
        lastSeen = now,
    )
}
