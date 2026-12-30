package app.fresence.client.delivery.cards

import app.fresence.client.delivery.ContentStore
import app.fresence.client.delivery.ContentWriter
import app.fresence.client.delivery.RefusedWrites
import app.fresence.client.delivery.Republish
import app.fresence.client.delivery.TurnedDown
import app.fresence.client.identity.IdentityState
import app.fresence.client.rooms.Rooms
import app.fresence.client.rpc.OutboxLoop
import app.fresence.client.rpc.SendOutcome
import app.fresence.client.rpc.isIoOutcome
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Reconnect
import app.fresence.model.ClientError
import app.fresence.model.RoomId
import app.fresence.model.withoutOwnerFields
import fresence.content.v1.Card
import fresence.content.v1.Content
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val RETRY_FALLBACK = 1.seconds
private val OFFLINE_WAIT = 10.seconds
private val FAILED_WAIT = 1.minutes
private const val CARD = "card"

// Two devices that project the same account differently would otherwise rewrite each other without end.
private const val POSTS_OF_A_CARD = 2

// Writes this account's card into every room it is a member of, as an application message of the room group. A room is
// written when the card the account data asks for differs from the newest one of this account its log holds, and when
// asked to (force). The record of what is published is the log.
internal class CardPublisher(
    private val env: CoreEnv,
    private val identity: StateFlow<IdentityState>,
    private val rooms: Rooms,
    private val store: ContentStore,
    private val writer: ContentWriter,
    reconnect: Reconnect,
    private val roomCard: (RoomId) -> Card?,
) {
    private data class Due(val room: RoomId, val card: Card)

    private class Posted(val card: Card, val times: Int)

    private val republish = Republish()
    private val refused = RefusedWrites<RoomId>(env.pace)
    private val cardsTurnedDown = TurnedDown()
    val turnedDown: StateFlow<Set<RoomId>> get() = cardsTurnedDown.rooms
    private val posted = mutableMapOf<RoomId, Posted>()
    private val queue = OutboxLoop<Due>(
        name = "card_publish",
        log = env.log,
        pace = env.pace,
        reconnect = reconnect,
        first = RETRY_FALLBACK,
        cap = OFFLINE_WAIT,
        key = { it },
        next = ::due,
        send = ::write,
        classify = ::failed,
    )

    suspend fun run(): Unit = coroutineScope {
        launch { refused.wakeWhenDue(queue::wake) }
        queue.run()
    }

    fun force(room: RoomId) {
        if (room !in refused.held()) cardsTurnedDown.underWay(room)
        republish.request(room)
        queue.wake()
    }

    fun kick() {
        queue.wake()
    }

    private suspend fun due(): List<Due> {
        val ready = identity.value as? IdentityState.Ready ?: return emptyList()
        if (!rooms.synced.value) return emptyList()
        val member = rooms.state.value.rooms.filter { (_, entry) -> entry.policy?.members?.any { it.account == ready.account.bytes } == true }.keys
        return member.mapNotNull { room ->
            val card = roomCard(room) ?: return@mapNotNull null
            if (posted[room]?.card != card) posted.remove(room)
            val stale = known(room, ready) != card && (posted[room]?.times ?: 0) < POSTS_OF_A_CARD
            val owed = !refused.holds(room, card) && (room in republish.pending() || stale)
            Due(room, card).takeIf { owed && !writer.hasLeft(room.bytes.toByteArray()) }
        }
    }

    // An older app of the account does not know the owner's fields and copies them into the card it writes.
    private fun known(room: RoomId, ready: IdentityState.Ready): Card? =
        store.all(room.bytes).firstOrNull { it.key == CARD && it.author == ready.account && it.content.tombstone == null }
            ?.content?.card?.withoutOwnerFields()

    private suspend fun write(due: Due) {
        val (room, card) = due
        val asked = republish.snapshot()
        try {
            if (!writer.writeOrThrow(room.bytes.toByteArray(), Content(card = card))) return
        } catch (e: ClientError) {
            val held = refused.refuse(room, card, e)
            cardsTurnedDown.refused(room, e, held)
            if (!held) throw e
            env.log.warn("cards_publish_refused", "room_id" to room.bytes.hex(), cause = e)
            return
        }
        refused.accepted(room)
        cardsTurnedDown.underWay(room)
        if (room !in asked) posted[room] = Posted(card, (posted[room]?.times ?: 0) + 1)
        republish.settle(asked.filterKeys { it == room })
    }

    private fun failed(due: Due, e: Exception): SendOutcome {
        val io = e.isIoOutcome()
        if (io) {
            env.log.warn("cards_publish_failed", "room_id" to due.room.bytes.hex(), cause = e)
        } else {
            env.log.error("cards_publish_failed", "room_id" to due.room.bytes.hex(), cause = e)
        }
        return SendOutcome.Retry(FAILED_WAIT, reconnectCuts = io)
    }
}
