package app.fresence.desktop.api

import app.fresence.desktop.tempDir
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.TileSize
import app.fresence.protocol.ApiPicture
import app.fresence.protocol.ApiReply
import app.fresence.protocol.ProtocolJson
import fresence.content.v1.CanvasFill
import fresence.content.v1.CanvasOp
import fresence.content.v1.CanvasPaint
import fresence.content.v1.Num
import fresence.content.v1.Outline
import fresence.content.v1.Scene
import fresence.content.v1.SceneCanvas
import fresence.content.v1.SceneNode
import fresence.content.v1.TileArt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue
import fresence.content.v1.TileSize as ArtSize

private const val RED = 0xFF0000

class ApiCanvasPictureTest {
    @AfterTest
    fun closeTheScenes() = runBlocking { putEaselsAway() }

    @Test
    fun aCanvasDrawingOfMyTileShowsInItsShellPicture() {
        val fill = CanvasOp(fill = CanvasFill(outline = 0, paint = CanvasPaint(color = "#ff0000")))
        val square = listOf(Outline(verbs = "MLLLZ", steps = listOf(0, 0, 100, 0, 0, 100, -100, 0)))
        val painted = SceneNode(x = Num(value_ = 40f), y = Num(value_ = 30f), canvas = SceneCanvas(w = 20f, h = 20f, ops = listOf(fill)))
        val bare = Scene(width = 152f, height = 72f, plate = "#0000ff")
        val art = TileArt(
            sizes = listOf(ArtSize(cols = 2, rows = 1, scene = bare.copy(nodes = listOf(painted)))),
            outlines = square,
        )
        val tiles = FakeTiles()
        tiles.canvases.value = mapOf(CanvasSlot("cup", TileSize(2, 1), FRIENDS) to art)
        val dir = tempDir("pictures")
        val store = PictureStore({ dir }, CoroutineScope(Dispatchers.Default), SilentLog, { false })

        served(start = model().withMyTile(bare), tiles = tiles, pictures = store) {
            Client(path).use { client ->
                var picture: ApiPicture? = null
                await {
                    val line = checkNotNull(client.ask("""{"get":{"pictures":true}}"""))
                    val me = ProtocolJson.decodeFromString(ApiReply.serializer(), line).ok?.rooms.orEmpty()[0].people[0]
                    picture = me.tiles.single().picture
                    picture != null
                }

                val image = ImageIO.read(File(checkNotNull(picture).path))
                val red = image.getRGB(0, 0, image.width, image.height, null, 0, image.width).count { it and 0xFFFFFF == RED }
                assertTrue(red > 500, "red pixels of the canvas in a picture of ${image.width}x${image.height}: $red")
            }
        }
    }
}
