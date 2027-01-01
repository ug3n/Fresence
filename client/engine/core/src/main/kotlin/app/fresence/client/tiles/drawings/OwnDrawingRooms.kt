package app.fresence.client.tiles.drawings

import app.fresence.client.delivery.ContentStore
import app.fresence.client.delivery.ContentWriter
import app.fresence.client.delivery.logged
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.LoggedObject
import app.fresence.client.identity.accountGroupId
import app.fresence.client.identity.isRemoval
import app.fresence.client.identity.newestByKey
import app.fresence.model.HeldDrawing
import app.fresence.model.RoomId
import app.fresence.model.scene.programTile
import app.fresence.model.toInstant
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.content.v1.Incognito
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.time.Instant

private const val OPEN_TILES_KEY = "account/open_tiles/"

/** What the log of the account group says hides the tile from the room; null for one the room shows or before a card is read. */
internal fun hideOf(logged: Map<String, LoggedObject>, room: RoomId, tile: String, now: Instant): TileHide? {
    val hex = room.bytes.hex()
    val main = logged["account/main_card"] ?: return null
    val ofRoom = logged["account/room_cards/$hex"]
    val roomCard = ofRoom?.content?.account?.content?.room_cards?.get(hex)
    val card = roomCard ?: main.content.account?.content?.main_card ?: return null
    val cardPlace = if (roomCard == null) maxOf(main.valueSeq, ofRoom?.valueSeq ?: 0) else ofRoom.valueSeq
    val offCard = logged.filterKeys { it.startsWith(OPEN_TILES_KEY) }.values
    val open = offCard.flatMap { it.content.account?.content?.open_tiles?.values.orEmpty() }
        .any { room.bytes in it.rooms && it.widget?.names(tile) == true }
    val removed = logged["account/tiles/$tile"]?.takeIf { it.content.account?.isRemoval == true }
    val all = logged["account/incognito"]
    val inRoom = logged["account/room_incognito/$hex"]
    val hides = listOfNotNull(
        TileHide(maxOf(cardPlace, offCard.maxOfOrNull { it.valueSeq } ?: 0)).takeUnless { open || card.shows(tile) },
        removed?.let { TileHide(it.valueSeq) },
        all?.hideOf(all.content.account?.content?.incognito, now),
        inRoom?.hideOf(inRoom.content.account?.content?.room_incognito?.get(hex), now),
    )
    return hides.filter { it.until == null }.maxByOrNull { it.place } ?: hides.maxByOrNull { checkNotNull(it.until) }
}

private fun LoggedObject.hideOf(incognito: Incognito?, now: Instant): TileHide? {
    val until = (incognito ?: return null).until?.toInstant()
    return TileHide(valueSeq, until).takeIf { until == null || until > now }
}

private fun Card.shows(tile: String) = layout?.row.orEmpty().plus(layout?.detail.orEmpty()).any { it.names(tile) }

private fun Widget.names(tile: String) = programTile == tile || program?.tile == tile

internal fun heldDrawings(writes: List<Pair<ByteString, Content>>): Map<String, List<HeldDrawing>> = writes
    .mapNotNull { (device, content) -> content.drawnTile()?.let { Triple(it, device, content) } }
    .groupBy { it.first }
    .mapValues { (_, ofTile) ->
        ofTile.groupBy({ it.second }, { it.third }).map { (device, contents) ->
            HeldDrawing(
                device,
                contents.mapNotNull { it.tile_drawing }.lastOrNull(),
                contents.mapNotNull { it.tile_renewal }.lastOrNull(),
                contents.mapNotNull { it.tile_withdrawal }.lastOrNull(),
            )
        }
    }

private fun Content.drawnTile(): String? = tile_drawing?.tile ?: tile_renewal?.tile ?: tile_withdrawal?.tile

internal class OwnDrawingRooms(
    private val shownState: StateFlow<IdentityState>,
    override val changes: Flow<Unit>,
    private val shownTiles: () -> Map<RoomId, Set<String>>,
    private val silent: () -> Boolean,
    private val draws: () -> (tile: String) -> Boolean,
    private val store: ContentStore,
    private val writer: ContentWriter,
    private val cursor: suspend (ByteArray) -> Long?,
    private val now: () -> Instant,
) : DrawingRooms {
    private val ready get() = shownState.value as? IdentityState.Ready

    override fun device(): ByteString? = ready?.device?.bytes

    override fun rooms(): Map<RoomId, DrawingRoom> {
        val me = ready ?: return emptyMap()
        val group = accountGroupId(me.account)
        // A queued edit may still lose, so nothing drawn from it leaves before it is in the log.
        val waits = silent() || writer.queuedKeys(group).isNotEmpty()
        val draws = draws()
        val logged = store.all(group.toByteString()).filter { it.author == me.account }.map { it.logged() }.newestByKey()
        val at = now()
        return shownTiles().mapValues { (room, tiles) ->
            val own = store.tiles(room.bytes).filter { it.author == me.account }.map { it.device.bytes to it.content }
            val queued = writer.queued(room.bytes.toByteArray()).map { me.device.bytes to it }
            DrawingRoom(heldDrawings(own + queued), if (waits) emptySet() else tiles, draws) { hideOf(logged, room, it, at) }
        }
    }

    override suspend fun place(room: RoomId): ReadPlace? {
        val account = cursor(accountGroupId((ready ?: return null).account)) ?: return null
        return ReadPlace(account, cursor(room.bytes.toByteArray()) ?: 0)
    }

    override suspend fun write(room: RoomId, content: Content) =
        writer.write(room.bytes.toByteArray(), content, restating = ready?.account?.takeIf { content.tile_withdrawal == null })
}
