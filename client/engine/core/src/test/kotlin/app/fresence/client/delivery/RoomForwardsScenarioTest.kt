package app.fresence.client.delivery

import app.fresence.client.NextHarness
import app.fresence.client.RecordingLogger
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.crypto.wireDuration
import app.fresence.client.crypto.wireOf
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.client.showDeviceCode
import app.fresence.client.stickerTexts
import app.fresence.model.AccountId
import app.fresence.model.RoomId
import app.fresence.model.StickerId
import app.fresence.model.stickerStacks
import com.squareup.wire.GrpcCall
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.Forwards
import fresence.content.v1.SectionContent
import fresence.rooms.v1.GetLogRequest
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
import kotlinx.coroutines.flow.first
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private val TTL = 1.days
private const val DROPPED = "warn:content_forward_dropped"
private const val NOT_QUEUED = "warn:forwards_not_queued"

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private fun TestDevice.held(room: RoomId): List<Written> = ContentStore(core.stores.mls, RecordingLogger()).all(room.bytes)

private fun TestDevice.keysOf(room: RoomId, author: AccountId): Set<String> = held(room).filter { it.author == author }.mapTo(HashSet()) { it.key }

private suspend fun TestDevice.awaitCard(room: RoomId, of: AccountId, name: String) =
    awaitModel("${this.name} sees the card of $name") { it.cards[room]?.get(of)?.card?.name == name }

private fun TestDevice.queuedForwards(): Int = core.stores.outbox.state.value.writes.count { Content.ADAPTER.decode(it.content).forwards != null }

private suspend fun TestDevice.awaitQueuedForwards() =
    core.stores.outbox.state.first { box -> box.writes.any { Content.ADAPTER.decode(it.content).forwards != null } }

private fun TestDevice.forwardSlot(room: RoomId): ByteString =
    Buffer().write(room.bytes).writeUtf8("forwards/0").hmacSha256(core.stores.keys.state.value.slot_key).substring(0, 16)

private suspend fun TestDevice.logged(room: RoomId): Set<ByteString> = core.session.call {
    core.grpc.create(RoomServiceClient::class).GetLog().execute(GetLogRequest(group_id = room.bytes))
}.entries.mapTo(HashSet()) { it.message }

private class SendGate {
    val shut = AtomicBoolean()
    val accepted = ConcurrentLinkedQueue<SendMessageRequest>()

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
            val call = real.SendMessage()
            return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                    if (shut.get()) throw IOException("offline")
                    return call.execute(request).also { accepted += request }
                }
            }
        }
    }
}

class RoomForwardsScenarioTest {
    private suspend fun person(name: String, gate: SendGate = SendGate()): TestDevice =
        harness.device(name, wrapRoomService = gate::wrap).also { it.createAccount(name) }

    @Test
    fun aDeletedStickerAndAnExpiredReadingOfAFriendWhoIsOffAreNotSent() = scenario {
        val gate = SendGate()
        val ann = person("Ann")
        val bob = person("Bob", gate)
        val cleo = person("Cleo")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val annId = ann.account()
        val bobId = bob.account()
        ann.awaitCard(room, bobId, "Bob")
        bob.stickText(room, annId, "Torn")
        val torn = ann.awaitModel { it.stickerTexts(room, annId) == listOf("Torn") }.stickerStacks(room).getValue(annId).shown.single()
        bob.tear(room, annId, StickerId(torn.sticker.id))
        bob.stickText(room, annId, "Kept")
        ann.awaitModel { it.stickerTexts(room, annId) == listOf("Kept") }
        gate.shut.set(true)
        val now = ann.held(room).maxOf { it.receivedAt }
        val old = Element(id = "old", observed_at = wireOf(now - 3.hours), valid_for = wireDuration(1.hours))
        val live = Element(id = "live", observed_at = wireOf(now), valid_for = wireDuration(5.hours))
        val out = bob.identity.crypto.send(room.bytes.toByteArray(), Content(section = SectionContent(elements = listOf(old, live))).encode())
        val request = SendMessageRequest(group_id = room.bytes, epoch = out.epoch, message = out.wire.toByteString())
        bob.core.session.call { bob.core.grpc.create(RoomServiceClient::class).SendMessage().execute(request) }
        ann.awaitModel("Ann holds the section") { ann.held(room).any { w -> w.author == bobId && w.content.section?.elements?.size == 2 } }
        bob.stop()

        cleo.joinAndWait(ann.invite(room, 1, TTL))
        cleo.awaitModel { it.stickerTexts(room, annId) == listOf("Kept") }

        val ofBob = cleo.held(room).filter { it.author == bobId }
        assertEquals(emptyList(), ofBob.filter { it.content.tombstone != null }.map { it.key })
        assertEquals(listOf("live"), ofBob.single { it.key == SECTION_KEY }.content.section?.elements?.map { it.id })
        assertTrue(ofBob.all { it.forwarded })
        assertEquals(emptyList(), cleo.log.fields(DROPPED))
    }

    @Test
    fun aMemberRemovedWhileTheForwardWaitsIsTakenOutOfIt() = scenario {
        val gate = SendGate()
        val ann = person("Ann", gate)
        val bob = person("Bob")
        val dan = person("Dan")
        val cleo = person("Cleo")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        dan.joinAndWait(ann.invite(room, 1, TTL))
        val bobId = bob.account()
        val danId = dan.account()
        ann.awaitCard(room, bobId, "Bob")
        ann.awaitCard(room, danId, "Dan")
        bob.stop()
        dan.stop()
        gate.shut.set(true)
        cleo.joinAndWait(ann.invite(room, 1, TTL))
        ann.awaitQueuedForwards()

        ann.kick(room, bobId)
        gate.shut.set(false)
        cleo.awaitCard(room, danId, "Dan")

        assertEquals(emptySet(), cleo.keysOf(room, bobId))
        assertEquals(emptyList(), cleo.log.fields(DROPPED))
    }

    @Test
    fun aRestartWithTheForwardInTheOutboxSendsItAndEmptiesTheQueue() = scenario {
        val gate = SendGate()
        val ann = person("Ann", gate)
        val bob = person("Bob")
        val cleo = person("Cleo")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bobId = bob.account()
        ann.awaitCard(room, bobId, "Bob")
        bob.stop()
        gate.shut.set(true)
        cleo.joinAndWait(ann.invite(room, 1, TTL))
        ann.awaitQueuedForwards()
        ann.kill()

        val back = harness.device("Ann", home = ann.home)
        cleo.awaitCard(room, bobId, "Bob")
        back.core.stores.outbox.state.first { back.queuedForwards() == 0 }
    }

    @Test
    fun aRestartBetweenTheAddAndTheOutboxStillSendsTheForward() = scenario {
        val ann = person("Ann")
        val bob = person("Bob")
        val cleo = person("Cleo")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bobId = bob.account()
        ann.awaitCard(room, bobId, "Bob")
        bob.stop()
        val link = ann.invite(room, 1, TTL)
        val outbox = File(ann.home.dir, "outbox.pb")
        val saved = outbox.takeIf { it.exists() }?.readBytes()
        outbox.delete()
        check(File(outbox, "in the way").mkdirs())
        cleo.joinAndWait(link)
        ann.log.awaitCount(1, NOT_QUEUED)
        ann.kill()
        outbox.deleteRecursively()
        saved?.let(outbox::writeBytes)

        harness.device("Ann", home = ann.home)
        cleo.awaitCard(room, bobId, "Bob")
    }

    @Test
    fun aForwardThatCouldNotBeQueuedIsQueuedLaterWithoutAnotherChange() = scenario {
        val ann = person("Ann")
        val bob = person("Bob")
        val cleo = person("Cleo")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bobId = bob.account()
        ann.awaitCard(room, bobId, "Bob")
        bob.stop()
        val link = ann.invite(room, 1, TTL)
        val outbox = File(ann.home.dir, "outbox.pb")
        outbox.delete()
        check(File(outbox, "in the way").mkdirs())
        cleo.joinAndWait(link)
        ann.log.awaitCount(1, NOT_QUEUED)
        outbox.deleteRecursively()

        cleo.awaitCard(room, bobId, "Bob")
    }

    @Test
    fun aNewcomerWhoIsOffDuringTheNextAddSeesTheFriendsAndTheServerHoldsOneForward() = scenario {
        val gate = SendGate()
        val ann = person("Ann", gate)
        val bob = person("Bob")
        val cleo = person("Cleo")
        val dan = person("Dan")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bobId = bob.account()
        ann.awaitCard(room, bobId, "Bob")
        bob.stop()
        val link = ann.invite(room, 2, TTL)
        ann.stop()
        cleo.join(link)
        cleo.stop()

        val host = harness.device("Ann", home = ann.home, wrapRoomService = gate::wrap)
        val slot = host.forwardSlot(room)
        fun forwards() = gate.accepted.filter { it.slot == slot }.map { it.message }
        harness.awaitOutside("the forward to Cleo", 30.seconds, { forwards().size }) { it == 1 }
        dan.joinAndWait(link)
        dan.awaitCard(room, bobId, "Bob")

        val sent = forwards()
        assertEquals(2, sent.size)
        assertEquals(listOf(sent.last()), sent.filter { it in host.logged(room) })
        harness.device("Cleo", home = cleo.home).awaitCard(room, bobId, "Bob")
    }

    @Test
    fun aPhoneWokenByAJoinRequestSendsTheForwardBeforeItSleeps() = scenario {
        val ann = person("Ann")
        val bob = person("Bob")
        val cleo = person("Cleo")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bobId = bob.account()
        ann.awaitCard(room, bobId, "Bob")
        bob.stop()
        val link = ann.invite(room, 1, TTL)
        ann.stop()
        cleo.join(link)

        val woken = harness.device("Ann", platform = "android", home = ann.home, start = false)
        woken.core.syncOnce(20.seconds)
        woken.kill()

        assertEquals(0, woken.log.events.count { it == "info:sync_once_forwards_unsent" })
        cleo.awaitCard(room, bobId, "Bob")
    }

    @Test
    fun aMemberAlreadyInTheRoomKeepsItsObjectsAndReadsOnPastTheForward() = scenario {
        val ann = person("Ann")
        val dan = person("Dan")
        val bob = person("Bob")
        val cleo = person("Cleo")
        val room = ann.createRoom("Home")
        dan.joinAndWait(ann.invite(room, 1, TTL))
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bobId = bob.account()
        val danId = dan.account()
        dan.awaitCard(room, bobId, "Bob")
        bob.stop()
        dan.rooms.refresh()
        fun ofBob() = dan.held(room).filter { it.author == bobId }.map { Triple(it.key, it.seq, it.forwarded) }
        val before = ofBob()
        cleo.joinAndWait(ann.invite(room, 1, TTL))
        cleo.awaitCard(room, bobId, "Bob")

        ann.stickText(room, danId, "After")
        dan.awaitModel { it.stickerTexts(room, danId) == listOf("After") }
        assertEquals(before, ofBob())
    }

    @Test
    fun theSecondDeviceOfAnAccountSeesAFriendWhoIsOff() = scenario {
        val ann = person("Ann")
        val phone = person("Bob")
        val room = ann.createRoom("Home")
        phone.joinAndWait(ann.invite(room, 1, TTL))
        val annId = ann.account()
        phone.awaitCard(room, annId, "Ann")
        ann.stop()

        val laptop = harness.device("Bob laptop")
        phone.addDevice(laptop.showDeviceCode())

        laptop.awaitCard(room, annId, "Ann")
        assertTrue(laptop.held(room).single { it.author == annId && it.key == "card" }.forwarded)
    }

    @Test
    fun aFullForwardFitsTheServerLimitOnceSealed() = scenario {
        val ann = person("Ann")
        val room = ann.createRoom("Home")
        val full = batched(largestRoom()).messages.maxBy { Forwards.ADAPTER.encodedSize(it) }

        val sealed = ann.identity.crypto.send(room.bytes.toByteArray(), Content(forwards = full).encode()).wire.size

        assertTrue(sealed <= SERVER_MESSAGE_MAX_BYTES, "$sealed bytes")
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
