package app.fresence.client.delivery

import app.fresence.client.NextHarness
import app.fresence.client.RecordingLogger
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.client.showDeviceCode
import app.fresence.model.AccountId
import app.fresence.model.RoomId
import com.squareup.wire.GrpcCall
import com.squareup.wire.Instant
import fresence.content.v1.Avatar
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.content.v1.Forwarded
import fresence.content.v1.Forwards
import fresence.local.v1.GroupRow
import fresence.rooms.v1.GetWelcomesRequest
import fresence.rooms.v1.GetWelcomesResponse
import fresence.rooms.v1.RequestJoinRequest
import fresence.rooms.v1.RequestJoinResponse
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import kotlinx.coroutines.CompletableDeferred
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.toJavaInstant

private val TTL = 1.days
private const val DROPPED = "warn:content_forward_dropped"
private const val WRONG_SENDER = "warn:content_forward_sender"

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private fun TestDevice.held(room: RoomId): List<Written> = ContentStore(core.stores.mls, RecordingLogger()).all(room.bytes)

private suspend fun TestDevice.awaitCard(room: RoomId, of: AccountId, name: String) =
    awaitModel("${this.name} sees the card of $name") { it.cards[room]?.get(of)?.card?.name == name }

private class Item(val author: AccountId, val seq: Long, val at: Instant, val content: Content)

private fun TestDevice.cardOf(room: RoomId, author: AccountId): Item {
    val card = held(room).single { it.author == author && it.key == "card" }
    return Item(author, card.seq, card.receivedAt.toJavaInstant(), card.content)
}

private suspend fun TestDevice.forward(room: RoomId, item: Item) {
    core.rooms.refresh()
    val forwarded = Forwarded(
        author = item.author.bytes,
        seq = item.seq,
        received_at = item.at,
        first_seq = item.seq,
        first_received_at = item.at,
        content = item.content,
    )
    val out = identity.crypto.send(room.bytes.toByteArray(), Content(forwards = Forwards(listOf(forwarded))).encode())
    val request = SendMessageRequest(group_id = room.bytes, epoch = out.epoch, message = out.wire.toByteString())
    core.session.call { core.grpc.create(RoomServiceClient::class).SendMessage().execute(request) }
}

private fun TestDevice.groupRow(room: RoomId): GroupRow = GroupRow.ADAPTER.decode(checkNotNull(core.stores.mls.row("group", room.bytes)))

private class HeldWelcomes(private val room: RoomId) {
    val seen = CompletableDeferred<Unit>()
    val asked = CompletableDeferred<Unit>()
    val open = AtomicBoolean()

    fun wrap(client: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by client {
        override fun RequestJoin(): GrpcCall<RequestJoinRequest, RequestJoinResponse> {
            val call = client.RequestJoin()
            return object : GrpcCall<RequestJoinRequest, RequestJoinResponse> by call {
                override suspend fun execute(request: RequestJoinRequest): RequestJoinResponse = call.execute(request).also { asked.complete(Unit) }
            }
        }

        override fun GetWelcomes(): GrpcCall<GetWelcomesRequest, GetWelcomesResponse> {
            val call = client.GetWelcomes()
            return object : GrpcCall<GetWelcomesRequest, GetWelcomesResponse> by call {
                override suspend fun execute(request: GetWelcomesRequest): GetWelcomesResponse {
                    val answer = call.execute(request)
                    if (open.get()) return answer
                    val (held, passed) = answer.welcomes.partition { it.group_id == room.bytes }
                    if (held.isNotEmpty()) seen.complete(Unit)
                    return answer.copy(welcomes = passed)
                }
            }
        }
    }
}

class ForwardScenarioTest {
    @Test
    fun aForwardReadTogetherWithTheJoinShowsTheCardOfAFriendWhoIsOff() = scenario {
        val ann = harness.person("Ann")
        val bob = harness.person("Bob")
        val cleo = harness.person("Cleo")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bobId = bob.account()
        ann.awaitCard(room, bobId, "Bob")
        bob.stop()
        val link = ann.invite(room, 1, TTL)
        ann.stop()
        cleo.join(link)
        cleo.stop()

        val host = harness.device("Ann", home = ann.home)
        host.awaitModel("the host added Cleo") { m -> m.rooms.any { it.id == room && it.members.size == 3 } }
        host.forward(room, host.cardOf(room, bobId))
        val newcomer = harness.device("Cleo", home = cleo.home)

        newcomer.awaitCard(room, bobId, "Bob")
    }

    @Test
    fun theSameForwardFromAMemberWhoDidNotAddTheNewcomerShowsNothing() = scenario {
        val ann = harness.person("Ann")
        val bob = harness.person("Bob")
        val dan = harness.person("Dan")
        val cleo = harness.person("Cleo")
        val room = ann.createRoom("Home")
        dan.joinAndWait(ann.invite(room, 1, TTL))
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bobId = bob.account()
        dan.awaitCard(room, bobId, "Bob")
        bob.stop()
        cleo.joinAndWait(ann.invite(room, 1, TTL))
        cleo.stop()

        dan.forward(room, dan.cardOf(room, bobId))
        val back = harness.device("Cleo", home = cleo.home)
        back.log.awaitCount(1, WRONG_SENDER)

        assertEquals(emptyList(), back.held(room).filter { it.author == bobId }.map { it.key })
        assertNull(back.model.value.cards[room]?.get(bobId))
    }

    @Test
    fun aRemovalBetweenTwoForwardsReadInOneRunStopsOnlyTheSecond() = scenario {
        val ann = harness.person("Ann")
        val bob = harness.person("Bob")
        val cleo = harness.person("Cleo")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bobId = bob.account()
        ann.awaitCard(room, bobId, "Bob")
        bob.stop()
        cleo.joinAndWait(ann.invite(room, 1, TTL))
        cleo.stop()

        val card = ann.cardOf(room, bobId)
        ann.forward(room, card)
        ann.kick(room, bobId)
        ann.forward(room, Item(bobId, card.seq, card.at, Content(avatar = Avatar(image = ByteString.of(1)))))
        val back = harness.device("Cleo", home = cleo.home)
        back.log.awaitCount(1, DROPPED)

        assertEquals(listOf<Any?>(mapOf("not_member" to 1)), back.log.fields(DROPPED).map { it["dropped"] })
        assertEquals(listOf("card"), back.held(room).filter { it.author == bobId }.map { it.key })
    }

    @Test
    fun theAuthorOfALinkDoesNotForwardToADeviceThatItsOwnAccountAdded() = scenario {
        val ann = harness.person("Ann")
        val phone = harness.person("Bob")
        val dan = harness.person("Dan")
        val room = ann.createRoom("Home")
        phone.joinAndWait(ann.invite(room, 1, TTL))
        dan.joinAndWait(ann.invite(room, 1, TTL))
        val annId = ann.account()
        val danId = dan.account()
        ann.awaitCard(room, danId, "Dan")
        phone.awaitCard(room, danId, "Dan")
        dan.stop()
        val link = ann.invite(room, 1, TTL)
        ann.stop()
        val held = HeldWelcomes(room)
        val laptop = harness.device("Bob laptop", wrapRoomService = held::wrap, joinAnswerWait = Duration.ZERO)
        phone.addDevice(laptop.showDeviceCode())
        laptop.account()
        held.seen.await()
        laptop.join(link)
        held.asked.await()
        held.open.set(true)
        laptop.core.rooms.refresh()
        laptop.awaitModel("the laptop is in the room") { m -> m.rooms.any { it.id == room && !it.joining } }
        assertEquals(annId.bytes, laptop.groupRow(room).inviter_account)
        laptop.stop()

        val host = harness.device("Ann", home = ann.home)
        val real = phone.cardOf(room, danId)
        host.account()
        host.forward(room, Item(danId, real.seq, real.at, Content(card = Card(name = "Forged"))))
        phone.forward(room, real)
        val back = harness.device("Bob laptop", home = laptop.home)
        back.awaitModel("a card of Dan") { it.cards[room]?.get(danId)?.card != null }

        assertEquals("Dan", back.held(room).single { it.author == danId && it.key == "card" }.content.card?.name)
        assertEquals(1, back.log.fields(WRONG_SENDER).size)
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
