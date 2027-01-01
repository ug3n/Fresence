package app.fresence.ui.editor.shell

import app.fresence.model.RoomId
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.ui.factory.MadeTile
import fresence.content.v1.Scene
import fresence.content.v1.TileArt
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import fresence.content.v1.TileSize as ArtSize

class EditorCanvasesTest {
    private val size = TileSize(2, 2)
    private val slot = CanvasSlot("cups", size)
    private val kitchen = RoomId("kitchen".encodeUtf8())
    private val ofGallery = art(1)
    private val ofCard = art(2)
    private val ofStandIn = art(3)

    private fun art(mark: Int) = TileArt(sizes = listOf(ArtSize(cols = mark)))

    private fun tile(art: TileArt?) = MadeTile(
        "",
        TileLook("cups", null, size, null, TileSetup()),
        mapOf(size to Scene()),
        art = art?.let { mapOf(size to it) }.orEmpty(),
    )

    private fun editor(offered: TileArt? = null, newer: MadeTile? = null) = EditorDrawn().also {
        it.offered = listOfNotNull(offered?.let(::tile))
        it.newer = listOfNotNull(newer)
    }

    @Test
    fun theCanvasOfThePublishedTileIsDrawnOnTheEditorCard() {
        val card = mapOf(CanvasSlot("cups", size, kitchen) to ofCard)

        assertEquals(ofCard, editorCanvases(card, kitchen, editor(offered = ofGallery))[slot])
        assertEquals(ofCard, editorCanvases(card, room = null, editor())[slot])
    }

    @Test
    fun aRoomCardKeepsTheCanvasOfATileDrawnOnceForAllRooms() {
        assertEquals(ofCard, editorCanvases(mapOf(slot to ofCard), kitchen, editor())[slot])
    }

    @Test
    fun aNewerDrawingIsNotCoveredByTheCanvasTheCardStillHolds() {
        val card = mapOf(CanvasSlot("cups", size, kitchen) to ofCard)

        assertEquals(ofStandIn, editorCanvases(card, kitchen, editor(newer = tile(ofStandIn)))[slot])
        assertNull(editorCanvases(card, kitchen, editor(newer = tile(null)))[slot])
    }
}
