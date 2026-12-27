package app.fresence.card.tile

import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.toWire
import fresence.content.v1.AirQuality
import fresence.content.v1.AirTile
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Chess
import fresence.content.v1.ChessMode
import fresence.content.v1.ChessTile
import fresence.content.v1.ComputerTile
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Game
import fresence.content.v1.GameArt
import fresence.content.v1.GameTile
import fresence.content.v1.ImageTile
import fresence.content.v1.Load
import fresence.content.v1.MeasureTile
import fresence.content.v1.SeasonKind
import fresence.content.v1.SeasonTile
import fresence.content.v1.TextTile
import fresence.content.v1.Widget
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

internal class DirtyKind(val name: String, val size: Pair<Int, Int>, val widget: Widget, val told: List<Readings>)

internal class DirtyKinds(private val now: Instant, private val phone: DeviceId, private val pc: DeviceId, private val cover: (Int) -> String) {
    private fun element(id: String, fill: Element.() -> Element): Pair<ElementId, Element> =
        ElementId(id) to Element(id = id, observed_at = now.toWire(), valid_for = 1.hours.toWire()).fill()

    private fun battery(level: Float, charging: Boolean = false) = element("battery") { copy(battery = Battery(level = level, charging = charging)) }

    private fun load(id: String, fraction: Float) = element(id) { copy(load = Load(fraction = fraction)) }

    private fun game(name: String, art: Int) = element("game") {
        val path = cover(art)
        copy(
            game = Game(name = name, id = name.lowercase(), started_at = (now - 65.minutes).toWire(), art = GameArt(cover = path, header_ = path, hero = path)),
        )
    }

    private fun chess(rating: Int, mode: ChessMode = ChessMode.CHESS_MODE_BLITZ) = element("chess") {
        copy(chess = Chess(user = "friend", mode = mode, rating = rating, best = 1650, history = List(20) { rating - 60 + it * 7 % 45 }))
    }

    private fun air(aqi: Int, city: String = "Oslo") = element("air") { copy(air = AirQuality(us_aqi = aqi, main_pollutant = "p2", city = city)) }

    private fun fromPhone(vararg elements: Pair<ElementId, Element>): Readings = mapOf(phone to elements.toMap())

    private fun ref(id: String) = ElementRef(element = id)

    val all = listOf(
        DirtyKind(
            "battery",
            2 to 2,
            Widget(battery = BatteryTile(devices = listOf(phone.bytes, pc.bytes))),
            listOf(
                fromPhone(battery(0.6f)),
                fromPhone(battery(0.59f)),
                fromPhone(battery(0.6f, charging = true)),
                mapOf(phone to mapOf(battery(0.6f)), pc to mapOf(battery(0.35f))),
            ),
        ),
        DirtyKind(
            "game",
            2 to 2,
            Widget(game = GameTile(ref = ref("game")), forms = listOf(Form.FORM_COVER)),
            listOf(fromPhone(game("Hades", 0)), fromPhone(game("Mossmail", 1)), fromPhone(game("Celeste", 2))),
        ),
        DirtyKind(
            "figure",
            2 to 1,
            Widget(measure = MeasureTile(ref = ref("cpu")), forms = listOf(Form.FORM_FIGURE)),
            listOf(fromPhone(load("cpu", 0.42f)), fromPhone(load("cpu", 0.43f)), fromPhone(load("cpu", 1f)), fromPhone(load("cpu", 0.05f))),
        ),
        DirtyKind(
            "ring",
            2 to 2,
            Widget(measure = MeasureTile(ref = ref("cpu")), forms = listOf(Form.FORM_RING)),
            listOf(fromPhone(load("cpu", 0.42f)), fromPhone(load("cpu", 0.43f)), fromPhone(load("cpu", 1f)), fromPhone(load("cpu", 0.05f))),
        ),
        DirtyKind(
            "computer",
            2 to 2,
            Widget(computer = ComputerTile(device = phone.bytes, elements = listOf("cpu", "memory"))),
            listOf(
                fromPhone(load("cpu", 0.2f), load("memory", 0.5f)),
                fromPhone(load("cpu", 0.9f), load("memory", 0.52f)),
                fromPhone(load("cpu", 0.22f), load("memory", 0.5f)),
            ),
        ),
        DirtyKind(
            "chess",
            2 to 2,
            Widget(chess = ChessTile(ref = ref("chess"))),
            listOf(fromPhone(chess(1510)), fromPhone(chess(1502)), fromPhone(chess(1390, ChessMode.CHESS_MODE_RAPID))),
        ),
        DirtyKind(
            "air",
            2 to 2,
            Widget(air = AirTile(ref = ref("air"))),
            listOf(fromPhone(air(35)), fromPhone(air(38)), fromPhone(air(160)), fromPhone(air(38, "Bergen"))),
        ),
        DirtyKind("image", 2 to 2, Widget(image = ImageTile(url = cover(1))), listOf(emptyMap())),
        DirtyKind("text", 2 to 1, Widget(text = TextTile(text = "Back at six", subtext = "call if it burns")), listOf(emptyMap())),
        DirtyKind("season", 2 to 2, Widget(season = SeasonTile(SeasonKind.SEASON_KIND_NEW_YEAR, 2027)), listOf(emptyMap())),
    )
}
