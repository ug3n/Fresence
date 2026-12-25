package app.fresence.ui.onboarding

import app.fresence.model.AppModel
import app.fresence.model.DeviceName
import app.fresence.model.DeviceView
import app.fresence.model.ElementId
import app.fresence.model.FlightPhase
import app.fresence.model.FlightView
import app.fresence.model.Me
import app.fresence.model.MemberCard
import app.fresence.model.cardFor
import app.fresence.model.withFallback
import app.fresence.ui.onboarding.sample.Look
import app.fresence.ui.onboarding.sample.Member
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.SampleImage
import app.fresence.ui.onboarding.sample.SampleImages
import app.fresence.ui.onboarding.sample.Stamp
import app.fresence.ui.onboarding.sample.airTile
import app.fresence.ui.onboarding.sample.batteryTile
import app.fresence.ui.onboarding.sample.byId
import app.fresence.ui.onboarding.sample.clipElement
import app.fresence.ui.onboarding.sample.computerTile
import app.fresence.ui.onboarding.sample.dateOf
import app.fresence.ui.onboarding.sample.deviceEntry
import app.fresence.ui.onboarding.sample.firstHomeStickerFeed
import app.fresence.ui.onboarding.sample.flightTile
import app.fresence.ui.onboarding.sample.game
import app.fresence.ui.onboarding.sample.gameTile
import app.fresence.ui.onboarding.sample.imageTile
import app.fresence.ui.onboarding.sample.measure
import app.fresence.ui.onboarding.sample.mediaTile
import app.fresence.ui.onboarding.sample.photoElement
import app.fresence.ui.onboarding.sample.photosTile
import app.fresence.ui.onboarding.sample.place
import app.fresence.ui.onboarding.sample.ref
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.onboarding.sample.track
import app.fresence.ui.onboarding.sample.weatherOf
import app.fresence.ui.onboarding.sample.weatherTile
import app.fresence.ui.onboarding.sample.wire
import fresence.content.v1.AirQuality
import fresence.content.v1.App
import fresence.content.v1.Background
import fresence.content.v1.Battery
import fresence.content.v1.Card
import fresence.content.v1.Color
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.Flight
import fresence.content.v1.Form
import fresence.content.v1.Incognito
import fresence.content.v1.Layout
import fresence.content.v1.Load
import fresence.content.v1.Place
import fresence.content.v1.Storage
import fresence.content.v1.TimeZone
import fresence.content.v1.WeatherCondition
import fresence.content.v1.Widget
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private fun Widget.over(background: Background) = copy(background = background)

private fun ilyaFlight(now: Instant, at: Place) =
    flightTile(at, dateOf(now)).let { it.copy(flight = it.flight?.copy(flight_number = "ZZ1951", origin = "QVO", destination = "QOJ")) }

private fun flightView(now: Instant, step: Int): FlightView {
    val lastSeen = now - 2.minutes
    if (step == SampleTimeline.FLIGHT_STEPS - 1) return FlightView(FlightPhase.Landed, eta = null, lastSeen = lastSeen, progress = 1f)
    return FlightView(FlightPhase.InAir, eta = (40 - 3 * step).minutes, lastSeen = lastSeen, progress = 0.7f + 0.02f * step)
}

class SampleTimeline(since: Duration) {
    val elapsed: Duration = since.coerceAtLeast(Duration.ZERO)

    enum class Kind { MayaBattery, MatchEnds, MatchStarts, IlyaFlight, IlyaPhoto, MayaTrack, MayaAir, MayaAway, MayaBack }

    data class Charge(val level: Float, val charging: Boolean)

    private class Beat(val at: Duration, val kind: Kind)

    val changes: Long = Kind.entries.sumOf { count(it) }

    val matching: Boolean get() = count(Kind.MatchEnds) == count(Kind.MatchStarts)

    val matchTime: Duration get() = lastAt(Kind.MatchStarts)?.let { elapsed - it } ?: (OPENING_MATCH + elapsed)

    val musicTime: Duration get() = MUSIC_LEAD + (elapsed - checkNotNull(lastAt(Kind.MatchEnds)))

    val laptop: Charge get() = charge(count(Kind.MayaBattery), LAPTOP_PEAK, plugged = { it == 0 || it > BATTERY_STEPS })

    class Post(val seed: Int, val image: SampleImage, val clip: Boolean, val ago: Duration)

    val ilyaPosts: List<Post>
        get() {
            val made = count(Kind.IlyaPhoto)
            val arrived = (maxOf(0L, made - POSTS_SHOWN)..<made).map { n ->
                val clip = n % POST_CYCLE == 1L
                val image = if (clip) {
                    SampleImages.clip
                } else if (n % POST_CYCLE == 0L) {
                    SampleImages.mountains
                } else {
                    SampleImages.cat
                }
                Post(FIRST_POST_SEED + n.toInt(), image, clip, elapsed - nth(Kind.IlyaPhoto, n))
            }
            val opening = Post(OPENING_POST_SEED, SampleImages.cat, clip = false, ago = OPENING_POST_AGO + elapsed)
            return (listOf(opening) + arrived).takeLast(POSTS_SHOWN).asReversed()
        }

    val flightStep: Int get() = (count(Kind.IlyaFlight) % FLIGHT_STEPS).toInt()

    val mayaSecondTrack: Boolean get() = count(Kind.MayaTrack) % 2 == 1L

    val mayaPosition: Duration
        get() = lastAt(Kind.MayaTrack)?.let { TRACK_START + (elapsed - it) } ?: (OPENING_POSITION + elapsed)

    val airIsClean: Boolean get() = count(Kind.MayaAir) % 2 == 1L

    val away: Boolean get() = count(Kind.MayaAway) > count(Kind.MayaBack)

    fun count(kind: Kind): Long {
        val beats = BEATS.filter { it.kind == kind }
        val laps = elapsed.inWholeMilliseconds / LAP.inWholeMilliseconds
        val inLap = elapsed - LAP * laps.toInt()
        return laps * beats.size + beats.count { it.at <= inLap }
    }

    private fun lastAt(kind: Kind): Duration? {
        val n = count(kind) - 1
        return if (n < 0) null else nth(kind, n)
    }

    private fun nth(kind: Kind, n: Long): Duration {
        val beats = BEATS.filter { it.kind == kind }
        return LAP * (n / beats.size).toInt() + beats[(n % beats.size).toInt()].at
    }

    private fun charge(count: Long, peak: Float, plugged: (Int) -> Boolean): Charge {
        val phase = (count % (2 * BATTERY_STEPS)).toInt()
        val drained = if (phase <= BATTERY_STEPS) phase else 2 * BATTERY_STEPS - phase
        return Charge(peak - BATTERY_STEP * drained, plugged(phase))
    }

    companion object {
        val LAP = 480.seconds
        const val FLIGHT_STEPS = 12
        const val POSTS_SHOWN = 3
        private const val POST_CYCLE = 3L
        private const val OPENING_POST_SEED = 99
        private const val FIRST_POST_SEED = 100
        private val OPENING_POST_AGO = 40.minutes
        val POST_LIFE = 24.hours
        const val BATTERY_STEPS = 4
        private const val BATTERY_STEP = 0.01f
        private const val LAPTOP_PEAK = 0.34f
        private val OPENING_MATCH = 67.minutes
        private val OPENING_POSITION = 81.seconds
        private val TRACK_START = 10.seconds
        private val MUSIC_LEAD = 5.seconds

        private val BEATS = listOf(
            Beat(30.seconds, Kind.MayaBattery),
            Beat(65.seconds, Kind.MayaTrack),
            Beat(105.seconds, Kind.IlyaFlight),
            Beat(150.seconds, Kind.MatchEnds),
            Beat(190.seconds, Kind.MayaAir),
            Beat(225.seconds, Kind.IlyaPhoto),
            Beat(270.seconds, Kind.MayaAway),
            Beat(300.seconds, Kind.MatchStarts),
            Beat(340.seconds, Kind.MayaBattery),
            Beat(375.seconds, Kind.MayaBack),
            Beat(410.seconds, Kind.MayaTrack),
            Beat(450.seconds, Kind.IlyaFlight),
        )

        val Still = SampleTimeline(Duration.ZERO)
    }
}

fun firstHomeModel(now: Instant, time: SampleTimeline = SampleTimeline.Still): AppModel {
    val sample = sampleModel(now)
    val cast = listOf(firstTheo(now, time), firstIlya(now, time), firstMaya(now, time))
    val room = sample.rooms.first { it.id == Sample.friends }
    val members = room.members.associateBy { it.account }
    val ordered = listOf(Sample.me) + cast.map { it.account }
    val mine = sample.cards.getValue(Sample.friends).filterKeys { it == Sample.me }
    return sample.copy(
        rooms = sample.rooms.map { if (it.id == Sample.friends) it.copy(members = ordered.map { account -> members.getValue(account) }) else it },
        cards = sample.cards + (Sample.friends to mine + cast.associate { it.account to it.memberCard() }),
        people = sample.people + cast.associate { it.account to it.person() },
        feed = sample.feed + (Sample.friends to firstHomeStickerFeed(now)),
    )
}

fun firstHomeOwn(model: AppModel, layout: Layout, now: Instant): AppModel {
    val s = Stamp(now)
    val me = checkNotNull(model.me)
    val phone = deviceEntry(Sample.phone, "Pixel 8", DeviceKind.DEVICE_KIND_PHONE)
    val content = me.content.copy(
        main_card = Card(name = Sample.ME_NAME, layout = layout),
        room_cards = emptyMap(),
        devices = listOf(phone),
    )
    val elements = mapOf(
        Sample.phone to listOf(
            s.element("battery", 20.seconds, Element(battery = Battery(level = 0.64f))),
            s.element("weather", 10.minutes, Element(weather = weatherOf(now, "Londinium", 12f, WeatherCondition.WEATHER_CONDITION_PARTLY))),
            s.element("media", 5.seconds, Element(media = track(now))),
            s.element("time_zone", 1.minutes, Element(time_zone = TimeZone(utc_offset_s = 0))),
        ),
    ).byId()
    val own = MemberCard(cardFor(content, Sample.friends).withFallback(), 7, elements)
    return model.copy(
        me = Me(
            account = me.account,
            device = Sample.phone,
            devices = listOf(DeviceView(Sample.phone, DeviceName(phone.name), phone.kind)),
            content = content,
            contentSeq = me.contentSeq,
            incognito = null,
        ),
        cards = model.cards + (Sample.friends to (model.cards.getValue(Sample.friends) + (Sample.me to own))),
    )
}

fun firstTheo(now: Instant, time: SampleTimeline = SampleTimeline.Still): Member {
    val s = Stamp(now)
    val pc = if (time.matching) {
        s.element("game", 10.seconds, Element(game = game(now, time.matchTime)))
    } else {
        s.element("media", 3.seconds, Element(media = track(now).copy(position = wire(time.musicTime))))
    }
    return Member(
        account = Sample.theo,
        name = "Theo",
        devices = listOf(deviceEntry(Sample.theoPc, "Gaming PC", DeviceKind.DEVICE_KIND_DESKTOP)),
        active = listOf(Sample.theoPc),
        row = listOf(if (time.matching) gameTile(place(0, 0, 4, 1)) else mediaTile(place(0, 0, 4, 1))),
        detail = listOf(
            computerTile(Sample.theoPc, listOf("cpu", "memory"), place(0, 0, 2, 1)),
            measure("app", place(2, 0, 2, 1), Look(Color.COLOR_TERTIARY_CONTAINER, form = Form.FORM_TEXT, icon = "headset_mic")),
        ),
        elements = mapOf(
            Sample.theoPc to listOf(
                pc,
                s.element("app", 10.seconds, Element(app = App(name = "Discard"))),
                s.element("cpu", 15.seconds, Element(load = Load(fraction = 0.78f))),
                s.element("memory", 15.seconds, Element(storage = Storage(used_bytes = 22_000_000_000, total_bytes = 32_000_000_000))),
            ),
        ),
        online = true,
        lastSeen = now - 5.seconds,
    )
}

fun firstIlya(now: Instant, time: SampleTimeline = SampleTimeline.Still): Member {
    val s = Stamp(now)
    val flight = Flight(callsign = "AFL1951", lat_deg = 56.2f, lon_deg = 42.1f, altitude_m = 7_600f, ground_speed_kmh = 690f, track_deg = 80f)
    return Member(
        account = Sample.ilya,
        name = "Ilya",
        devices = listOf(deviceEntry(Sample.ilyaPhone, "Tablet", DeviceKind.DEVICE_KIND_TABLET)),
        active = listOf(Sample.ilyaPhone),
        row = listOf(ilyaFlight(now, place(0, 0, 2, 1)), weatherTile(place(2, 0, 2, 1))),
        detail = listOf(photosTile(place(0, 0, 2, 2)), imageTile(SampleImages.ferrisWheel.uri, place(2, 0, 2, 2))),
        flights = mapOf(ElementId("flight") to flightView(now, time.flightStep)),
        elements = mapOf(
            Sample.ilyaPhone to listOf(
                s.element("weather", 5.minutes, Element(weather = weatherOf(now, "Nizhny Newgrad", 24f, WeatherCondition.WEATHER_CONDITION_CLEAR))),
                s.element("flight", 2.minutes, Element(flight = flight)),
            ) + time.ilyaPosts.map { it.element(s, now) },
        ),
        online = true,
        lastSeen = now - 7.seconds,
    )
}

fun firstMaya(now: Instant, time: SampleTimeline = SampleTimeline.Still): Member {
    val s = Stamp(now)
    val aqi = if (time.airIsClean) 92 else 168
    val laptop = time.laptop
    val playing = if (time.mayaSecondTrack) {
        track(now).copy(length = wire(SECOND_TRACK_LENGTH), position = wire(time.mayaPosition))
    } else {
        track(now).copy(title = "Thirteen Umbrellas", artist = "Cobalt Teaspoon", art_url = SampleImages.trackArt.uri, position = wire(time.mayaPosition))
    }
    return Member(
        account = Sample.maya,
        name = "Maya",
        devices = listOf(deviceEntry(Sample.mayaLaptop, "MacBook", DeviceKind.DEVICE_KIND_LAPTOP)),
        active = listOf(Sample.mayaLaptop),
        row = listOf(
            mediaTile(place(0, 0, 2, 1), Look(form = Form.FORM_COVER)).over(Background(element = ref("media"))),
            airTile(place(2, 0, 2, 1)),
        ),
        detail = listOf(
            measure("app", place(0, 0, 2, 1), Look(Color.COLOR_TERTIARY_CONTAINER, form = Form.FORM_TEXT, icon = "palette")),
            batteryTile(Sample.mayaLaptop, place(2, 0, 2, 1), Look()),
        ),
        elements = mapOf(
            Sample.mayaLaptop to listOf(
                s.element("media", 3.seconds, Element(media = playing)),
                s.element("app", 20.seconds, Element(app = App(name = "Figmo"))),
                s.element("air", 20.minutes, Element(air = AirQuality(us_aqi = aqi, main_pollutant = "p2", lat_e1 = 501, lon_e1 = 199, city = "Krakow"))),
                s.element("battery", 2.minutes, Element(battery = Battery(level = laptop.level, charging = laptop.charging))),
            ),
        ),
        online = true,
        lastSeen = now - 2.seconds,
        incognito = Incognito(until = wire(now + 1.hours)).takeIf { time.away },
    )
}

private fun SampleTimeline.Post.element(s: Stamp, now: Instant): Element {
    val left = SampleTimeline.POST_LIFE - ago
    return if (clip) clipElement(s, now, seed, ago, left) else photoElement(s, now, seed, image, ago, left)
}

private val SECOND_TRACK_LENGTH = 370.seconds
