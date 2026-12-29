package app.fresence.client.delivery.cards

import app.fresence.client.delivery.ContentStore
import app.fresence.client.delivery.ContentWriter
import app.fresence.client.delivery.Written
import app.fresence.client.identity.IdentityState
import app.fresence.client.rooms.RoomPolicy
import app.fresence.client.rooms.Rooms
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.PerRoom
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.launchOwned
import app.fresence.model.AccountId
import app.fresence.model.MemberCard
import app.fresence.model.RoomId
import fresence.content.v1.Card
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

private const val CARD = "card"

// The cards of the account's rooms: the last "card" write of each member in the content store, and the writes this
// device makes of its own account's card.
internal class Cards(
    private val env: CoreEnv,
    private val identity: StateFlow<IdentityState>,
    private val rooms: Rooms,
    private val store: ContentStore,
    writer: ContentWriter,
    reconnect: Reconnect,
    roomCard: (RoomId) -> Card?,
) {
    private val jobs = SupervisorJob(env.scope.coroutineContext[Job])
    private val publisher = CardPublisher(env, identity, rooms, store, writer, reconnect, roomCard)

    val turnedDown: StateFlow<Set<RoomId>> get() = publisher.turnedDown

    private val built = PerRoom<Pair<List<Written>, RoomPolicy>, Map<AccountId, MemberCard>>()

    val state: StateFlow<Map<RoomId, Map<AccountId, MemberCard>>> = merge(store.changed.map { }, rooms.state.map { })
        .onStart { emit(Unit) }
        .map { read() }
        .stateIn(env.scope, SharingStarted.Eagerly, read())

    // The name on the last card of an account in a room, also after the account left it.
    fun lastName(room: RoomId, account: AccountId): String? =
        store.all(room.bytes).firstOrNull { it.key == CARD && it.author == account }?.content?.card?.name?.ifBlank { null }

    fun start() {
        launch { publisher.run() }
        launch { identity.collect { publisher.kick() } }
        launch { rooms.state.collect { publisher.kick() } }
        launch { rooms.synced.collect { publisher.kick() } }
        launch { store.changed.collect { publisher.kick() } }
    }

    fun close() {
        jobs.cancel()
    }

    fun publish(room: RoomId) = publisher.force(room)

    private fun read(): Map<RoomId, Map<AccountId, MemberCard>> = built.build(
        rooms.state.value.rooms,
        from = { room, entry -> entry.policy?.let { store.all(room.bytes) to it } },
        value = { (held, policy) -> cardsOf(held, policy) },
    )

    private fun cardsOf(held: List<Written>, policy: RoomPolicy): Map<AccountId, MemberCard>? {
        val members = policy.members.map { AccountId(it.account) }.toSet()
        val cards = held.filter { it.key == CARD && it.content.tombstone == null && it.author in members }
            .mapNotNull { w -> w.content.card?.let { w.author to MemberCard(it, w.seq, emptyMap()) } }
        return if (cards.isEmpty()) null else cards.toMap()
    }

    private fun launch(block: suspend () -> Unit) = env.launchOwned(jobs, block)
}
