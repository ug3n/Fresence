package app.fresence.client.tiles

import app.fresence.client.delivery.ContentStore
import app.fresence.client.delivery.ContentWriter
import app.fresence.client.delivery.HeldTile
import app.fresence.client.delivery.heldTile
import app.fresence.client.delivery.objectKey
import app.fresence.client.delivery.publish.memberRooms
import app.fresence.client.delivery.tileStateKey
import app.fresence.client.delivery.tileViewKey
import app.fresence.client.identity.AddedDevice
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.PrivacyFlow
import app.fresence.client.rooms.RoomsState
import app.fresence.client.tiles.drawings.heldDrawings
import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.HeldDrawing
import app.fresence.model.MemberCard
import app.fresence.model.RoomId
import app.fresence.model.cardFor
import app.fresence.model.scene.FriendTile
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.placedTiles
import app.fresence.model.scene.programRef
import app.fresence.model.scene.programTile
import app.fresence.model.tiles.LogHead
import app.fresence.protocol.OFF_CARD_TILES_MAX
import fresence.content.v1.Content
import fresence.content.v1.Device
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.TileTouches
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import okio.ByteString

/** By tile, the other device of the account that has to draw it for a room of `shown` and has none of its drawings in `drawn`. */
internal fun AccountContent.awaitedDrawings(here: ByteString, shown: Map<RoomId, Set<String>>, drawn: Set<ElementRef>): Map<String, Device> {
    val drawers = devices.associateBy { it.device_id } - here
    return shown.flatMap { (room, tiles) -> cardFor(this, room).placedTiles().filter { it.element in tiles.map(TILE_PREFIX::plus) } }
        .filterNot { it in drawn }
        .mapNotNull { ref -> drawers[ref.device]?.let { ref.element.removePrefix(TILE_PREFIX) to it } }
        .toMap()
}

private fun Layout.namedTiles(shows: (Widget) -> Boolean): List<Pair<String, ByteString>> = (row + detail + off_card.take(OFF_CARD_TILES_MAX))
    .filter(shows)
    .mapNotNull { widget ->
        widget.programRef?.takeIf { it.element.startsWith(TILE_PREFIX) }?.let { it.element.removePrefix(TILE_PREFIX) to it.device }
    }

/** The rooms of the account over what delivery holds of them. */
internal class OwnTileRooms(
    private val shownState: StateFlow<IdentityState>,
    private val rooms: StateFlow<RoomsState>,
    private val synced: StateFlow<Boolean>,
    private val privacy: PrivacyFlow,
    private val store: ContentStore,
    private val writer: ContentWriter,
    private val catchUp: suspend (Collection<ByteString>) -> Unit,
    private val cursor: suspend (ByteArray) -> Long?,
    private val nameIn: (RoomId, AccountId) -> String?,
    private val cards: StateFlow<Map<RoomId, Map<AccountId, MemberCard>>>,
    private val addedDevice: AddedDevice,
) : TileRooms {
    override val changes: Flow<Unit> = merge(
        cards.map { },
        store.changed.map { },
        writer.queued.map { },
        shownState.map { },
        rooms.map { },
        synced.map { },
        privacy.map { },
    )

    private val ready get() = shownState.value as? IdentityState.Ready

    override fun shown(): Map<RoomId, Set<String>> {
        val me = ready ?: return emptyMap()
        val hidden = privacy.at(me).hiddenRooms
        return memberRooms(rooms.value, me).associateWith { room ->
            if (room in hidden) return@associateWith emptySet()
            val layout = cardFor(me.content, room).layout
            (layout?.row.orEmpty() + layout?.detail.orEmpty())
                .mapNotNull { it.programTile }
                .filterTo(HashSet()) { it in me.content.tiles }
        }
    }

    override fun kept(): Set<String> = ready?.content?.tiles?.keys.orEmpty()

    override fun draws(): (String) -> Boolean = addedDevice.draws()

    override fun silent(): Boolean = !synced.value || ready.let { it == null || privacy.at(it).incognito }

    override fun published(room: RoomId): Set<String> {
        val me = ready?.account ?: return emptySet()
        val logged = store.tiles(room.bytes).filter { it.author == me && it.content.tile_view != null }.map { it.content }
        val queued = writer.queued(room.bytes.toByteArray())
        val views = (logged + queued).mapNotNull { it.tile_view?.tile }.toSet()
        val gone = queued.mapNotNull { it.tombstone?.removed?.tile_view?.tile }
            .filterTo(HashSet()) { tile -> queued.last { objectKey(it) == tileViewKey(tile) }.tombstone != null }
        return views - gone
    }

    override fun cardTiles(): Map<FriendTile, Set<ByteString>> {
        val me = ready?.account ?: return emptyMap()
        val named = HashMap<FriendTile, Set<ByteString>>()
        for ((room, members) in cards.value) {
            for ((owner, member) in members) {
                // Of the own card only a program widget has no scene of another device, so only a drawing can bring it here.
                val layout = member.card.layout ?: continue
                for ((tile, device) in layout.namedTiles { owner != me || it.program != null }) {
                    val of = FriendTile(room, owner, tile)
                    named[of] = named[of].orEmpty() + listOfNotNull(device.takeIf { it.size > 0 })
                }
            }
        }
        return named
    }

    override fun drawings(room: RoomId, owner: AccountId): Map<String, List<HeldDrawing>> =
        heldDrawings(store.tiles(room.bytes).filter { it.author == owner }.map { it.device.bytes to it.content })

    override fun held(room: RoomId, tile: String, unwritten: TileTouches?, owner: AccountId?): HeldTile? {
        val me = ready ?: return null
        val members = rooms.value.rooms[room]?.policy?.members?.map { AccountId(it.account) }?.toSet() ?: return null
        val queued = writer.queued(room.bytes.toByteArray()) + listOfNotNull(unwritten?.let { Content(tile_touches = it) })
        return heldTile(store.tiles(room.bytes), queued, owner ?: me.account, tile, me.account, me.device) { it.author in members }
    }

    override fun touchesKeys(room: RoomId): Set<String> =
        store.touchesKeys(room.bytes) + writer.queued(room.bytes.toByteArray()).filter { it.tile_touches != null }.mapNotNull(::objectKey)

    override fun account(): AccountId? = ready?.account

    override fun people(room: RoomId, owner: AccountId?): Map<String, String> {
        val members = rooms.value.rooms[room]?.policy?.members.orEmpty().map { AccountId(it.account) }
        return namesByWho(members, owner ?: account()) { nameIn(room, it) }
    }

    override suspend fun head(room: RoomId): LogHead? {
        catchUp(listOf(room.bytes))
        val at = store.newestTime(room.bytes)
        return cursor(room.bytes.toByteArray())?.let { seq -> at?.let { LogHead(seq, it) } }
    }

    override suspend fun write(room: RoomId, content: Content) = writer.write(room.bytes.toByteArray(), content)

    override suspend fun restate(room: RoomId, content: Content) = writer.write(room.bytes.toByteArray(), content, restating = account())

    override fun unsent(room: RoomId, tile: String): Boolean =
        writer.queuedKeys(room.bytes.toByteArray()).let { tileViewKey(tile) in it || tileStateKey(tile) in it }
}
