package app.fresence.model

import fresence.content.v1.AirTile
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.ChessTile
import fresence.content.v1.ClockTile
import fresence.content.v1.ComputerTile
import fresence.content.v1.ElementRef
import fresence.content.v1.FlightTile
import fresence.content.v1.GameTile
import fresence.content.v1.ImageTile
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.MediaTile
import fresence.content.v1.PhotosTile
import fresence.content.v1.ProgramTile
import fresence.content.v1.SceneTile
import fresence.content.v1.SeasonKind
import fresence.content.v1.SeasonTile
import fresence.content.v1.TextTile
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CardFallbackTest {
    private val ref = ElementRef(element = "cpu")

    private val samples: Map<String, Widget> = mapOf(
        "measure" to Widget(measure = MeasureTile(ref = ref)),
        "battery" to Widget(battery = BatteryTile()),
        "computer" to Widget(computer = ComputerTile()),
        "media" to Widget(media = MediaTile()),
        "game" to Widget(game = GameTile()),
        "weather" to Widget(weather = WeatherTile()),
        "chess" to Widget(chess = ChessTile()),
        "clock" to Widget(clock = ClockTile()),
        "photos" to Widget(photos = PhotosTile()),
        "image" to Widget(image = ImageTile(url = "https://example.com/a.png")),
        "text" to Widget(text = TextTile(text = "Coding")),
        "air" to Widget(air = AirTile()),
        "flight" to Widget(flight = FlightTile()),
        "season" to Widget(season = SeasonTile(SeasonKind.SEASON_KIND_NEW_YEAR, 2027)),
        "scene" to Widget(scene = SceneTile()),
        "program" to Widget(program = ProgramTile()),
    )

    private fun protoBlock(file: String, message: String, oneof: String): List<String> {
        val lines = File("../../../protocol/protobuf/proto/fresence/content/v1/$file").readLines()
        val start = lines.indexOfFirst { it.startsWith("message $message ") }
        val open = lines.drop(start).indexOfFirst { it.trim().startsWith("oneof $oneof") } + start
        return lines.drop(open + 1).takeWhile { !it.trim().startsWith("}") }.map { it.trim().split(" ")[1] }
    }

    @Test
    fun everyWidgetKindHasASampleAndAFallbackWithAnIconAndALabel() {
        val kinds = protoBlock("card.proto", "Widget", "kind")

        assertEquals(kinds.toSet(), samples.keys, "a Widget.kind case needs a sample here and a case in kindFallback")
        for ((kind, widget) in samples) {
            val fallback = fallbackFor(widget)
            assertTrue(fallback.icon.isNotEmpty(), "$kind: fallback without an icon")
            assertTrue(fallback.label.isNotEmpty(), "$kind: fallback without a label")
        }
    }

    @Test
    fun everyElementBodyCaseCountsAsABody() {
        val bodies = protoBlock("state.proto", "Element", "body")
        val known = setOf(
            "battery", "load", "storage", "uptime", "steps", "sleep", "app", "media", "game", "weather", "chess", "time_zone", "dnd",
            "photo", "clip", "value", "air", "flight", "refreshed", "scene", "accessory",
        )

        assertEquals(known, bodies.toSet(), "an Element.body case was added: add it to Element.hasBody and here")
    }

    @Test
    fun theOwnersLabelAndIconWinOverTheKindsAndTextTilesCarryTheirOwnContent() {
        val named = Widget(battery = BatteryTile(), label = "Phone", icon = "smartphone")
        val note = Widget(text = TextTile(text = "Coding", subtext = "all day"))

        assertEquals("Phone", fallbackFor(named).label)
        assertEquals("smartphone", fallbackFor(named).icon)
        assertEquals("Coding", fallbackFor(note).label)
        assertEquals("all day", fallbackFor(note).text)
    }

    @Test
    fun aSeasonTileFallsBackToItsHolidayAndYear() {
        val fallback = fallbackFor(samples.getValue("season"))

        assertEquals("New Year", fallback.label)
        assertEquals("2027", fallback.text)
    }

    @Test
    fun aPublishedCardHasAFallbackOnEveryWidgetOfBothLists() {
        val card = Card(layout = Layout(row = listOf(samples.getValue("battery")), detail = listOf(samples.getValue("weather"))))

        val published = card.withFallback()

        val layout = checkNotNull(published.layout)
        val all = layout.row + layout.detail
        assertTrue(all.all { it.fallback?.label?.isNotEmpty() == true })
    }
}
