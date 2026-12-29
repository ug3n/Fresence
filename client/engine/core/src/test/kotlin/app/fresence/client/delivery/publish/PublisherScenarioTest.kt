package app.fresence.client.delivery.publish

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.Collector
import app.fresence.client.collect.Readings
import app.fresence.client.joinAndWait
import app.fresence.client.refresh.airWidget
import app.fresence.client.refresh.refreshedAirElement
import app.fresence.client.refresh.refreshedId
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.RoomId
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.content.v1.Card
import fresence.content.v1.ClockTile
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Media
import fresence.content.v1.MediaTile
import fresence.content.v1.Place
import fresence.content.v1.TimeZone
import fresence.content.v1.Widget
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString
import org.junit.ClassRule
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val NEW_OFFSET = 3600

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private fun offsetIn(model: AppModel, room: RoomId, author: AccountId): Int? =
    model.cards[room]?.get(author)?.elements.orEmpty().values.firstNotNullOfOrNull { it[app.fresence.model.ElementId("time_zone")]?.time_zone?.utc_offset_s }

private fun elementIn(model: AppModel, room: RoomId, author: AccountId, id: String): Element? =
    model.cards[room]?.get(author)?.elements.orEmpty().values.firstNotNullOfOrNull { it[app.fresence.model.ElementId(id)] }

private class AwayCollector(val title: AtomicReference<String?>, private val afterRead: suspend (String?) -> Unit = {}) : Collector {
    val changed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val changes = changed

    override suspend fun collect(request: CollectRequest): Readings {
        val read = title.get()
        afterRead(read)
        return Readings.of(
            *listOfNotNull(
                Element(id = "time_zone", time_zone = TimeZone(utc_offset_s = 21600)).takeIf { request.present },
                Element(id = "media", media = Media(title = read.orEmpty(), playing = read != null)),
            ).toTypedArray(),
        )
    }

    override fun incognitoStarted(at: Instant) = Unit
}

private val clockAndMedia = Layout(
    detail = listOf(
        Widget(place = Place(cols = 2, rows = 1), clock = ClockTile(ref = ElementRef(element = "time_zone"))),
        Widget(place = Place(col = 2, cols = 2, rows = 1), media = MediaTile(ref = ElementRef(element = "media"))),
    ),
)

class PublisherScenarioTest {
    @Test
    fun aFriendKeepsTheClockWhenThePhoneLocksAndTheSectionIsRebuilt() = scenario {
        val title = AtomicReference<String?>("first")
        val collector = AwayCollector(title)
        val ann = harness.device("ann", collector = collector, starterLayout = { clockAndMedia }, start = false).also {
            it.core.setPresent(true)
            it.core.start()
            it.createAccount("Ann")
        }
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = clockAndMedia)) }
        val room = ann.createRoom("Friends")
        val annId = ann.account()
        ann.awaitModel { offsetIn(it, room, annId) != null }
        bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
        bob.awaitModel { offsetIn(it, room, annId) != null }

        ann.core.setPresent(false)
        title.set("second")
        collector.changed.emit(Unit)
        val model = bob.awaitModel { elementIn(it, room, annId, "media")?.media?.title == "second" }

        assertEquals(21600, offsetIn(model, room, annId))

        val mediaOnly = Layout(detail = listOf(Widget(place = Place(cols = 2, rows = 1), media = MediaTile(ref = ElementRef(element = "media")))))
        ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = mediaOnly)) }
        bob.awaitModel { offsetIn(it, room, annId) == null }
    }

    @Test
    fun aTrackThatChangesWhileThePreviousReadRunsIsReadAtOnce() = scenario {
        val title = AtomicReference<String?>("first")
        val reading = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val collector = AwayCollector(title) { read ->
            if (read == "loading") {
                reading.complete(Unit)
                finish.await()
            }
        }
        val ann = harness.device("ann", collector = collector, starterLayout = { clockAndMedia }, start = false).also {
            it.core.setPresent(true)
            it.core.start()
            it.createAccount("Ann")
        }
        ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = clockAndMedia)) }
        val room = ann.createRoom("Friends")
        val annId = ann.account()
        ann.awaitModel { elementIn(it, room, annId, "media")?.media?.title == "first" }

        title.set("loading")
        collector.changed.emit(Unit)
        reading.await()
        title.set("second")
        collector.changed.emit(Unit)
        finish.complete(Unit)

        ann.awaitModel(20.seconds) { elementIn(it, room, annId, "media")?.media?.title == "second" }
    }

    @Test
    fun aFriendSeesNothingPlayingNotAMissingTileWhenThePhonePlaysNothing() = scenario {
        val ann = harness.device("ann", collector = AwayCollector(AtomicReference(null)), starterLayout = { clockAndMedia }, start = false).also {
            it.core.setPresent(true)
            it.core.start()
            it.createAccount("Ann")
        }
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = clockAndMedia)) }
        val room = ann.createRoom("Friends")
        val annId = ann.account()
        ann.awaitModel { offsetIn(it, room, annId) != null }
        bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))

        val model = bob.awaitModel { offsetIn(it, room, annId) != null }

        assertEquals(true, elementIn(model, room, annId, "media")?.media != null)
    }

    @Test
    fun aRoomThatRefusesTheSectionDoesNotKeepItFromTheOtherRooms() = scenario {
        val layout = Layout(detail = listOf(Widget(place = Place(cols = 2, rows = 1), clock = ClockTile(ref = ElementRef(element = "time_zone")))))
        val offset = AtomicInteger(21600)
        val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val collector = object : Collector {
            override val changes = changes

            override suspend fun collect(request: CollectRequest): Readings =
                Readings.of(Element(id = "time_zone", time_zone = TimeZone(utc_offset_s = offset.get())))

            override fun incognitoStarted(at: Instant) = Unit
        }
        val refused = AtomicReference<ByteString?>(null)
        val ann = harness.device("ann", collector = collector, starterLayout = { layout }, wrapRoomService = { real ->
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
        }, start = false).also {
            it.core.setPresent(true)
            it.core.start()
            it.createAccount("Ann")
        }
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        val cleo = harness.device("cleo").also { it.createAccount("Cleo") }
        ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = layout)) }
        val blocked = ann.createRoom("Blocked")
        val open = ann.createRoom("Open")
        bob.joinAndWait(ann.invite(blocked, maxUses = 1, ttl = 1.days))
        cleo.joinAndWait(ann.invite(open, maxUses = 1, ttl = 1.days))
        val annId = ann.account()
        refused.set(blocked.bytes)

        offset.set(NEW_OFFSET)

        val seen = cleo.awaitPasses(pass = { changes.emit(Unit) }, probe = { offsetIn(cleo.model.value, open, annId) }, done = { it == NEW_OFFSET })
        assertEquals(NEW_OFFSET, seen)
        refused.set(null)

        val retried = bob.awaitPasses(pass = { changes.emit(Unit) }, probe = { offsetIn(bob.model.value, blocked, annId) }, done = { it == NEW_OFFSET })
        assertEquals(NEW_OFFSET, retried)
    }

    @Test
    fun aRoomThatDidNotGetATooLargeCardIsMarkedUntilTheCardFits() = scenario {
        val title = AtomicReference<String?>("x".repeat(64 * 1024))
        val collector = AwayCollector(title)
        val ann = harness.device("ann", collector = collector, starterLayout = { clockAndMedia }, start = false).also {
            it.core.setPresent(true)
            it.core.start()
            it.createAccount("Ann")
        }
        ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = clockAndMedia)) }
        val room = ann.createRoom("Friends")

        ann.awaitModel("the room is marked") { room in it.unpublished }
        title.set("short")
        val left = ann.awaitPasses(pass = { collector.changed.emit(Unit) }, probe = { ann.model.value.unpublished }, done = { room !in it })

        assertEquals(emptySet(), left)
    }

    @Test
    fun aRevokedDevicesSectionLeavesTheCardOfTheOtherMembers() = scenario {
        val layout = Layout(detail = listOf(Widget(place = Place(cols = 2, rows = 1), clock = ClockTile(ref = ElementRef(element = "time_zone")))))
        val collector = object : Collector {
            override val changes = MutableSharedFlow<Unit>()

            override suspend fun collect(request: CollectRequest): Readings =
                Readings.of(Element(id = "time_zone", time_zone = TimeZone(utc_offset_s = NEW_OFFSET)))

            override fun incognitoStarted(at: Instant) = Unit
        }
        val phone = harness.device("phone", collector = collector, starterLayout = { layout }, start = false).also {
            it.core.setPresent(true)
            it.core.start()
            it.createAccount("Ann")
        }
        phone.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = layout)) }
        val laptop = harness.device("laptop").also { it.joinAccountOf(phone) }
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        val room = phone.createRoom("Friends")
        bob.joinAndWait(phone.invite(room, maxUses = 1, ttl = 1.days))
        val ann = phone.account()
        assertEquals(NEW_OFFSET, bob.awaitPasses(pass = {}, probe = { offsetIn(bob.model.value, room, ann) }, done = { it != null }))

        laptop.revokeDevice(phone.awaitModel { it.me != null }.me!!.device)

        val left = bob.awaitPasses(pass = { runCatching { bob.core.rooms.refresh() } }, probe = { offsetIn(bob.model.value, room, ann) }, done = { it == null })
        assertEquals(null, left)
    }

    @Test
    fun aJoinerSeesTheInvitersCardWithoutAnyStateChange() = scenario {
        val layout = Layout(detail = listOf(Widget(place = Place(cols = 2, rows = 1), clock = ClockTile(ref = ElementRef(element = "time_zone")))))
        val collector = object : Collector {
            override val changes = emptyFlow<Unit>()

            override suspend fun collect(request: CollectRequest): Readings = Readings.of(Element(id = "time_zone", time_zone = TimeZone(utc_offset_s = 21600)))

            override fun incognitoStarted(at: Instant) = Unit
        }
        val ann = harness.device("ann", collector = collector, starterLayout = { layout }, start = false).also {
            it.core.setPresent(true)
            it.core.start()
            it.createAccount("Ann")
        }
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = layout)) }
        val room = ann.createRoom("Friends")
        val annId = ann.account()
        ann.awaitModel { offsetIn(it, room, annId) != null }

        bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))

        val seen = withTimeoutOrNull(10.seconds) { bob.awaitModel { offsetIn(it, room, annId) != null } }
        assertEquals(21600, seen?.let { offsetIn(it, room, annId) })
    }

    @Test
    fun aRestartedDeviceHoldsItsRefreshedElementAgain() = scenario {
        val (ann, room, element) = annHoldingBobsAir()
        ann.stop()

        val again = harness.device("ann", home = ann.home)
        again.awaitModel { it.rooms.isNotEmpty() }

        withTimeout(10.seconds) { again.core.publisher.held.first { element in it } }
        assertEquals(true, again.core.publisher.ownSections()[room]?.elements.orEmpty().any { it.id == element })
    }

    @Test
    fun anElementNoCardAsksForStaysGoneAfterANewRoomAppears() = scenario {
        val (ann, _, element, bob) = annHoldingBobsAir()
        bob.editAccount(null) { it.copy(main_card = Card(name = "Bob", layout = clockAndMedia)) }
        withTimeout(30.seconds) { ann.core.publisher.held.first { element !in it } }

        val other = ann.createRoom("Work")
        ann.awaitModel { model -> model.cards[other] != null }

        assertEquals(emptySet(), ann.core.publisher.held.value)
    }

    private data class Holding(val ann: TestDevice, val room: RoomId, val element: String, val bob: TestDevice)

    private suspend fun annHoldingBobsAir(): Holding {
        val ann = harness.device("ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Friends")
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
        val layout = Layout(row = listOf(airWidget))
        bob.editAccount(null) { it.copy(main_card = Card(name = "Bob", layout = layout)) }
        val bobId = bob.account()
        ann.awaitModel { model -> model.cards[room]?.get(bobId)?.card?.layout?.row.orEmpty().any { it.air != null } }
        val air = refreshedAirElement(Clock.System.now())
        val id = refreshedId(bobId, "air")
        val refreshed = air.copy(id = id, refreshed = air.refreshed?.copy(owner_account = bobId.bytes))
        // The refresh scheduler may still judge by the cards before Bob's edit and drop the element.
        val hold = { ann.core.publisher.put(refreshed, setOf(room)) }
        val stored = ann.awaitPasses(pass = { hold() }, probe = { ann.core.publisher.ownSections()[room]?.elements.orEmpty() }) { elements ->
            elements.any { it.id == id }
        }
        assertTrue(stored.any { it.id == id }, "the element is stored before the restart")
        return Holding(ann, room, id, bob)
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace())
    }
}
