package app.fresence.client

import app.fresence.client.crypto.MlsCrypto
import app.fresence.client.crypto.SigningDeviceKey
import app.fresence.client.crypto.SigningKey
import app.fresence.client.delivery.ContentIntake
import app.fresence.client.delivery.ContentWriter
import app.fresence.client.delivery.ForwardFacts
import app.fresence.client.delivery.RoomCardCheck
import app.fresence.client.delivery.applyWithdrawals
import app.fresence.client.delivery.withRoomsOfQueuedPosts
import app.fresence.client.identity.AccountGroupHost
import app.fresence.client.identity.Addressed
import app.fresence.client.identity.Check
import app.fresence.client.identity.GROUP_EXTENSION_KIND
import app.fresence.client.identity.Identity
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.accountGroupId
import app.fresence.client.identity.goneReason
import app.fresence.client.rooms.GatedRoomService
import app.fresence.client.rooms.ROOM_POLICY_KIND
import app.fresence.client.rooms.Rooms
import app.fresence.model.AccountId
import app.fresence.model.RoomId
import fresence.content.v1.Card
import fresence.local.v1.GroupRow
import fresence.rooms.v1.DeviceRef
import okio.ByteString
import okio.ByteString.Companion.toByteString

// The same row kind as GROUP in Rooms.kt.
private const val GROUP_ROW = "group"

internal class GroupGraph(private val base: BaseGraph, inviterName: () -> String, roomCard: (RoomId) -> Card?) {
    private val env = base.env
    private val stores = base.stores
    private val roomService = GatedRoomService(base.roomService, stores.mls)

    private val roomsRef: Lazy<Rooms> = lazy { rooms }

    private val writerRef: Lazy<ContentWriter> = lazy { writer }

    val identity: Identity = Identity(
        env, base.accountService, base.roomService, base.session, stores.keys, stores.sync, base.random, base.origin,
        ::openCrypto,
        RoomsAccountGroupHost(roomsRef),
        base.test.argon2,
        base.reconnect,
        base.serverClock,
        removed = stores.config.state.value.removed.goneReason,
    )

    private val contentIntake: ContentIntake = ContentIntake(
        env.log,
        base.contentStore,
        { leaf -> identity.expected.message(leaf, false) == Check.HOLDS },
        ::isAccountGroup,
        { group, plaintext -> writerRef.value.confirmed(group, plaintext) },
        { group -> writerRef.value.forgotten(group) },
        { group -> writerRef.value.dropEchoed(group) },
        { depart -> writerRef.value.departing(depart) },
        { group -> writerRef.value.unaddress(group) },
        ForwardFacts(
            own = { (identity.state.value as? IdentityState.Ready)?.account },
            addedBy = ::addedBy,
            leaves = { emptyList() },
        ),
    )

    val rooms: Rooms = Rooms(
        env, roomService, base.session, identity, stores.mls, base.random, base.origin, inviterName, contentIntake,
    )

    val catchUp: suspend (Collection<ByteString>) -> Unit = { groups ->
        rooms.catchUp(stores.outbox.state.value.withRoomsOfQueuedPosts(groups))
        stores.outbox.applyWithdrawals(base.contentStore, identity.state.value as? IdentityState.Ready, rooms.state.value.rooms.keys)
    }

    val writer: ContentWriter = ContentWriter(
        env, roomService, base.session, { identity.crypto }, stores.outbox, catchUp, base.reconnect, base.contentStore,
        { stores.keys.slotKey(base.random) }, ::accountGroup, base.serverClock,
        RoomCardCheck(::accountGroup) { group, card -> roomCard(RoomId(group)) == card },
    )

    fun isAccountGroup(group: ByteArray): Boolean = accountGroup()?.toByteArray().contentEquals(group)

    // Read from the row: the published rooms miss a room until its log was read once.
    private fun addedBy(group: ByteArray): AccountId? = stores.mls.row(GROUP_ROW, group.toByteString())
        ?.let { GroupRow.ADAPTER.decode(it).inviter_account }?.takeIf { it.size > 0 }?.let(::AccountId)

    private fun accountGroup(): ByteString? = (identity.state.value as? IdentityState.Ready)?.let { accountGroupId(it.account).toByteString() }

    private fun openCrypto(account: AccountId, key: SigningKey): MlsCrypto = MlsCrypto.open(
        account.bytes.toByteArray(),
        SigningDeviceKey(key),
        listOf(GROUP_EXTENSION_KIND, ROOM_POLICY_KIND),
        stores.mls,
        env.dispatchers.io,
        env.pace,
    )
}

private class RoomsAccountGroupHost(private val rooms: Lazy<Rooms>) : AccountGroupHost {
    override fun stage(groupId: ByteArray, welcomeFor: List<Addressed>, removed: List<DeviceRef>) = rooms.value.transport.stage(groupId, welcomeFor, removed)

    override suspend fun send(groupId: ByteArray) = rooms.value.transport.send(groupId).also { if (it) rooms.value.syncCommitted(groupId) }

    override fun unstage(groupId: ByteArray) = rooms.value.transport.unstage(groupId)

    override suspend fun committing(group: ByteArray, block: suspend () -> Unit) = rooms.value.committing(group, block)

    override fun heldRow(group: ByteArray) = rooms.value.heldRow(group)
}
