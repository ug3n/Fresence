package app.fresence.card.tile

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.cellSize
import app.fresence.card.geometry.span
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.model.toWire
import app.fresence.ui.app.ColdCache
import app.fresence.ui.app.NEVER_DECODED
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Game
import fresence.content.v1.GameArt
import fresence.content.v1.Layout
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherHour
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import fresence.content.v1.GameTile as GameWidget
import fresence.content.v1.Place as WirePlace
import fresence.content.v1.WeatherTile as WeatherWidget

private const val END_MS = 4800L
private const val ART_WAIT_MS = 600L
private const val SETTLE_MS = 1200L
private const val PHONE_WIDTH_DP = 360
private const val OFF_SHARE = 200
private const val CUT_STEP = 0.07f
private const val FULL_CHANNEL = 255f
private const val NO_CUT = "no frame replaces the tile at once"
private const val REST = "a settled frame equals a cold render"
private const val STILL = "a value back inside the hold changes nothing"

private class Swatch(val name: String, val dark: Color, val light: Color, val hold: Long? = null) {
    lateinit var path: String
    val file get() = name + when (hold) {
        null -> ""
        NEVER_DECODED -> "_never"
        else -> "_d$hold"
    } + ".png"
}

private val Red = Swatch("kind-red", Color(0xFF6A123A), Color(0xFF2A0A55))
private val Blue = Swatch("kind-blue", Color(0xFF0D2A6A), Color(0xFF084A7A))
private val Green = Swatch("kind-green", Color(0xFF1B4D2A), Color(0xFF0E3014))
private val Late = Swatch("kind-late", Color(0xFF6A1A0A), Color(0xFF401030), hold = ART_WAIT_MS / STRESS_FRAME_MS)
private val Never = Swatch("kind-never", Color(0xFF550000), Color(0xFF000055), hold = NEVER_DECODED)
private val Swatches = listOf(Red, Blue, Green, Late, Never)

private data class DeviceCharge(val device: String, val level: Float, val charging: Boolean = false)

private data class Session(val name: String, val id: String, val art: Swatch?)

private data class Reading(val text: String, val fill: Float)

private data class Sky(val place: String, val tempC: Float, val condition: WeatherCondition)

private val Pc = DeviceCharge("pc", 0.6f)
private val Laptop = DeviceCharge("laptop", 0.35f)
private val Phone = DeviceCharge("phone", 0.82f, charging = true)

private val BatteryTimeline = listOf(
    StressStep(0, "rest: one device", listOf(Pc)),
    StressStep(400, "laptop joins", listOf(Pc, Laptop)),
    StressStep(560, "pc charging (+160 ms)", listOf(Pc.copy(charging = true), Laptop)),
    StressStep(680, "phone joins (+120 ms)", listOf(Pc.copy(charging = true), Laptop, Phone)),
    StressStep(800, "laptop leaves mid-move (+120 ms)", listOf(Pc.copy(charging = true), Phone)),
    StressStep(1600, "pc 60 to 59%", listOf(Pc.copy(level = 0.59f, charging = true), Phone)),
    StressStep(2000, "laptop back", listOf(Pc.copy(level = 0.59f, charging = true), Laptop, Phone)),
    StressStep(2100, "phone leaves (+100 ms)", listOf(Pc.copy(level = 0.59f, charging = true), Laptop)),
    StressStep(2800, "charging off, low", listOf(Pc.copy(level = 0.09f), Laptop)),
    StressStep(3400, "back to one device", listOf(Pc)),
)

private val Hades = Session("Hades", "hades", Red)
private val Mossmail = Session("Mossmail", "mossmail", Blue)
private val Celeste = Session("Celeste", "celeste", Green)

private val GameTimeline = listOf<StressStep<Session?>>(
    StressStep(0, "rest: nothing played", null),
    StressStep(400, "Hades", Hades),
    StressStep(560, "Mossmail (+160 ms)", Mossmail),
    StressStep(680, "Celeste (+120 ms)", Celeste),
    StressStep(1600, "A to B: Hades", Hades, still = true),
    StressStep(1700, "B back to A mid-swap: Celeste", Celeste),
    StressStep(2400, "same game, name gone", Celeste.copy(name = "")),
    StressStep(2800, "art decodes in 600 ms: Outer Wilds", Session("Outer Wilds", "outer", Late)),
    StressStep(3000, "change before the late art lands: Hades", Hades),
    StressStep(3600, "art never arrives: Ghost", Session("Ghost", "ghost", Never)),
    StressStep(4100, "stopped playing", null),
)

private val ValueTimeline = listOf<StressStep<Reading?>>(
    StressStep(0, "rest: no reading", null),
    StressStep(400, "99%", Reading("99%", 0.99f)),
    StressStep(560, "100% (+160 ms)", Reading("100%", 1f)),
    StressStep(680, "5% (+120 ms)", Reading("5%", 0.05f)),
    StressStep(1600, "long text", Reading("1 234 567 bytes", 0.5f), still = true),
    StressStep(1700, "back to 5% mid-swap", Reading("5%", 0.05f)),
    StressStep(2400, "reading gone", null),
    StressStep(2500, "reading back (+100 ms)", Reading("42%", 0.42f)),
    StressStep(3200, "same width, new digits", Reading("43%", 0.43f)),
)

private val ImageTimeline = listOf<StressStep<Swatch?>>(
    StressStep(0, "rest: no url", null),
    StressStep(400, "red", Red),
    StressStep(560, "blue (+160 ms)", Blue),
    StressStep(680, "green (+120 ms)", Green),
    StressStep(1600, "A to B: red", Red, still = true),
    StressStep(1700, "B back to A mid-swap: green", Green),
    StressStep(2400, "art decodes in 600 ms", Late),
    StressStep(2600, "change before the late art lands: blue", Blue),
    StressStep(3400, "art never arrives", Never),
)

private val Oslo = Sky("Oslo", 7f, WeatherCondition.WEATHER_CONDITION_CLEAR)
private val Snow = Sky("Oslo", -3f, WeatherCondition.WEATHER_CONDITION_SNOW)
private val Summer = Sky("Oslo", 21f, WeatherCondition.WEATHER_CONDITION_CLEAR)

private val WeatherTimeline = listOf<StressStep<Sky?>>(
    StressStep(0, "rest: no forecast", null),
    StressStep(400, "7° clear", Oslo),
    StressStep(560, "8° rain (+160 ms)", Sky("Oslo", 8f, WeatherCondition.WEATHER_CONDITION_RAIN)),
    StressStep(680, "-3° snow (+120 ms)", Snow),
    StressStep(1600, "A to B: 21° clear", Summer, still = true),
    StressStep(1700, "B back to A mid-swap: -3° snow", Snow),
    StressStep(2400, "same sky, new temperature", Snow.copy(tempC = -4f)),
    StressStep(2800, "place changes", Sky("Reykjavik", -4f, WeatherCondition.WEATHER_CONDITION_SNOW)),
    StressStep(3400, "forecast gone", null),
    StressStep(3500, "forecast back (+100 ms): 12° clouds", Sky("Oslo", 12f, WeatherCondition.WEATHER_CONDITION_CLOUDS)),
    StressStep(4100, "thunder", Sky("Oslo", 12f, WeatherCondition.WEATHER_CONDITION_THUNDER)),
)

class TileKindsStressTest {
    private val cold = ColdCache(holdOf = { name -> Swatches.firstOrNull { it.file == name }?.hold })
    private val now = stressNow()

    init {
        val dir = File(repoRoot(), "unsynced/tile-stress/art")
        Swatches.forEach { it.path = checker(File(dir, it.file), it.dark, it.light) }
    }

    private fun dp(cols: Int, rows: Int): DpSize {
        val cell = cellSize(PHONE_WIDTH_DP.dp)
        return DpSize(span(cols, cell), span(rows, cell))
    }

    private fun element(id: String, fill: (Element) -> Element) = fill(Element(id = id, observed_at = now.toWire(), valid_for = 1.hours.toWire()))

    private fun battery(charges: List<DeviceCharge>): WidgetView {
        val ids = charges.map { DeviceId(it.device.encodeUtf8()) }
        val card = Card(
            devices = ids.map { Device(device_id = it.bytes, name = it.bytes.utf8().replaceFirstChar(Char::uppercase), kind = DeviceKind.DEVICE_KIND_DESKTOP) },
            layout = Layout(detail = listOf(Widget(place = WirePlace(cols = 2, rows = 2), battery = BatteryTile(devices = ids.map { it.bytes })))),
        )
        val elements = charges.zip(ids).associate { (charge, id) ->
            id to mapOf(ElementId("battery") to element("battery") { it.copy(battery = Battery(level = charge.level, charging = charge.charging)) })
        }
        return resolveCard(card, ids.toSet(), elements, now).detail.single()
    }

    private fun game(played: Session?): WidgetView {
        val laptop = DeviceId("laptop".encodeUtf8())
        val widget = Widget(place = WirePlace(cols = 2, rows = 2), forms = listOf(Form.FORM_COVER), game = GameWidget(ref = ElementRef(element = "game")))
        val card =
            Card(
                devices = listOf(Device(device_id = laptop.bytes, name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP)),
                layout = Layout(detail = listOf(widget)),
            )
        val elements = played?.let {
            val art = it.art?.path?.let { path -> GameArt(cover = path, header_ = path, hero = path) }
            mapOf(
                ElementId("game") to
                    element("game") { e -> e.copy(game = Game(name = it.name, id = it.id, started_at = (now - 65.minutes).toWire(), art = art)) },
            )
        }.orEmpty()
        return resolveCard(card, setOf(laptop), mapOf(laptop to elements), now).detail.single()
    }

    private fun value(reading: Reading?): WidgetView {
        val widget = tile(WidgetKind.MEASURE, Place(col = 0, row = 0, cols = 1, rows = 1), source = "a")
        return listOf(widget).views(elements { reading?.let { fraction("a", it.text, it.fill.toDouble()) } }).single()
    }

    private fun weather(sky: Sky?, form: Form, cols: Int, rows: Int): WidgetView {
        val laptop = DeviceId("laptop".encodeUtf8())
        val widget = Widget(place = WirePlace(cols = cols, rows = rows), forms = listOf(form), weather = WeatherWidget(ref = ElementRef(element = "weather")))
        val card =
            Card(
                devices = listOf(Device(device_id = laptop.bytes, name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP)),
                layout = Layout(detail = listOf(widget)),
            )
        val elements = sky?.let {
            val hours = listOf(
                WeatherHour(at = (now - 10.minutes).toWire(), temp_c = it.tempC, condition = it.condition),
                WeatherHour(at = (now + 50.minutes).toWire(), temp_c = it.tempC + 1, condition = it.condition),
            )
            mapOf(ElementId("weather") to element("weather") { e -> e.copy(weather = Weather(place = it.place, hours = hours)) })
        }.orEmpty()
        return resolveCard(card, setOf(laptop), mapOf(laptop to elements), now).detail.single()
    }

    private fun image(swatch: Swatch?): WidgetView =
        listOf(tile(WidgetKind.IMAGE, Place(col = 0, row = 0, cols = 2, rows = 2), url = swatch?.path.orEmpty())).views().single()

    private fun <V> run(name: String, size: DpSize, steps: List<StressStep<V>>, swappedInPlace: List<V> = emptyList(), view: (V) -> WidgetView) {
        val stage = StressStage<V>(size, cold) { WidgetTile(view(it), null, null, false, Modifier.fillMaxSize()) }
        val values = steps.map { it.value }.distinct()
        val frames = stressOut()?.let { File(it, "frames-$name") }
        val restShot = stage.rest(values, frames?.let { File(it.path + "-rest") })
        val rests = values.withIndex().associate { (i, value) -> value to restShot.lanes[i] }
        val contract = Contract(listOf(NO_CUT, REST, STILL))
        val restAt = steps.restPoints(END_MS, SETTLE_MS).toMap()
        val flips = steps.zipWithNext().filter { (flip, _) -> flip.still }.map { (flip, back) -> flip.t until back.t + SETTLE_MS }
        val cutFaces = swappedInPlace.map(rests::getValue)
        fun Shot.shows(face: Lane) = restGap(px, subject, restShot.px, face) <= subject.area() / OFF_SHARE
        var before: Shot? = null
        stage.play(steps, END_MS, frames) { shot ->
            before?.let {
                val step = meanStep(it, shot)
                if (step > CUT_STEP && cutFaces.none { face -> it.shows(face) || shot.shows(face) }) {
                    contract.fail(NO_CUT, shot.t, "${(step * 100).roundToInt()}% of the tile changed in one frame")
                }
            }
            before = shot
            val moved = if (flips.any { shot.t in it }) restGap(shot.px, shot.subject, shot.px, shot.lanes[1]) else 0
            if (moved > shot.subject.area() / OFF_SHARE) contract.fail(STILL, shot.t, "$moved pixels differ from the lane that never flipped")
            restAt[shot.t]?.let { value ->
                val off = restGap(shot.px, shot.subject, restShot.px, rests.getValue(value))
                if (off > shot.subject.area() / OFF_SHARE) contract.fail(REST, shot.t, "$off pixels off the cold render")
            }
        }
        val out = stressOut()
        if (out != null && frames != null) encodeClips(frames, out, name, steps.map { it.t to it.label })
        val report = contract.report(name)
        println(report)
        assertTrue(contract.passed, report)
    }

    private fun Lane.area() = (bounds.width * bounds.height).toInt()

    private fun meanStep(a: Shot, b: Shot): Float {
        val lane = b.subject.bounds
        var sum = 0L
        for (y in 0 until lane.height.toInt()) {
            for (x in 0 until lane.width.toInt()) sum += channelGap(a.px.argb(lane.ix + x, lane.iy + y), b.px.argb(lane.ix + x, lane.iy + y))
        }
        return sum / (lane.width.toInt() * lane.height.toInt() * FULL_CHANNEL)
    }

    private fun restGap(px: PixelMap, lane: Lane, rest: PixelMap, restLane: Lane): Int {
        var off = 0
        for (y in 0 until lane.bounds.height.toInt()) {
            for (x in 0 until lane.bounds.width.toInt()) {
                if (channelGap(px.argb(lane.bounds.ix + x, lane.bounds.iy + y), rest.argb(restLane.bounds.ix + x, restLane.bounds.iy + y)) > 24) off++
            }
        }
        return off
    }

    @Test
    fun batteryHoldsTheContractUnderStress() = run("battery", dp(2, 2), BatteryTimeline, view = ::battery)

    @Test
    fun gameHoldsTheContractUnderStress() = run("game", dp(2, 2), GameTimeline, view = ::game)

    @Test
    fun valueHoldsTheContractUnderStress() = run("value", dp(1, 1), ValueTimeline, swappedInPlace = listOf(null), view = ::value)

    @Test
    fun imageHoldsTheContractUnderStress() = run("image", dp(2, 2), ImageTimeline, view = ::image)

    @Test
    fun weatherTempHoldsTheContractUnderStress() = run("weather-temp", dp(2, 1), WeatherTimeline) { weather(it, Form.FORM_TEMP, 2, 1) }

    @Test
    fun weatherSkyHoldsTheContractUnderStress() = run("weather-sky", dp(2, 2), WeatherTimeline) { weather(it, Form.FORM_SKY, 2, 2) }
}
