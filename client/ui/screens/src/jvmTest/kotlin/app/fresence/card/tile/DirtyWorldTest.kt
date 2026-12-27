package app.fresence.card.tile

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.cellSize
import app.fresence.card.geometry.span
import app.fresence.card.grid.CardGrid
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.model.toWire
import app.fresence.ui.app.ColdCache
import app.fresence.uikit.ddmin
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Background
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.MediaTile
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherHour
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import fresence.content.v1.Place as WirePlace

private const val BENCH_DENSITY = 1f
private const val PHONE_WIDTH_DP = 360
private const val SETTLE_MS = 1600L
private const val AWAY_MS = 300_000L
private const val HALF_HOUR_MS = 1_800_000L
private const val CLOCK_STOPS_MS = 3000L
private const val LATER_FRAMES = 45
private const val CUT_STEP = 0.12f
private const val JERK_STEP = 0.02f
private const val SPINNING_JERK_STEP = 0.085f
private const val JERK_RATIO = 4f
private const val JERK_FRAMES = 6
private const val FLASH_STEP = 0.01f
private const val FLASH_RATIO = 3f
private const val STALL_SHARE = 0.8f
private const val OFF_SHARE = 200
private const val OFF_CHANNEL = 24
private const val FULL_CHANNEL = 255f
private const val EVENTS = 5
private const val RESIZED_STEP = 0.05f
private const val DRAG_FRAMES = 14
private const val DRAG_MS = DRAG_FRAMES * STRESS_FRAME_MS
private const val QUIET_MS = 2400L
private const val MEDIA_REF = "media"
private const val WEATHER_REF = "weather"

private const val NO_CUT = "no frame replaces the tile at once"
private const val NO_JERK = "no single frame moves far more than the frames around it"
private const val NO_FLASH = "no single frame shows what the frames around it do not"
private const val STALL = "a late frame does not end a change at once"
private const val STILL = "what did not change for the user stays as it is"
private const val RESIZED = "a tile of a new size is whole at once"
private val Rules = listOf(NO_CUT, NO_JERK, NO_FLASH, STALL, STILL, RESIZED)

private val Widths = listOf(330, 360, 412)
private const val KIND_STATES = 4

private val Seeds = 1..(System.getProperty("fresence.chaos.seeds")?.toInt() ?: 2)

private sealed interface Dirt {
    val wait: Long

    data class Change(override val wait: Long, val to: Int, val coverLate: Long) : Dirt

    data class Again(override val wait: Long) : Dirt

    data class Readdressed(override val wait: Long) : Dirt

    data class Lost(override val wait: Long, val back: Long) : Dirt

    data class Twin(override val wait: Long, val bare: Boolean) : Dirt

    data class Wind(override val wait: Long, val kmh: Int) : Dirt

    data class Stall(override val wait: Long, val ms: Long) : Dirt

    data class Resize(override val wait: Long, val width: Int, val frames: Int) : Dirt

    data class Away(override val wait: Long, val to: Int, val after: Int, val motionOff: Boolean) : Dirt
}

internal typealias Readings = Map<DeviceId, Map<ElementId, Element>>

private class Script(
    val steps: List<StressStep<Readings>>,
    val control: List<Readings>,
    val changes: List<Long>,
    val stalls: Map<Long, Long>,
    val hidden: List<LongRange>,
    val widths: Map<Long, Int>,
) {
    val lateFrames = stalls.keys.map { it + STRESS_FRAME_MS }.toSet()

    fun seen(t: Long) = hidden.none { t in it }

    fun widthAt(t: Long) = widths.entries.last { it.key <= t }.value

    fun resizedAt(t: Long) = t > 0L && t in widths

    // The frames after a tile took a new size with nothing else going on.
    fun newSizeAlone(t: Long, settleMs: Long): Boolean {
        val at = widths.keys.lastOrNull { it in 1..t } ?: return false
        val watched = at..at + LATER_FRAMES * STRESS_FRAME_MS
        val moved = widths.keys.filter { it > 0L && it != at } + steps.map { it.t } + stalls.keys
        return t in watched && moved.none { it in at - settleMs..watched.last && it !in at - DRAG_MS..at } && hidden.none { at in it }
    }

    fun end(settleMs: Long) =
        maxOf(widths.keys.max(), steps.last().t, changes.last(), stalls.keys.maxOrNull() ?: 0L) + settleMs + LATER_FRAMES * STRESS_FRAME_MS
}

private class ScriptBuilder(first: Readings) {
    private val steps = mutableListOf(StressStep(0L, "cached", first))
    private val control = mutableListOf(first)
    private val changes = mutableListOf(0L)
    private val stalls = mutableMapOf<Long, Long>()
    private val hidden = mutableListOf<LongRange>()
    private val widths = mutableMapOf(0L to PHONE_WIDTH_DP)
    private var t = 0L

    fun pass(ms: Long) {
        t += ms / STRESS_FRAME_MS * STRESS_FRAME_MS
    }

    fun change(label: String, readings: Readings, clean: Readings = readings) {
        steps += StressStep(t, label, readings)
        control += clean
        changes += t
    }

    fun noise(label: String, readings: Readings, clean: Readings = control.last()) {
        steps += StressStep(t, label, readings, still = true)
        control += clean
    }

    fun stall(ms: Long) {
        stalls[t] = ms
        pass(STRESS_FRAME_MS)
    }

    fun away(event: Dirt.Away) {
        val from = t
        if (event.motionOff) pass(CLOCK_STOPS_MS)
        if (event.motionOff) hidden += from..t
        stall(HALF_HOUR_MS)
        pass(event.after * STRESS_FRAME_MS)
    }

    fun resize(event: Dirt.Resize) {
        val from = widths.values.last()
        (1..event.frames).forEach { frame ->
            widths[t] = from + (event.width - from) * frame / event.frames
            pass(STRESS_FRAME_MS)
        }
    }

    fun build() = Script(steps, control, changes, stalls, hidden, widths)
}

private class World(
    val name: String,
    val size: Pair<Int, Int>,
    val widget: Widget,
    val event: (Random) -> Dirt,
    val script: (List<Dirt>) -> Script,
    val spins: Boolean = false,
)

class DirtyWorldTest {
    private val now = stressNow()
    private val pc = DeviceId("pc".encodeUtf8())
    private val phone = DeviceId("phone".encodeUtf8())
    private val art = File(repoRoot(), "unsynced/tile-stress/art")
    private val covers = listOf(
        Color(0xFF6A123A) to Color(0xFF2A0A55),
        Color(0xFF0D2A6A) to Color(0xFF084A7A),
        Color(0xFF1B4D2A) to Color(0xFF0E3014),
        Color(0xFF8A3B00) to Color(0xFF5A2805),
    )
    private val titles = listOf("Neon Highway", "Blue Lagoon", "A Long Song Title That Takes Two Lines", "ur fake")
    private val skies = listOf(
        WeatherCondition.WEATHER_CONDITION_CLEAR to 7f,
        WeatherCondition.WEATHER_CONDITION_CLOUDS to 12f,
        WeatherCondition.WEATHER_CONDITION_CLOUDS to 14f,
        WeatherCondition.WEATHER_CONDITION_RAIN to 8f,
        WeatherCondition.WEATHER_CONDITION_SNOW to -3f,
    )

    private val music = MediaTile(ref = ElementRef(element = MEDIA_REF))
    private val worlds = listOf(
        World("player", 2 to 2, Widget(media = music), ::songEvent, ::songs),
        World("backdrop", 4 to 1, Widget(media = music, background = Background(element = ElementRef(element = MEDIA_REF))), ::songEvent, ::songs),
        World("vinyl", 2 to 2, Widget(media = music, forms = listOf(Form.FORM_VINYL)), ::songEvent, ::songs, spins = true),
        World("sky", 2 to 2, Widget(weather = WeatherTile(ref = ElementRef(element = WEATHER_REF)), forms = listOf(Form.FORM_SKY)), ::skyEvent, ::forecasts),
    )

    private val kinds = DirtyKinds(now, phone, pc) { cover(it, 0) }.all.map { kind ->
        World(kind.name, kind.size, kind.widget, ::kindEvent, { events -> readings(kind, events) })
    }

    private fun cover(song: Int, copy: Int) = covers[song].let { (dark, light) -> checker(File(art, "dirty-$song-$copy.png"), dark, light) }

    private fun waits(random: Random) = listOf(16L, 64L, 112L, 160L, 400L, 900L, 2000L).random(random)

    private fun stall(random: Random) = Dirt.Stall(waits(random), if (random.nextInt(3) == 0) AWAY_MS else random.nextLong(300L, 900L))

    private fun away(random: Random, kinds: Int) = Dirt.Away(waits(random), random.nextInt(kinds), listOf(0, 1, 3, 12).random(random), random.nextInt(3) > 0)

    private fun resize(random: Random) = Dirt.Resize(waits(random), Widths.random(random), listOf(1, 1, DRAG_FRAMES).random(random))

    private fun kindEvent(random: Random): Dirt = when (random.nextInt(11)) {
        0, 1, 2 -> Dirt.Change(waits(random), random.nextInt(KIND_STATES), 0L)
        3 -> Dirt.Again(waits(random))
        4 -> Dirt.Lost(waits(random), listOf(48L, 96L, 500L, 1500L).random(random))
        5 -> Dirt.Twin(waits(random), bare = false)
        6 -> away(random, KIND_STATES)
        7, 8 -> resize(random)
        else -> stall(random)
    }

    private fun songEvent(random: Random): Dirt = when (random.nextInt(12)) {
        0, 1 -> Dirt.Change(waits(random), random.nextInt(covers.size), listOf(0L, 0L, 96L, 400L, 900L).random(random))
        2 -> Dirt.Again(waits(random))
        3 -> Dirt.Readdressed(waits(random))
        4 -> Dirt.Lost(waits(random), listOf(48L, 96L, 500L, 1500L).random(random))
        5 -> Dirt.Twin(waits(random), random.nextBoolean())
        6, 7 -> away(random, covers.size)
        8, 9 -> resize(random)
        else -> stall(random)
    }

    private fun skyEvent(random: Random): Dirt = when (random.nextInt(12)) {
        0, 1 -> Dirt.Change(waits(random), random.nextInt(skies.size), 0L)
        2 -> Dirt.Again(waits(random))
        3, 4 -> Dirt.Wind(waits(random), listOf(3, 12, 30, 55).random(random))
        5 -> Dirt.Twin(waits(random), bare = false)
        6, 7 -> away(random, skies.size)
        8, 9 -> resize(random)
        else -> stall(random)
    }

    private fun reading(id: String, fill: Element.() -> Element) =
        ElementId(id) to Element(id = id, observed_at = now.toWire(), valid_for = 1.hours.toWire()).fill()

    private fun song(song: Int, art: String, artist: String = "Band $song", startedAgo: Int = 30) = mapOf(
        reading(MEDIA_REF) {
            copy(
                media = Media(
                    kind = MediaKind.MEDIA_KIND_MUSIC,
                    playing = true,
                    title = titles[song],
                    artist = artist,
                    art_url = art,
                    length = 200.seconds.toWire(),
                    position = (90 - startedAgo).seconds.toWire(),
                    position_at = (now - startedAgo.seconds).toWire(),
                ),
            )
        },
    )

    private fun forecast(sky: Int, wind: Int) = mapOf(
        reading(WEATHER_REF) {
            val (condition, temp) = skies[sky]
            val hours = (0..3).map {
                WeatherHour(at = (now - 10.minutes + it.hours).toWire(), temp_c = temp + it, condition = condition, wind_kmh = wind, wind_dir_deg = 270)
            }
            copy(weather = Weather(place = "Oslo", hours = hours))
        },
    )

    private fun songs(events: List<Dirt>): Script {
        var at = 0
        var copy = 0
        fun played(art: String = cover(at, copy)): Readings = mapOf(phone to song(at, art))
        return ScriptBuilder(played()).apply {
            events.forEach { event ->
                pass(event.wait)
                when (event) {
                    is Dirt.Change if event.to != at -> {
                        at = event.to
                        copy = 0
                        if (event.coverLate > 0L) {
                            change("song $at without its cover", played(""), played())
                            pass(event.coverLate)
                        }
                        change("song $at", played())
                    }

                    is Dirt.Away if event.to != at -> {
                        away(event)
                        at = event.to
                        copy = 0
                        change("half an hour later song $at", played())
                    }

                    is Dirt.Away -> {
                        away(event)
                        noise("half an hour later the same song", played())
                    }

                    is Dirt.Readdressed -> {
                        copy = 1 - copy
                        noise("the same cover at another address", played())
                    }

                    is Dirt.Lost -> {
                        noise("the cover is lost", played(""))
                        pass(event.back)
                        noise("the cover is back", played())
                    }

                    is Dirt.Twin -> {
                        val mirrored = if (event.bare) song(at, "", artist = "", startedAgo = 1) else song(at, cover(at, 1), startedAgo = 1)
                        noise("the computer mirrors the song", played() + (pc to mirrored))
                    }

                    is Dirt.Stall -> stall(event.ms)
                    is Dirt.Resize -> resize(event)
                    is Dirt.Change, is Dirt.Again, is Dirt.Wind -> noise("the same song again", played())
                }
            }
        }.build()
    }

    private fun forecasts(events: List<Dirt>): Script {
        var sky = 1
        var wind = 12
        fun seen(): Readings = mapOf(phone to forecast(sky, wind))
        return ScriptBuilder(seen()).apply {
            events.forEach { event ->
                pass(event.wait)
                when (event) {
                    is Dirt.Change -> {
                        sky = event.to
                        change("sky $sky", seen())
                    }

                    is Dirt.Away -> {
                        away(event)
                        sky = event.to
                        change("half an hour later sky $sky", seen())
                    }

                    is Dirt.Wind -> {
                        wind = event.kmh
                        change("wind $wind", seen())
                    }

                    is Dirt.Stall -> stall(event.ms)
                    is Dirt.Resize -> resize(event)
                    is Dirt.Twin -> noise("the computer tells the same", seen() + (pc to forecast(sky, wind)))
                    is Dirt.Again, is Dirt.Readdressed, is Dirt.Lost -> noise("the same weather again", seen())
                }
            }
        }.build()
    }

    private fun readings(kind: DirtyKind, events: List<Dirt>): Script {
        var at = 0
        fun told() = kind.told[at]
        return ScriptBuilder(told()).apply {
            fun tell(to: Int, label: String) {
                val same = to % kind.told.size == at
                at = to % kind.told.size
                if (same) noise("$label the same", told()) else change("$label reading $at", told())
            }
            events.forEach { event ->
                pass(event.wait)
                when (event) {
                    is Dirt.Change -> tell(event.to, "now")

                    is Dirt.Away -> {
                        away(event)
                        tell(event.to, "half an hour later")
                    }

                    is Dirt.Lost if event.back >= Motion.ChangeHoldMs && told().isNotEmpty() -> {
                        change("nothing is told", emptyMap())
                        pass(event.back)
                        change("told again", told())
                    }

                    is Dirt.Lost -> {
                        noise("nothing is told", emptyMap())
                        pass(event.back)
                        noise("told again", told())
                    }

                    is Dirt.Twin if kind.widget.battery == null && told().isNotEmpty() ->
                        noise("the computer tells the same", told() + (pc to told().getValue(phone)))

                    is Dirt.Stall -> stall(event.ms)
                    is Dirt.Resize -> resize(event)
                    is Dirt.Again, is Dirt.Twin, is Dirt.Readdressed, is Dirt.Wind -> noise("the same again", told())
                }
            }
        }.build()
    }

    private fun World.view(readings: Readings): WidgetView {
        val devices = (listOf(pc, phone) + readings.keys).distinct()
        val placed = widget.copy(place = WirePlace(cols = size.first, rows = size.second))
        val card = Card(devices = devices.map { Device(device_id = it.bytes, name = it.bytes.utf8()) }, layout = Layout(detail = listOf(placed)))
        return resolveCard(card, devices.toSet(), readings, now).detail.single()
    }

    private fun World.seen(readings: Readings): Element? = (view(readings).state as? WidgetState.Shown)?.elements?.values?.firstOrNull()?.element

    private fun World.script(reported: List<Reported>): Script {
        val first = reported.first() as Reported.Told
        var media = seen(first.readings)?.media
        var known = seen(first.readings)?.forTheUser()
        var until = first.tMs
        return ScriptBuilder(first.readings).apply {
            reported.drop(1).forEach { event ->
                pass((event.tMs - until).coerceIn(0L, QUIET_MS))
                until = maxOf(until, event.tMs)
                when (event) {
                    is Reported.Late -> {
                        stall(event.ms)
                        until = maxOf(until, event.tMs + event.ms)
                    }

                    is Reported.Told -> {
                        val now = seen(event.readings)
                        media = now?.media?.let { it.withCoverOf(media?.takeIf { before -> before.title == it.title }) }
                        val told = now?.copy(media = media)?.forTheUser()
                        val clean = media?.let { event.readings.withCoverOf(it) } ?: event.readings
                        if (told == known) noise("the same told again", event.readings, clean) else change("$told", event.readings, clean)
                        known = told
                    }
                }
            }
        }.build()
    }

    private fun Element.forTheUser(): List<Any?> = listOf(media?.title, media?.playing, media?.art_url?.isEmpty(), weather?.hours?.map { it.copy(at = null) })

    private fun Media.withCoverOf(other: Media?) =
        if (other == null) this else copy(artist = artist.ifEmpty { other.artist }, art_url = art_url.ifEmpty { other.art_url })

    private fun Readings.withCoverOf(song: Media): Readings = mapValues { (_, told) ->
        told.mapValues { (_, element) -> element.copy(media = element.media?.let { if (it.title == song.title) it.withCoverOf(song) else it }) }
    }

    private fun play(events: String) {
        val songs = mutableListOf<String>()
        fun coverOf(title: String, address: String): String {
            if (title !in songs) songs += title
            val song = songs.indexOf(title)
            val (dark, light) = covers[song % covers.size]
            return checker(File(art, "told-${song % covers.size}-${address.substringAfterLast('/')}.png"), dark, light)
        }
        val problems = worlds.flatMap { world ->
            val element = if (world.widget.media != null) MEDIA_REF else WEATHER_REF
            reported(events, element, now, ::coverOf).filter { it.isNotEmpty() }.mapIndexedNotNull { i, stream ->
                world.problem(world.script(stream), 6L, stressOut()?.let { File(it, "told-${world.name}-$i") })
            }
        }
        if (problems.isNotEmpty()) fail(problems.joinToString("\n\n"))
    }

    private fun report(vararg events: Pair<Long, String>) = events.joinToString("\n") { (ms, event) -> """{"t_ns":${ms * 1_000_000L},$event}""" }

    private fun told(vararg readings: Pair<DeviceId, Map<ElementId, Element>>): String {
        val told = readings.joinToString { (device, told) ->
            "\"${device.bytes.utf8()}\":\"${Element.ADAPTER.encodeByteString(told.values.single()).base64()}\""
        }
        val element = readings.first().second.keys.single().value
        return """"type":"reading","wall_ms":${now.toEpochMilliseconds()},"card":"card1","element":"$element","told":{$told}"""
    }

    private fun World.problem(events: List<Dirt>, decodeFrames: Long, frames: File? = null) = problem(script(events), decodeFrames, frames)

    private fun World.problem(script: Script, decodeFrames: Long, frames: File? = null): String? {
        val settleMs = SETTLE_MS + decodeFrames * STRESS_FRAME_MS
        fun tileAt(width: Int) = cellSize(width.dp).let { DpSize(span(size.first, it), span(size.second, it)) }
        val width = mutableIntStateOf(script.widthAt(0L))
        val stage = StressStage<Readings>(tileAt(script.widths.values.max()), ColdCache(decodeFrames), BENCH_DENSITY, live = true) {
            CardGrid(listOf(view(it)), GridKind.DETAIL, null, null, Modifier.wrapContentWidth(Alignment.Start, unbounded = true).width(width.intValue.dp))
        }
        val contract = Contract(Rules)
        val moves = mutableListOf<Pair<Long, Float>>()
        val late = mutableListOf<Pair<Shot, Shot>>()
        val resized = mutableListOf<Shot>()
        var last: Shot? = null
        var earlier: Shot? = null
        stage.play(script.steps, script.end(settleMs), frames, script.control, script.stalls, script.hidden, { t ->
            tileAt(
                script.widthAt(t).also {
                    width.intValue =
                        it
                },
            )
        }) { shot ->
            last?.takeIf { !script.resizedAt(shot.t) }?.let { before ->
                val move = meanGap(before, shot)
                moves += shot.t to move
                if (shot.t in script.lateFrames) {
                    late += before to shot
                } else if (move > CUT_STEP && script.seen(shot.t)) {
                    contract.fail(NO_CUT, shot.t, "a step of $move")
                }
                val out = moves.getOrNull(moves.lastIndex - 1)?.second ?: 0f
                val flash = minOf(out, move)
                if (flash > FLASH_STEP && script.seen(before.t) && !script.resizedAt(before.t)) {
                    val stayed = earlier?.let { meanGap(it, shot) } ?: flash
                    if (flash > stayed * FLASH_RATIO) contract.fail(NO_FLASH, before.t, "$flash there and back, $stayed in all")
                }
            }
            late.filter { (_, first) -> shot.t == first.t + LATER_FRAMES * STRESS_FRAME_MS }.forEach { (before, first) ->
                val step = meanGap(before, first)
                val whole = meanGap(before, shot)
                if (step > CUT_STEP && step > whole * STALL_SHARE) contract.fail(STALL, first.t, "$step of a change of $whole")
            }
            if (!spins && shot.t - script.changes.last { it <= shot.t } > settleMs) {
                val off = pixelsApart(shot)
                if (off > shot.area() / OFF_SHARE) contract.fail(STILL, shot.t, "$off of ${shot.area()} pixels differ")
            }
            if (!spins && script.newSizeAlone(shot.t, settleMs)) resized += shot
            if (resized.isNotEmpty() && shot.t == resized.first().t + LATER_FRAMES * STRESS_FRAME_MS) {
                resized.forEach { if (meanGap(it, shot) > RESIZED_STEP) contract.fail(RESIZED, it.t, "${meanGap(it, shot)} is still to come") }
                resized.clear()
            }
            earlier = last
            last = shot
        }
        moves.forEachIndexed { i, (t, move) ->
            val around = (i - JERK_FRAMES..i + JERK_FRAMES).filter { it != i }.mapNotNull { moves.getOrNull(it)?.second }.max()
            if (script.seen(t) && t !in script.lateFrames && move > (if (spins) SPINNING_JERK_STEP else JERK_STEP) &&
                move > around * JERK_RATIO
            ) {
                contract.fail(NO_JERK, t, "a step of $move among $around")
            }
        }
        if (contract.passed) return null
        val told = script.steps.map { it.t to it.label } + script.stalls.map { (t, ms) -> t to "a frame $ms ms late" }
            .plus(script.widths.map { (t, width) -> t to "the card is $width dp wide" })
        return contract.report("$name, a picture takes $decodeFrames frames: ${told.sortedBy { it.first }}")
    }

    private fun Shot.area() = (subject.bounds.width * subject.bounds.height).toInt()

    private fun meanGap(a: Shot, b: Shot): Float {
        var sum = 0L
        b.subject.bounds.forEachPixel(b.px) { x, y -> sum += channelGap(a.px.argb(x, y), b.px.argb(x, y)) }
        return sum / (b.area() * FULL_CHANNEL)
    }

    private fun pixelsApart(shot: Shot): Int {
        val shift = shot.lanes[1].bounds.ix - shot.subject.bounds.ix
        val px: PixelMap = shot.px
        var off = 0
        shot.subject.bounds.forEachPixel(px) { x, y -> if (channelGap(px.argb(x, y), px.argb(x + shift, y)) > OFF_CHANNEL) off++ }
        return off
    }

    private fun hunt(vararg names: String) {
        val found = names.mapNotNull(::found)
        if (found.isNotEmpty()) fail(found.joinToString("\n\n"))
    }

    private fun found(name: String): String? {
        val world = (worlds + kinds).single { it.name == name }
        val found = Seeds.mapNotNull { seed ->
            val random = Random(seed)
            val events = List(EVENTS) { world.event(random) }
            val decodeFrames = listOf(0L, 6L, 45L).random(random)
            world.problem(events, decodeFrames)?.let {
                val shortest = ddmin(events) { kept -> world.problem(kept, decodeFrames) != null }
                "seed $seed, shortest $shortest\n" + world.problem(shortest, decodeFrames, stressOut()?.let { File(it, "$name-$seed") })
            }
        }
        return found.takeIf { it.isNotEmpty() }?.joinToString("\n\n", "$name: ${found.size} of ${Seeds.count()} seeds\n")
    }

    private fun holds(name: String, decodeFrames: Long, vararg events: Dirt) {
        (worlds + kinds).single { it.name == name }.problem(events.toList(), decodeFrames)?.let { fail(it) }
    }

    @Test
    fun aBackdropDecodedAfterTheFirstFramesOfAColdStartFadesIn() = holds("backdrop", 45L)

    @Test
    fun aLateFrameOfAColdStartDoesNotCutTheFadeOfTheBackdrop() = holds("backdrop", 0L, Dirt.Stall(16L, 471L))

    @Test
    fun aReturnAfterMinutesAwayDoesNotCutTheTurnOfTheRecord() = holds("vinyl", 45L, Dirt.Change(112L, 3, 96L), Dirt.Stall(64L, AWAY_MS))

    @Test
    fun aNewForecastReplacesTheSkyWithoutAFlash() = holds("sky", 6L, Dirt.Wind(400L, 40))

    @Test
    fun aWindowBackFromAnotherWorkspaceTakesTheNextSongAndSkyWithoutAJerk() {
        val away = Dirt.Away(112L, to = 3, after = 1, motionOff = true)
        listOf("player", "backdrop", "vinyl", "sky").forEach { holds(it, 6L, away) }
    }

    private val sample = report(
        0L to told(phone to song(0, "https://told.invalid/1")),
        0L to told(phone to forecast(1, 12)),
        400L to told(phone to song(1, "")),
        620L to """"type":"frame","dur_ms":920.5,"marks":{}""",
        1560L to told(phone to song(1, "https://told.invalid/2")),
        1600L to """"type":"frame","dur_ms":17.0,"marks":{}""",
        3600L to told(phone to song(1, "https://told.invalid/3"), pc to song(1, "", artist = "")),
        3700L to told(phone to song(1, "", artist = "")),
        3800L to told(phone to song(1, "https://told.invalid/3")),
        5000L to told(phone to song(2, "https://told.invalid/4")),
        5180L to """"type":"shown","shown":false""",
        1_805_180L to """"type":"shown","shown":true""",
        1_805_200L to told(phone to song(3, "https://told.invalid/5")),
        1_805_210L to told(phone to forecast(3, 30)),
    )

    @Test
    fun aReportIsReadAsTheReadingsAndLateFramesItHolds() {
        val songs = reported(sample, MEDIA_REF, now) { _, address -> address }.single()
        assertEquals(listOf(920L, 1_800_000L), songs.filterIsInstance<Reported.Late>().map { it.ms })
        assertEquals(
            listOf("1", "", "2", "3", "", "3", "4", "5"),
            songs.filterIsInstance<Reported.Told>().map {
                it.readings.getValue(phone).values.single().media!!.art_url.substringAfterLast('/')
            },
        )
        assertEquals(4, worlds.first().script(songs).changes.drop(1).size)
    }

    @Test
    fun aReportedStreamOfReadingsDoesNotJerk() = play(reportedReadings()?.readText() ?: sample)

    @Test
    fun aPlayerInADirtyWorldDoesNotJerk() = hunt("player")

    @Test
    fun aCoverBackdropInADirtyWorldDoesNotJerk() = hunt("backdrop")

    @Test
    fun aVinylInADirtyWorldDoesNotJerk() = hunt("vinyl")

    @Test
    fun aSkyInADirtyWorldDoesNotJerk() = hunt("sky")

    @Test
    fun aTileOfANewSizeIsWholeAtOnce() {
        val problems = (worlds + kinds).flatMap { world ->
            listOf(1, DRAG_FRAMES).mapNotNull { frames ->
                world.problem(listOf(Dirt.Resize(2000L, 412, frames)), 6L, stressOut()?.let { File(it, "size-${world.name}-$frames") })
            }
        }
        if (problems.isNotEmpty()) fail(problems.joinToString("\n\n"))
    }

    @Test
    fun aTileWhoseReadingIsLostForAMomentStaysAsItIs() {
        val problems = kinds.mapNotNull { it.problem(listOf(Dirt.Change(16L, 1, 0L), Dirt.Lost(3000L, 96L)), 0L) }
        if (problems.isNotEmpty()) fail(problems.joinToString("\n\n"))
    }

    @Test
    fun aGameCoverDecodedAfterTheFirstFramesOfAColdStartFadesIn() = holds("game", 45L)

    @Test
    fun aLateFrameDoesNotCutTheRiseOfAFullComputer() = holds("computer", 0L, Dirt.Change(400L, 1, 0L), Dirt.Stall(16L, 654L))

    @Test
    fun badAirComesInWithoutAJerk() = holds("air", 0L, Dirt.Change(400L, 2, 0L))

    @Test
    fun otherTilesInADirtyWorldDoNotJerk() = hunt(*kinds.map { it.name }.toTypedArray())
}
