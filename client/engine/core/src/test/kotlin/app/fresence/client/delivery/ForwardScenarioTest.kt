package app.fresence.client.delivery

import app.fresence.client.NextHarness
import app.fresence.client.RecordingLogger
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.RoomId
import com.squareup.wire.Instant
import fresence.content.v1.Avatar
import fresence.content.v1.Content
import fresence.content.v1.Forwarded
import fresence.content.v1.Forwards
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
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
    val forwarded = Forwarded(item.author.bytes, ByteString.EMPTY, item.seq, item.at, item.content)
    val out = identity.crypto.send(room.bytes.toByteArray(), Content(forwards = Forwards(listOf(forwarded))).encode())
    val request = SendMessageRequest(group_id = room.bytes, epoch = out.epoch, message = out.wire.toByteString())
    core.session.call { core.grpc.create(RoomServiceClient::class).SendMessage().execute(request) }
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

        assertEquals(listOf<Any?>("not_member"), back.log.fields(DROPPED).map { it["reason"] })
        assertEquals(listOf("card"), back.held(room).filter { it.author == bobId }.map { it.key })
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
