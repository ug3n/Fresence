package app.fresence.client.delivery

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.awaitWhere
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.PendingKind
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private fun RoomServiceClient.recording(sent: MutableStateFlow<Set<ByteString>>): RoomServiceClient = object : RoomServiceClient by this {
    override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
        val call = this@recording.SendMessage()
        return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
            override suspend fun execute(request: SendMessageRequest): SendMessageResponse =
                call.execute(request).also { sent.update { it + request.group_id } }
        }
    }
}

private fun RoomServiceClient.refusing(room: ByteString): RoomServiceClient = object : RoomServiceClient by this {
    override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
        val call = this@refusing.SendMessage()
        return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
            override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                if (request.group_id == room) throw GrpcException(GrpcStatus.INVALID_ARGUMENT, "refused")
                return call.execute(request)
            }
        }
    }
}

class CardPublisherScenarioTest {
    @Test
    fun aRoomThatRefusesTheCardDoesNotKeepTheCardFromTheOtherRooms() = scenario {
        val refused = AtomicReference<ByteString?>(null)
        val ann = harness.device("ann", wrapRoomService = { real ->
            object : RoomServiceClient by real {
                override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
                    val call = real.SendMessage()
                    return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                        override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                            if (request.group_id == refused.get()) throw GrpcException(GrpcStatus.INVALID_ARGUMENT, "refused")
                            return call.execute(request)
                        }
                    }
                }
            }
        }).also { it.createAccount("Ann") }
        val friend = friend()
        val blocked = ann.createRoom("Blocked")
        val open = ann.createRoom("Open")
        friend.joinAndWait(ann.invite(blocked, maxUses = 1, ttl = 1.days))
        friend.joinAndWait(ann.invite(open, maxUses = 1, ttl = 1.days))
        val annId = ann.account()
        refused.set(blocked.bytes)

        ann.rename("Ann renamed")

        val seen = friend.awaitModel(30.seconds) { it.cards[open]?.get(annId)?.card?.name == "Ann renamed" }
        assertEquals("Ann renamed", seen.cards[open]?.get(annId)?.card?.name)
    }

    @Test
    fun aCardARoomRefusedGoesOutAfterARestartThatBringsNothingNew() = scenario {
        val refused = AtomicReference<ByteString?>(null)
        val told = CompletableDeferred<Unit>()
        val phone = harness.device("phone", wrapRoomService = { real ->
            object : RoomServiceClient by real {
                override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
                    val call = real.SendMessage()
                    return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                        override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                            if (request.group_id != refused.get()) return call.execute(request)
                            told.complete(Unit)
                            throw GrpcException(GrpcStatus.INVALID_ARGUMENT, "refused")
                        }
                    }
                }
            }
        }).also { it.createAccount("Ann") }
        val room = phone.createRoom("Friends")
        val friend = friend()
        friend.joinAndWait(phone.invite(room, maxUses = 1, ttl = 1.days))
        val annId = phone.account()
        friend.awaitModel("the first card at the friend", 30.seconds) { it.cards[room]?.get(annId)?.card?.name == "Ann" }
        refused.set(room.bytes)
        phone.rename("Annie")
        told.await()
        phone.awaitModel("the writes of the account are sent", 30.seconds) { m -> m.pending.none { it.kind == PendingKind.Account } }
        phone.kill()

        harness.device("phone", home = phone.home)

        val seen = friend.awaitModel("the card at the friend", 30.seconds) { it.cards[room]?.get(annId)?.card?.name == "Annie" }
        assertEquals("Annie", seen.cards[room]?.get(annId)?.card?.name)
    }

    @Test
    fun anOfflineEditRevertedBeforeTheKillNeverReachesAFriend() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val room = phone.createRoom("Friends")
        val friend = friend()
        friend.joinAndWait(phone.invite(room, maxUses = 1, ttl = 1.days))
        val annId = phone.account()
        friend.awaitModel("the first card at the friend", 30.seconds) { it.cards[room]?.get(annId)?.card?.name == "Ann" }
        val seen = CopyOnWriteArrayList<String>()
        val watching = launch { friend.model.collect { model -> model.cards[room]?.get(annId)?.card?.name?.let(seen::add) } }

        harness.setOffline(true)
        phone.rename("Annie")
        phone.core.stores.outbox.state.awaitWhere(30.seconds, "the room card queued", { "${it.writes.size} rows" }) { box ->
            box.writes.any { Content.ADAPTER.decode(it.content).card?.name == "Annie" }
        }
        phone.rename("Ann")
        phone.kill()
        harness.setOffline(false)
        friend.core.setNetwork(Network(available = true, metered = false))
        val back = harness.device("phone", home = phone.home)
        back.awaitModel("the queued edits are sent", 60.seconds) { m -> m.pending.none { it.kind == PendingKind.Account } }
        back.core.stores.outbox.state.awaitWhere(60.seconds, "the queued rows are sent", { "${it.writes.size} rows" }) { it.writes.isEmpty() }
        friend.core.rooms.refresh()
        watching.cancel()

        assertEquals("Ann", friend.model.value.cards[room]?.get(annId)?.card?.name)
        assertEquals(setOf("Ann"), seen.toSet())
    }

    @Test
    fun aStaleCardFromAnotherDeviceIsRewrittenButNotWithoutEnd() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val room = phone.createRoom("Friends")
        val friend = friend()
        friend.joinAndWait(phone.invite(room, maxUses = 1, ttl = 1.days))
        val annId = phone.account()
        lateinit var laptopRooms: RoomServiceClient
        // The laptop only makes stale cards: a repair of its own would spend a second budget of posts, or not, by timing.
        val laptop = harness.device("laptop", wrapRoomService = { real ->
            laptopRooms = real
            real.refusing(room.bytes)
        })
        laptop.joinAccountOf(phone)
        laptop.awaitModel("the card on the laptop", 30.seconds) { it.cards[room]?.get(annId)?.card?.name == "Ann" }

        suspend fun friendsCard(name: String, after: Long): Long {
            val model = friend.awaitModel("the card $name after $after", 30.seconds) {
                val card = it.cards[room]?.get(annId)
                card != null && card.seq > after && card.card.name == name
            }
            return checkNotNull(model.cards[room]?.get(annId)).seq
        }

        suspend fun staleFromTheLaptop(): Long {
            laptop.core.rooms.refresh()
            val content = Content(card = Card(name = "Old")).encodeByteString().toByteArray()
            val out = laptop.identity.crypto.send(room.bytes.toByteArray(), content, supersedes = null) { emptyList() }
            val request = SendMessageRequest(group_id = room.bytes, epoch = out.epoch, message = out.wire.toByteString())
            return laptopRooms.SendMessage().execute(request).seq
        }

        var latest = friendsCard("Ann", after = 0)
        phone.kill()
        val sent = MutableStateFlow(emptySet<ByteString>())
        val back = harness.device("phone", home = phone.home, wrapRoomService = { real -> real.recording(sent) })
        repeat(2) {
            back.core.cards.publish(room)
            latest = friendsCard("Ann", after = latest)
        }
        repeat(2) {
            latest = friendsCard("Ann", after = staleFromTheLaptop())
        }

        val last = staleFromTheLaptop()
        friendsCard("Old", after = last - 1)
        back.awaitModel("the third stale card at the phone", 30.seconds) { it.cards[room]?.get(annId)?.card?.name == "Old" }
        // The publisher takes rooms in order, so a card of a later room leaves after any rewrite of this one.
        val later = back.createRoom("Later")
        sent.first { later.bytes in it }
        friend.core.rooms.refresh()

        assertEquals(last, friend.model.value.cards[room]?.get(annId)?.seq)
    }

    @Test
    fun aCardAnOlderAppOfTheAccountWroteWithTheOwnersFieldsIsNotRewritten() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val room = phone.createRoom("Friends")
        val annId = phone.account()
        val shown = phone.awaitModel("the phone listed on its card", 30.seconds) { it.cards[room]?.get(annId)?.card?.devices?.size == 1 }
        val card = checkNotNull(shown.cards[room]?.get(annId)).card
        val sent = MutableStateFlow(emptySet<ByteString>())
        phone.kill()
        lateinit var rooms: RoomServiceClient
        val back = harness.device("phone", home = phone.home, wrapRoomService = { real -> real.recording(sent).also { rooms = real } })
        back.core.rooms.refresh()

        val olderCard = Content(card = card.copy(devices = card.devices.map { it.copy(sends_readings = true) })).encodeByteString().toByteArray()
        val out = back.identity.crypto.send(room.bytes.toByteArray(), olderCard, supersedes = null) { emptyList() }
        val request = SendMessageRequest(group_id = room.bytes, epoch = out.epoch, message = out.wire.toByteString())
        val older = rooms.SendMessage().execute(request).seq
        back.awaitModel("the older app's card", 30.seconds) { (it.cards[room]?.get(annId)?.seq ?: 0) >= older }
        val later = back.createRoom("Later")
        sent.first { later.bytes in it }
        back.core.rooms.refresh()

        assertEquals(older, back.model.value.cards[room]?.get(annId)?.seq)
    }

    @Test
    fun beingRemovedFromARoomLogsNoFailedCardPublish() = scenario {
        val phone = harness.device("kicked").also { it.createAccount("Ann") }
        val friend = friend()
        val gone = friend.createRoom("Gone")
        val kept = friend.createRoom("Kept")
        phone.joinAndWait(friend.invite(gone, maxUses = 1, ttl = 1.days))
        phone.joinAndWait(friend.invite(kept, maxUses = 1, ttl = 1.days))
        val annId = phone.account()

        friend.rooms.kick(gone, annId)
        phone.awaitModel(30.seconds) { model -> model.rooms.none { it.id == gone } }
        phone.rename("Ann renamed")
        friend.awaitModel(30.seconds) { it.cards[kept]?.get(annId)?.card?.name == "Ann renamed" }

        assertEquals(emptyList(), phone.log.problems().filter { "publish" in it })
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)

        private var sharedFriend: TestDevice? = null

        private suspend fun friend(): TestDevice = sharedFriend ?: harness.device("friend").also { it.createAccount("Bob") }.also { sharedFriend = it }
    }
}
