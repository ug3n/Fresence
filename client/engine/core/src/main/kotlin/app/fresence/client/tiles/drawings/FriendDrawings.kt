package app.fresence.client.tiles.drawings

import app.fresence.client.store.unpackedArt
import app.fresence.client.tiles.forFriends
import app.fresence.client.tiles.keepsBack
import app.fresence.client.tiles.published
import app.fresence.client.tiles.refusedLink
import app.fresence.model.AccountId
import app.fresence.model.HeldDrawing
import app.fresence.model.RoomId
import app.fresence.model.brokenBound
import app.fresence.model.fits
import app.fresence.model.scene.FriendTile
import app.fresence.model.scene.TileSize
import app.fresence.model.shownDrawing
import app.fresence.protocol.TILE_FORMAT
import fresence.content.v1.Scene
import fresence.content.v1.TileArt
import fresence.content.v1.TileDrawing
import kotlin.time.Instant

/** No scenes for a drawing of a later format: the viewer shows the tile's name in its place. */
internal class FriendDrawing(val scenes: Map<TileSize, Scene>, val canvases: Map<TileSize, TileArt>)

/** The drawings other members published, each unpacked once for as long as it is shown. */
internal class FriendDrawings {
    private var read = mapOf<FriendTile, Pair<TileDrawing, FriendDrawing?>>()

    fun of(tiles: Set<FriendTile>, held: (RoomId, AccountId) -> Map<String, List<HeldDrawing>>, now: Instant): Map<FriendTile, FriendDrawing> {
        val ofOwners = HashMap<Pair<RoomId, AccountId>, Map<String, List<HeldDrawing>>>()
        read = tiles.mapNotNull { tile ->
            val ofOwner = ofOwners.getOrPut(tile.room to tile.owner) { held(tile.room, tile.owner) }
            val drawing = ofOwner[tile.tile]?.let { shownDrawing(it, now) }?.drawing ?: return@mapNotNull null
            tile to (read[tile]?.takeIf { it.first == drawing } ?: (drawing to opened(drawing)))
        }.toMap()
        return read.mapNotNull { (tile, drawing) -> drawing.second?.let { tile to it } }.toMap()
    }

    private fun opened(drawing: TileDrawing): FriendDrawing? {
        if (drawing.format > TILE_FORMAT) return FriendDrawing(emptyMap(), emptyMap())
        if (!drawing.fits()) return null
        val art = unpackedArt(drawing.art)?.takeIf { it.fits(drawing.starts.size) } ?: return null
        val scenes = mutableMapOf<TileSize, Scene>()
        val canvases = mutableMapOf<TileSize, TileArt>()
        for (size in art.sizes) {
            if (size.scene?.refusedLink() != null || size.scene == null) continue
            val one = art.copy(sizes = listOf(size)).forFriends()
            val wire = one.published().takeIf { it.brokenBound() == null } ?: continue
            val at = TileSize(size.cols, size.rows)
            scenes[at] = wire
            if (one.keepsBack()) canvases[at] = one
        }
        return if (scenes.isEmpty()) null else FriendDrawing(scenes, canvases)
    }
}
