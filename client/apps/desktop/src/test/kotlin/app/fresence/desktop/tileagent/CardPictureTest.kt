package app.fresence.desktop.tileagent

import androidx.compose.ui.graphics.toArgb
import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.card.tile.TIME_ZONE_ELEMENT
import app.fresence.card.tile.WEATHER_ELEMENT
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.TILE_PREFIX
import fresence.content.v1.ClockTile
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.MediaTile
import fresence.content.v1.Num
import fresence.content.v1.Place
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneShape
import fresence.content.v1.SceneTile
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOON = Instant.parse("2026-03-14T12:00:00Z")
private const val CUSTOM = "dot"

private fun place(col: Int, row: Int, cols: Int, rows: Int) = Place(col = col, row = row, cols = cols, rows = rows)

private fun custom(place: Place) = Widget(place = place, scene = SceneTile(ref = ElementRef(element = TILE_PREFIX + CUSTOM)))

private val layout = Layout(
    row = listOf(Widget(place = place(0, 0, 4, 1), media = MediaTile(ref = ElementRef(element = MEDIA_ELEMENT)))),
    detail = listOf(
        Widget(place = place(0, 0, 2, 2), weather = WeatherTile(ref = ElementRef(element = WEATHER_ELEMENT))),
        custom(place(2, 0, 2, 2)),
        Widget(place = place(0, 2, 2, 1), clock = ClockTile(ref = ElementRef(element = TIME_ZONE_ELEMENT))),
    ),
)

private fun num(value: Float) = Num(value_ = value)

private val dot = SceneDrawing(
    tile = CUSTOM,
    cols = 2,
    rows = 2,
    scene = Scene(
        width = 152f,
        height = 152f,
        plate = "primaryContainer",
        nodes = listOf(SceneNode(x = num(80f), y = num(80f), fill = "error", shape = SceneShape(shape = "circle", w = num(80f)))),
    ),
)

private const val FILLED_CANVAS = """tile({ name: "Art", sample: {}, render: () => ({ plate: "surfaceContainerHighest",
    nodes: [canvas(16, 16, 280, 120, c => c.fill(rect(0, 0, 280, 120), "primary"), { id: "art" })] }) });"""

internal class CardPictureTest : ServedAgent() {
    @Test
    fun whatAnOwnTileDrawsOnItsCanvasIsInThePictureOfThePutCard() {
        connect()
        runBlocking { bench.cards.ask("c1", "tea", CardMakeup.MIX) }
        val session = listOf("Mcp-Session-Id: first")
        val code = JsonPrimitive(FILLED_CANVAS)
        call("tile_put", """{"id":"main","card":"c1","size":"4x2","code":$code}""", session).answer()

        val put = call(
            "card_put",
            """{"id":"c1","name":"Tea","plan":"art","row":[{"kind":"clock","col":0,"row":0,"cols":1,"rows":1}],
                "detail":[{"kind":"own","id":"main","col":0,"row":0,"cols":4,"rows":2}]}""",
            session,
        ).answer()

        val image = ImageIO.read(checkNotNull(put.png) { put.text }.inputStream())
        val primary = tileSchemes.getValue("light").primary.toArgb()
        val light = (0 until image.width / 2).sumOf { x -> (0 until image.height).count { y -> image.getRGB(x, y) == primary } }
        assertTrue(light > image.width / 2 * image.height / 10, "$light pixels of the canvas in the light card")
    }

    @Test
    fun theCardIsDrawnLightBesideDarkWithItsCustomTile() = runBlocking {
        val png = cardPicture("Sam", layout, listOf(dot), NOON)

        val image = ImageIO.read(png.inputStream())
        assertEquals(1176 to 990, image.width to image.height)
        val (light, dark) = listOf(0, image.width / 2).map { left ->
            (left until left + image.width / 2 step 4).flatMap { x -> (0 until image.height step 4).map { y -> image.getRGB(x, y) } }
        }
        assertTrue(light.toSet().size > 100 && dark.toSet().size > 100, "${light.toSet().size} and ${dark.toSet().size} colours")
        assertNotEquals(image.getRGB(2, 2), image.getRGB(image.width / 2 + 2, 2))
        val withoutDrawing = ImageIO.read(cardPicture("Sam", layout, emptyList(), NOON).inputStream())
        assertTrue(
            (0 until image.width step 4).any { x -> (0 until image.height step 4).any { y -> image.getRGB(x, y) != withoutDrawing.getRGB(x, y) } },
            "the custom tile changes nothing",
        )
    }
}
