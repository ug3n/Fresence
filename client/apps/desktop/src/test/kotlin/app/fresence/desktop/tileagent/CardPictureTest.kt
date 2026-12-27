package app.fresence.desktop.tileagent

import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.card.tile.TIME_ZONE_ELEMENT
import app.fresence.card.tile.WEATHER_ELEMENT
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

class CardPictureTest {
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
