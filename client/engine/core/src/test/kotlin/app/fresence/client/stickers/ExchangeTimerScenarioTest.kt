package app.fresence.client.stickers

import app.fresence.client.CoreGraph
import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.media.OTHER_STICKER_ID
import app.fresence.client.media.STICKER_ID
import app.fresence.client.media.awaitEntry
import app.fresence.client.media.exchangePhoto
import app.fresence.client.media.noteFor
import app.fresence.client.media.shared
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.FeedEntry
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.model.StickerId
import app.fresence.model.stickerKey
import app.fresence.model.stickerStacks
import app.fresence.model.toInstant
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcStreamingCall
import fresence.content.v1.Answer
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import fresence.delivery.v1.DeliveryServiceClient
import fresence.delivery.v1.SubscribeRequest
import fresence.delivery.v1.SubscribeResponse
import fresence.media.v1.DeleteMediaRequest
import fresence.media.v1.DeleteMediaResponse
import fresence.media.v1.MediaServiceClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.channels.produce
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okio.ByteString
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val AT_ONCE = Duration.ZERO..Duration.ZERO
private val SOON = 300.milliseconds..300.milliseconds

class ExchangeTimerScenarioTest {
    @Test
    fun aQuestionSeenAndLeftGoesFromTheRoomAfterItsMoment() = scenario {
        val ann = person("Ann")
        val bob = person("Bob", SOON)
        val room = ann.shared(bob)
        ann.asks(bob, room)
        val note = bob.awaitEntry(room) { it.content.note != null }

        bob.looks(room, bob, note)
        val end = bob.awaitEnds(1).values.single()

        val peel = ann.awaitEntry(room) { STICKER_ID in it.content.hidden?.authors.orEmpty().flatMap { of -> of.ids } }
        assertTrue(peel.receivedAt >= end, "peeled at ${peel.receivedAt}, before $end")
        ann.awaitModel { m -> m.feed[room].orEmpty().none { it.content.note != null } }
    }

    @Test
    fun theSenderWhoSawBothPhotosFreesTheirsFromUnderAnotherSticker() = scenario {
        val calls = MediaCalls()
        val ann = person("Ann", AT_ONCE, calls)
        val bob = person("Bob")
        val room = ann.shared(bob)
        ann.asks(bob, room)
        val note = bob.awaitEntry(room) { it.content.note != null }
        val over = ann.core.stick(room, bob.account(), Sticker(paper = Paper.PAPER_PINK, items = checkNotNull(note.content.note?.sticker).items))
        ann.looks(room, bob, note)
        assertEquals(emptyMap(), ann.ends())
        bob.answers(room, note)
        ann.awaitModel(30.seconds) { it.media.files.size == 2 }

        ann.looks(room, bob, note)

        bob.awaitModel(30.seconds) { m -> m.stickerStacks(room)[bob.account()]?.shown?.map { it.sticker.id } == listOf(over.id) }
        withContext(Dispatchers.Default) { calls.deleted.first { it.isNotEmpty() } }
        assertEquals(listOf(note.senderPhoto()), calls.deleted.value)
    }

    @Test
    fun aPhoneThatMissedTheAnswerOfAnotherDeviceDoesNotPeelIt() = scenario {
        val notices = HeldNotices()
        val ann = person("Ann")
        val phone = person("Bob", AT_ONCE, notices = notices)
        val other = harness.device("Bob's other").also { it.joinAccountOf(phone) }
        val room = ann.shared(phone)
        ann.asks(phone, room)
        val note = phone.awaitEntry(room) { it.content.note != null }
        other.awaitEntry(room) { it.content.note != null }
        notices.held.value = true
        other.answers(room, note)
        ann.awaitEntry(room) { it.content.answer != null }
        assertTrue(phone.model.value.feed[room].orEmpty().none { it.content.answer != null })

        phone.looks(room, phone, note)

        phone.awaitEntry(room) { it.content.answer != null }
        phone.sendsThroughTheRoomTo(ann, room)
        assertNull(phone.core.feed.own(room, "hidden"))
        assertTrue(phone.model.value.feed[room].orEmpty().any { it.slot == note.slot })
    }

    @Test
    fun nothingEndsWithoutTheRoomReadAfreshNorIsDrawnBeforeTheServersTimeIsHeard() = scenario {
        val ann = person("Ann")
        val bob = person("Bob", AT_ONCE)
        val room = ann.shared(bob)
        ann.asks(bob, room)
        ann.asks(bob, room, OTHER_STICKER_ID)
        val seenBefore = bob.awaitEntry(room) { it.slot == STICKER_ID }
        val seenAfter = bob.awaitEntry(room) { it.slot == OTHER_STICKER_ID }
        harness.setOffline(true)
        bob.looks(room, bob, seenBefore)
        bob.awaitEnds(1)
        bob.log.awaitCount(1, "info:sticker_exchange_catch_up_failed")
        assertNull(bob.core.feed.own(room, "hidden"))
        bob.stop()
        harness.setOffline(false)

        val notices = HeldNotices().apply { held.value = true }
        val again = harness.device("Bob", home = bob.home, wrapStream = notices::wrap, exchangeLifeOnceSeen = AT_ONCE)
        again.awaitModel { m -> m.feed[room].orEmpty().count { it.content.note != null } == 2 }
        again.looks(room, again, seenAfter)
        again.sendsThroughTheRoomTo(ann, room)
        assertFalse(again.core.serverClock.heard.value)
        assertEquals(1, again.ends().size)
        assertNull(again.core.feed.own(room, "hidden"))

        notices.held.value = false
        ann.awaitModel(30.seconds) { m -> m.feed[room].orEmpty().none { it.content.note?.exchange != null } }
    }

    @Test
    fun aLookSendsNothingAndDrawsAMomentADayToADayAndAHalfAway() = scenario {
        val calls = MediaCalls()
        val ann = person("Ann", calls = calls)
        val bob = person("Bob", calls = calls)
        val room = ann.shared(bob)
        ann.asks(bob, room)
        ann.asks(bob, room, OTHER_STICKER_ID)
        val left = bob.awaitEntry(room) { it.slot == STICKER_ID }
        val answered = bob.awaitEntry(room) { it.slot == OTHER_STICKER_ID }
        bob.answers(room, answered)
        ann.awaitEntry(room) { it.content.answer != null }
        for (device in listOf(ann, bob)) device.awaitModel(30.seconds) { MediaId(answered.senderPhoto()) in it.media.files && it.media.files.size >= 2 }
        ann.awaitModel(30.seconds) { it.media.files.size == 3 }
        for (device in listOf(ann, bob)) device.awaitNothingQueued()
        val before = room.head()
        val callsBefore = calls.sent.value

        val from = ann.core.serverClock.now()
        bob.core.exchangeInFront(room, bob.account(), StickerId(answered.slot), viewfinder = true)
        bob.core.exchangeInFront(room, bob.account(), StickerId(left.slot), viewfinder = false)
        assertEquals(emptyMap(), bob.ends())
        bob.looks(room, bob, left)
        ann.looks(room, bob, answered)
        ann.looks(room, bob, left)
        val drawn = bob.awaitEnds(1) + ann.awaitEnds(1)
        val to = ann.core.serverClock.now()

        assertEquals(setOf(left, answered).map { "${stickerKey(room, it.slot)}/${it.author.bytes.hex()}" }.toSet(), drawn.keys)
        for (end in drawn.values) assertTrue(end >= from + 24.hours - 1.seconds && end <= to + 36.hours + 1.seconds, "ends at $end, seen at $from")
        ann.sendsThroughTheRoomTo(bob, room)
        bob.sendsThroughTheRoomTo(ann, room)
        for (device in listOf(ann, bob)) device.awaitNothingQueued()
        assertEquals(before + 2, room.head())
        assertEquals(callsBefore, calls.sent.value)
        assertEquals(emptyList(), calls.deleted.value)
    }

    private class MediaCalls {
        val sent = MutableStateFlow(0)
        val deleted = MutableStateFlow(emptyList<ByteString>())

        fun wrap(http: OkHttpClient): OkHttpClient = http.newBuilder().addInterceptor { chain ->
            sent.update { it + 1 }
            chain.proceed(chain.request())
        }.build()

        fun wrap(real: MediaServiceClient): MediaServiceClient = object : MediaServiceClient by real {
            override fun DeleteMedia(): GrpcCall<DeleteMediaRequest, DeleteMediaResponse> {
                val call = real.DeleteMedia()
                return object : GrpcCall<DeleteMediaRequest, DeleteMediaResponse> by call {
                    override suspend fun execute(request: DeleteMediaRequest): DeleteMediaResponse {
                        deleted.update { it + request.media_id }
                        return call.execute(request)
                    }
                }
            }
        }
    }

    private class HeldNotices {
        val held = MutableStateFlow(false)

        fun wrap(real: DeliveryServiceClient): DeliveryServiceClient = object : DeliveryServiceClient by real {
            override fun Subscribe(): GrpcStreamingCall<SubscribeRequest, SubscribeResponse> {
                val call = real.Subscribe()
                return object : GrpcStreamingCall<SubscribeRequest, SubscribeResponse> by call {
                    override fun executeIn(scope: CoroutineScope): Pair<SendChannel<SubscribeRequest>, ReceiveChannel<SubscribeResponse>> {
                        val (requests, answers) = call.executeIn(scope)
                        return requests to scope.produce {
                            for (answer in answers) {
                                held.first { !it }
                                send(answer)
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun person(
        name: String,
        life: ClosedRange<Duration> = CoreGraph().exchangeLifeOnceSeen,
        calls: MediaCalls = MediaCalls(),
        notices: HeldNotices = HeldNotices(),
    ): TestDevice = harness.device(
        name,
        wrapMediaHttp = calls::wrap,
        wrapMediaService = calls::wrap,
        wrapStream = notices::wrap,
        exchangeLifeOnceSeen = life,
    ).also { it.createAccount(name) }

    private fun TestDevice.account(): AccountId = checkNotNull(model.value.me).account

    private fun FeedEntry.senderPhoto(): ByteString = checkNotNull(content.note?.exchange?.photo).media_id

    private suspend fun TestDevice.asks(friend: TestDevice, room: RoomId, id: ByteString = STICKER_ID) =
        core.media.askForPhoto(exchangePhoto(), room, noteFor(friend, room, id))

    private suspend fun TestDevice.answers(room: RoomId, note: FeedEntry) = core.media.answerWithPhoto(
        exchangePhoto(),
        room,
        Answer(author = note.author.bytes, sticker = note.slot),
        MediaId(note.senderPhoto()),
        checkNotNull(note.content.note?.ends_at).toInstant(),
    )

    private suspend fun TestDevice.sendsThroughTheRoomTo(other: TestDevice, room: RoomId) {
        val item = StickerItem(ink = Ink.INK_BLACK, text = StickerText("hi", 100, 400, 150))
        val stuck = core.stick(room, other.account(), Sticker(paper = Paper.PAPER_PINK, items = listOf(item)))
        other.awaitEntry(room) { it.slot == stuck.id }
    }

    private fun TestDevice.looks(room: RoomId, owner: TestDevice, note: FeedEntry) =
        core.exchangeInFront(room, owner.account(), StickerId(note.slot), viewfinder = true)

    private fun TestDevice.ends(): Map<String, Instant> = core.stores.sync.state.value.exchange_ends.mapValues { it.value.toInstant() }

    private fun TestDevice.awaitEnds(count: Int): Map<String, Instant> = harness.awaitOutside("$count moments", 15.seconds, { ends() }) { it.size == count }

    private fun TestDevice.nothingQueued(): Boolean =
        core.stores.outbox.state.value.let { it.writes.isEmpty() && it.exchanges.isEmpty() && it.media_ops.isEmpty() }

    private fun TestDevice.awaitNothingQueued() = harness.awaitOutside("an empty outbox", 15.seconds, { nothingQueued() }) { it }

    private fun RoomId.head(): Long = harness.sql("SELECT head_seq FROM rooms.groups WHERE id = decode('${bytes.hex()}', 'hex')").toLong()

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
