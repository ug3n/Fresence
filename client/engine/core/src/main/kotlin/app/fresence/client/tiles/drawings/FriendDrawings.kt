package app.fresence.client.tiles.drawings

import app.fresence.client.store.unpackedArt
import app.fresence.client.tiles.forFriends
import app.fresence.client.tiles.keepsBack
import app.fresence.client.tiles.published
import app.fresence.client.tiles.refusedLink
import app.fresence.model.AccountId
import app.fresence.model.HeldDrawing
import app.fresence.model.RoomId
import app.fresence.model.ShownDrawing
import app.fresence.model.brokenBound
import app.fresence.model.fits
import app.fresence.model.momentAt
import app.fresence.model.scene.FriendTile
import app.fresence.model.scene.TileSize
import app.fresence.model.shownDrawing
import app.fresence.model.toInstant
import app.fresence.protocol.TILE_FORMAT
import fresence.content.v1.Scene
import fresence.content.v1.TileArt
import fresence.content.v1.TileDrawing
import okio.ByteString
import kotlin.time.Instant

/**
 * What one member drew of a tile, current until [until]; [devices] are those their card reads it from. No scenes for a drawing
 * of a later format: the viewer shows the tile's name in its place.
 */
internal class FriendDrawing(
    val scenes: Map<TileSize, Scene>,
    val canvases: Map<TileSize, TileArt>,
    val devices: Set<ByteString>,
    val since: Instant,
    val until: Instant,
)

/** [changesAt] is when time alone changes the reading: a moment starts, a drawing ends or a withdrawal under which one lies does. */
internal class FriendReading(val drawings: Map<FriendTile, FriendDrawing>, val changesAt: Instant?)

/** The drawings other members published, each unpacked once a moment for as long as it is shown. */
internal class FriendDrawings {
    private data class Source(val drawing: TileDrawing, val devices: Set<ByteString>, val moment: Int)

    private var read = mapOf<FriendTile, Pair<Source, FriendDrawing?>>()

    /** [tiles] are those the members' cards name, each with the devices a card names for it; [now] is server time. */
    fun of(tiles: Map<FriendTile, Set<ByteString>>, held: (RoomId, AccountId) -> Map<String, List<HeldDrawing>>, now: Instant): FriendReading {
        val ofOwners = HashMap<Pair<RoomId, AccountId>, Map<String, List<HeldDrawing>>>()
        val changes = mutableListOf<Instant>()
        read = tiles.mapNotNull { (tile, named) ->
            val ofTile = ofOwners.getOrPut(tile.room to tile.owner) { held(tile.room, tile.owner) }[tile.tile] ?: return@mapNotNull null
            changes += ofTile.mapNotNull { it.withdrawal?.until?.toInstant() }
            val shown = shownDrawing(ofTile, now) ?: return@mapNotNull null
            val moment = shown.drawing.momentAt(now).moment
            shown.drawing.starts.getOrNull(moment + 1)?.let { changes += it.toInstant() }
            shown.drawing.valid_until?.let { changes += it.toInstant() }
            val source = Source(shown.drawing, named.ifEmpty { setOf(shown.device) }, moment)
            tile to (read[tile]?.takeIf { it.first == source } ?: (source to opened(shown, source.devices, moment)))
        }.toMap()
        val drawings = read.mapNotNull { (tile, drawing) -> drawing.second?.let { tile to it } }.toMap()
        return FriendReading(drawings, changes.filter { it > now }.minOrNull())
    }

    private fun opened(shown: ShownDrawing, devices: Set<ByteString>, moment: Int): FriendDrawing? {
        val drawing = shown.drawing
        val since = drawing.starts.firstOrNull()?.toInstant() ?: return null
        val until = drawing.valid_until?.toInstant() ?: since
        if (drawing.format > TILE_FORMAT) return FriendDrawing(emptyMap(), emptyMap(), devices, since, until)
        if (!drawing.fits()) return null
        val art = unpackedArt(drawing.art)?.takeIf { it.fits(drawing.starts.size) } ?: return null
        val scenes = mutableMapOf<TileSize, Scene>()
        val canvases = mutableMapOf<TileSize, TileArt>()
        for (size in art.sizes) {
            if (size.scene == null) continue
            val scene = size.sceneAt(moment)
            if (scene.refusedLink() != null) continue
            val one = art.copy(sizes = listOf(size.copy(scene = scene, later = emptyList()))).forFriends()
            val wire = one.published().takeIf { it.brokenBound() == null } ?: continue
            val at = TileSize(size.cols, size.rows)
            scenes[at] = wire
            if (one.keepsBack()) canvases[at] = one
        }
        return if (scenes.isEmpty()) null else FriendDrawing(scenes, canvases, devices, since, until)
    }
}
