package app.fresence.client.rooms

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestHome
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.awaitWelcomeCommits
import app.fresence.client.awaitWhere
import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.Collector
import app.fresence.client.collect.Readings
import app.fresence.client.crypto.MlsStateLost
import app.fresence.client.rpc.REASON_DEVICE_REMOVED
import app.fresence.client.rpc.errorInfoOf
import app.fresence.client.scenario
import app.fresence.client.stickerTexts
import app.fresence.client.store.MlsStore
import app.fresence.client.store.RowWrite
import app.fresence.client.sweepCrashPoints
import app.fresence.client.sweepSampledCrashPoints
import app.fresence.mls.CommitIntent
import app.fresence.mls.GroupExtension
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.ElementId
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.RoomView
import com.google.rpc.ErrorInfo
import com.google.rpc.Status
import com.squareup.wire.AnyMessage
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.content.v1.Card
import fresence.content.v1.ClockTile
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Ink
import fresence.content.v1.Layout
import fresence.content.v1.Paper
import fresence.content.v1.Place
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import fresence.content.v1.TimeZone
import fresence.content.v1.Widget
import fresence.local.v1.Outbox
import fresence.rooms.v1.GetLogRequest
import fresence.rooms.v1.GetLogResponse
import fresence.rooms.v1.LeaveGroupRequest
import fresence.rooms.v1.LeaveGroupResponse
import fresence.rooms.v1.RequestJoinRequest
import fresence.rooms.v1.RequestJoinResponse
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val TTL = 1.days

private fun recoveryScenario(block: suspend CoroutineScope.() -> Unit) = scenario {
    try {
        block()
    } finally {
        RoomsRecoveryScenarioTest.harness.stopDevices()
    }
}

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private suspend fun TestDevice.settled(id: RoomId, predicate: (RoomView) -> Boolean = { true }): RoomView {
    core.rooms.refresh()
    return awaitModel { m -> m.rooms.any { it.id == id && predicate(it) } }.rooms.single { it.id == id }
}

private suspend fun NextHarness.joined(host: TestDevice, name: String, room: RoomId): TestDevice {
    val guest = person(name)
    val before = host.identity.crypto.epoch(room.bytes.toByteArray())
    guest.join(host.invite(room, maxUses = 1, ttl = TTL))
    guest.settled(room) { !it.joining }
    host.awaitWelcomeCommits(guest, room.bytes.toByteArray(), before)
    return guest
}

private suspend fun NextHarness.leftBehind(host: TestDevice, name: String, room: RoomId): TestHome {
    val guest = joined(host, name, room)
    guest.stop()
    repeat(3) { host.setRoomName(room, "Name $it") }
    expireLog(room.bytes.toByteArray(), keepLast = 1)
    return guest.home
}

private fun Outbox.queued(room: RoomId): List<Content> = writes.filter { it.group == room.bytes }.map { Content.ADAPTER.decode(it.content) }

private fun TestDevice.queued(room: RoomId): List<Content> = core.stores.outbox.state.value.queued(room)

private suspend fun TestDevice.queueStickerAndCard(room: RoomId, owner: AccountId): Sticker {
    val item = StickerItem(ink = Ink.INK_BLACK, text = StickerText("hi", 100, 400, 150))
    val sticker = stick(room, owner, Sticker(paper = Paper.PAPER_YELLOW, items = listOf(item)))
    editAccount(null) { it.copy(main_card = (it.main_card ?: Card()).copy(name = "Robert")) }
    core.stores.outbox.state.awaitWhere(30.seconds, "a queued sticker and card", { "${it.queued(room)}" }) { box ->
        box.queued(room).let { rows -> rows.any { it.note != null } && rows.any { it.card != null } }
    }
    return sticker
}

private suspend fun TestDevice.stickersQueuedOnceTheCardIsDropped(room: RoomId): List<Sticker?> {
    val box = core.stores.outbox.state.awaitWhere(30.seconds, "no queued card", { "${it.queued(room)}" }) { box ->
        box.queued(room).none { it.card != null }
    }
    return box.queued(room).map { it.note?.sticker }
}

private class Rejoin {
    val refused = AtomicBoolean()
    val answerLost = AtomicBoolean()
    val leaveUnsent = AtomicBoolean()
    val accepted = Channel<Unit>(Channel.CONFLATED)

    fun wrap(client: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by client {
        override fun RequestJoin(): GrpcCall<RequestJoinRequest, RequestJoinResponse> {
            val call = client.RequestJoin()
            return object : GrpcCall<RequestJoinRequest, RequestJoinResponse> by call {
                override suspend fun execute(request: RequestJoinRequest): RequestJoinResponse {
                    if (refused.get()) throw IOException("no answer")
                    val response = call.execute(request)
                    if (answerLost.get()) {
                        accepted.send(Unit)
                        awaitCancellation()
                    }
                    return response
                }
            }
        }

        override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
            val call = client.SendMessage()
            return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                override suspend fun execute(request: SendMessageRequest): SendMessageResponse =
                    if (leaveUnsent.get()) throw IOException("no answer") else call.execute(request)
            }
        }
    }
}

private class LeaveCalls {
    private lateinit var server: RoomServiceClient
    val failure = AtomicReference<Throwable?>()

    fun wrap(client: RoomServiceClient): RoomServiceClient {
        server = client
        return object : RoomServiceClient by client {
            override fun LeaveGroup(): GrpcCall<LeaveGroupRequest, LeaveGroupResponse> {
                val call = client.LeaveGroup()
                return object : GrpcCall<LeaveGroupRequest, LeaveGroupResponse> by call {
                    override suspend fun execute(request: LeaveGroupRequest): LeaveGroupResponse = failure.get()?.let { throw it } ?: call.execute(request)
                }
            }
        }
    }

    suspend fun counted(room: RoomId): Boolean = try {
        server.GetLog().execute(GetLogRequest(group_id = room.bytes, after_seq = Long.MAX_VALUE))
        true
    } catch (e: GrpcException) {
        if (errorInfoOf(e)?.reason != REASON_DEVICE_REMOVED) throw e
        false
    }
}

private suspend fun CoroutineScope.killedOnceAccepted(device: TestDevice, server: Rejoin, link: String) {
    server.answerLost.set(true)
    val dying = async { device.core.rooms.join(link, device.core.rooms.newRequestId()) {} }
    server.accepted.receive()
    dying.cancelAndJoin()
    device.kill()
    server.answerLost.set(false)
}

private suspend fun CoroutineScope.cutOffWhileWithdrawn(harness: NextHarness, server: Rejoin, ann: TestDevice, room: RoomId): TestDevice {
    val link = ann.invite(room, maxUses = 2, ttl = TTL)
    val group = room.bytes.toByteArray()
    ann.stop()
    val bob = harness.device("Bob", wrapRoomService = server::wrap).also { it.createAccount("Bob") }
    bob.join(link)
    bob.leave(room)
    server.leaveUnsent.set(true)
    val host = harness.device("Ann again", home = ann.home)
    host.awaitPasses(
        pass = {
            host.core.rooms.refresh()
            runCatching { bob.core.rooms.refresh() }
        },
        probe = { bob.identity.crypto.cursor(group) != null },
        done = { it },
    )
    host.stop()
    bob.awaitModel { m -> m.rooms.none { it.id == room } }
    killedOnceAccepted(bob, server, link)
    return harness.device("Bob again", home = bob.home, wrapRoomService = server::wrap).also { again -> again.core.rooms.loaded.first { it } }
}

private suspend fun TestDevice.renameBehindTheRules(room: RoomId, name: String) {
    val group = room.bytes.toByteArray()
    val crypto = identity.crypto
    val accounts = crypto.members(group).map { it.account.toByteString() }
    val held = crypto.extensions(group)
    val policy = checkNotNull(held.firstOrNull { it.kind == ROOM_POLICY_KIND }?.let { RoomPolicy.decode(it.data, accounts) })
    val forged = held.filter { it.kind != ROOM_POLICY_KIND } + GroupExtension(ROOM_POLICY_KIND, policy.copy(name = name).encode())
    rooms.committing(group) {
        crypto.commit(group, CommitIntent(emptyList(), emptyList(), forged, false), rows = rooms.transport.stage(group, emptyList(), emptyList()))
        assertTrue(rooms.transport.send(group))
    }
}

private fun RoomServiceClient.oneEntryAPage(room: RoomId, betweenPages: suspend () -> Unit): RoomServiceClient = object : RoomServiceClient by this {
    override fun GetLog(): GrpcCall<GetLogRequest, GetLogResponse> {
        val call = this@oneEntryAPage.GetLog()
        return object : GrpcCall<GetLogRequest, GetLogResponse> by call {
            override suspend fun execute(request: GetLogRequest): GetLogResponse {
                val page = call.execute(request)
                if (request.group_id != room.bytes) return page
                if (page.entries.isNotEmpty()) betweenPages()
                return page.copy(entries = page.entries.take(1))
            }
        }
    }
}

private class RationedLog(private val room: RoomId) {
    @Volatile
    var refuses: (request: Int) -> Boolean = { false }
    val asked = CopyOnWriteArrayList<Long>()
    val refused = MutableStateFlow(0)

    fun wrap(client: RoomServiceClient): RoomServiceClient {
        val paged = client.oneEntryAPage(room) {}
        return object : RoomServiceClient by paged {
            override fun GetLog(): GrpcCall<GetLogRequest, GetLogResponse> {
                val call = paged.GetLog()
                return object : GrpcCall<GetLogRequest, GetLogResponse> by call {
                    override suspend fun execute(request: GetLogRequest): GetLogResponse {
                        if (request.group_id == room.bytes) {
                            asked += request.after_seq
                            if (refuses(asked.size)) {
                                refused.update { it + 1 }
                                throw rateLimited()
                            }
                        }
                        return call.execute(request)
                    }
                }
            }
        }
    }
}

private fun rateLimited(): GrpcException {
    val status = GrpcStatus.RESOURCE_EXHAUSTED
    val info = AnyMessage.pack(ErrorInfo(reason = "rate_limited", domain = "fresence", metadata = mapOf("retry_after_ms" to "1")))
    return GrpcException(status, "message", Status(code = status.code, details = listOf(info)).encode(), null)
}

private suspend fun NextHarness.joinerStalledAfterAPage(host: TestDevice, room: RoomId, log: RationedLog): TestDevice {
    log.refuses = { it > 1 }
    val guest = device("Bob", wrapRoomService = log::wrap).also { it.createAccount("Bob") }
    guest.join(host.invite(room, maxUses = 1, ttl = TTL))
    log.refused.first { it > 0 }
    return guest
}

private val clockLayout = Layout(detail = listOf(Widget(place = Place(cols = 2, rows = 1), clock = ClockTile(ref = ElementRef(element = "time_zone")))))

private class OffsetCollector : Collector {
    val offset = AtomicInteger()
    override val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override suspend fun collect(request: CollectRequest): Readings = Readings.of(Element(id = "time_zone", time_zone = TimeZone(utc_offset_s = offset.get())))

    override fun incognitoStarted(at: Instant) = Unit
}

private fun offsetIn(model: AppModel, room: RoomId, author: AccountId): Int? =
    model.cards[room]?.get(author)?.elements.orEmpty().values.firstNotNullOfOrNull { it[ElementId("time_zone")]?.time_zone?.utc_offset_s }

private fun cardNameIn(model: AppModel, room: RoomId, author: AccountId): String? = model.cards[room]?.get(author)?.card?.name

private fun NextHarness.fromLog(room: RoomId, what: String, where: String = "true"): Long =
    sql("SELECT $what FROM rooms.log WHERE group_id = decode('${room.bytes.hex()}', 'hex') AND $where").toLong()

private suspend fun NextHarness.logged(room: RoomId, write: suspend () -> Unit) {
    val newest = fromLog(room, "max(seq)")
    write()
    withContext(Dispatchers.IO) { awaitOutside("an entry after $newest", 30.seconds, { fromLog(room, "max(seq)") }) { it > newest } }
}

// A joiner posts its own card after the join: a cursor taken before that card is in the log leaves it among the unread entries.
private suspend fun TestDevice.readToOwnCard(room: RoomId, name: String, host: TestDevice): Long {
    val account = account()
    host.awaitModel { cardNameIn(it, room, account) == name }
    core.rooms.refresh()
    return checkNotNull(identity.crypto.cursor(room.bytes.toByteArray()))
}

private fun NextHarness.expireTwoEntriesAfter(room: RoomId, seq: Long) {
    val second = fromLog(room, "seq", "seq > $seq ORDER BY seq OFFSET 1 LIMIT 1")
    expireLog(room.bytes.toByteArray(), keepLast = (fromLog(room, "max(seq)") - second).toInt())
}

class RoomsRecoveryScenarioTest {
    @Test
    fun aReplayOf200CommitsOnConnectEndsAtTheLastStateWithNothingSkipped() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        bob.stop()

        repeat(200) { ann.setRoomName(room, "Name $it") }
        val back = harness.device("Bob again", home = bob.home)

        assertEquals("Name 199", back.settled(room) { it.name.value == "Name 199" }.name.value)
        assertEquals(emptyList(), back.log.fields("warn:rooms_entry_skipped"))
        assertNull(back.settled(room).broken)
    }

    @Test
    fun rewritingASectionDoesNotGrowTheRoomLogAndADeviceAwayMeanwhileDoesNotShowTheRoomBroken() = recoveryScenario {
        val collector = OffsetCollector()
        val ann = harness.device("Ann", collector = collector, starterLayout = { clockLayout }, start = false).also {
            it.core.setPresent(true)
            it.core.start()
            it.createAccount("Ann")
        }
        ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = clockLayout)) }
        val room = ann.createRoom("Dinner")
        val annId = ann.account()
        val bob = harness.joined(ann, "Bob", room)
        bob.awaitModel { cardNameIn(it, room, annId) == "Ann" && offsetIn(it, room, annId) == 0 }
        val read = bob.readToOwnCard(room, "Bob", ann)
        bob.stop()
        suspend fun show(hours: Int) = harness.logged(room) {
            collector.offset.set(hours * 3600)
            collector.changes.emit(Unit)
        }

        show(1)
        val entries = harness.fromLog(room, "count(*)")
        (2..6).forEach { show(it) }

        assertEquals(entries, harness.fromLog(room, "count(*)"))
        val newest = harness.fromLog(room, "max(seq)")
        assertTrue(harness.fromLog(room, "count(*)", "seq > $read") < newest - read, "no gap between $read and $newest")
        val back = harness.device("Bob again", home = bob.home)
        back.awaitModel { offsetIn(it, room, annId) == 6 * 3600 }
        assertNull(back.settled(room).broken)
        assertEquals(emptyList(), back.log.fields("warn:rooms_entry_skipped"))
    }

    @Test
    fun aDevicePagingTheLogWhileAnEntryIsReplacedMissesNoObject() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val annId = ann.account()
        val bob = harness.joined(ann, "Bob", room)
        val bobAccount = bob.account()
        bob.awaitModel { cardNameIn(it, room, annId) == "Ann" }
        val read = bob.readToOwnCard(room, "Bob", ann)
        bob.stop()
        harness.logged(room) { ann.stickText(room, bobAccount, "One") }
        harness.logged(room) { ann.rename("Ann 1") }
        harness.logged(room) { ann.stickText(room, bobAccount, "Two") }

        val replaced = AtomicBoolean()
        val back = harness.device("Bob again", home = bob.home, wrapRoomService = { real ->
            real.oneEntryAPage(room) { if (replaced.compareAndSet(false, true)) harness.logged(room) { ann.rename("Ann 2") } }
        })

        back.awaitModel { cardNameIn(it, room, annId) == "Ann 2" && it.stickerTexts(room, bobAccount).containsAll(listOf("One", "Two")) }
        assertEquals(3, harness.fromLog(room, "count(*)", "seq > $read"))
        assertNull(back.settled(room).broken)
        assertEquals(emptyList(), back.log.fields("warn:rooms_entry_skipped"))
    }

    @Test
    fun aLogRefusedAfterEveryPageIsStillReadToItsHead() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val read = bob.readToOwnCard(room, "Bob", ann)
        bob.stop()
        repeat(3) { ann.setRoomName(room, "Name $it") }
        val newest = harness.fromLog(room, "max(seq)")
        val log = RationedLog(room)
        log.refuses = { it % 2 == 0 }
        val back = harness.device("Bob again", home = bob.home, wrapRoomService = log::wrap)
        back.core.rooms.loaded.first { it }

        repeat(harness.fromLog(room, "count(*)", "seq > $read").toInt()) { back.core.rooms.refresh() }

        val cursor = checkNotNull(back.identity.crypto.cursor(room.bytes.toByteArray()))
        assertTrue(cursor >= newest, "read to $cursor of $newest, asked after ${log.asked}")
    }

    @Test
    fun aJoinerResumingAfterTheEntriesBeforeItsJoinExpiredReadsTheRoom() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        repeat(3) { ann.setRoomName(room, "Name $it") }
        val log = RationedLog(room)
        val bob = harness.joinerStalledAfterAPage(ann, room, log)

        harness.expireTwoEntriesAfter(room, 0)
        log.refuses = { false }

        assertNull(bob.settled(room) { !it.joining && it.name.value == "Name 2" }.broken)
        assertEquals(1, log.asked.count { it == 0L }, "started over: ${log.asked}")
    }

    @Test
    fun aMemberResumingAfterEntriesItNeverReadExpiredIsBehindTheLog() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val read = bob.readToOwnCard(room, "Bob", ann)
        bob.stop()
        repeat(3) { ann.setRoomName(room, "Name $it") }
        val log = RationedLog(room)
        log.refuses = { it > 1 }
        val back = harness.device("Bob again", home = bob.home, wrapRoomService = log::wrap)
        log.refused.first { it > 0 }

        harness.expireTwoEntriesAfter(room, read)
        log.refuses = { false }

        assertNotNull(back.settled(room) { it.broken != null }.broken)
        assertEquals(1, log.asked.count { it == read }, "started over: ${log.asked}")
    }

    @Test
    fun aRemovedJoinerAskingAgainReadsTheLogFromItsStart() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val log = RationedLog(room)
        val bob = harness.joinerStalledAfterAPage(ann, room, log)
        ann.kick(room, bob.account())
        log.refuses = { false }
        bob.core.rooms.refresh()
        bob.awaitModel { m -> m.rooms.none { it.id == room } }

        val before = log.asked.size
        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
        bob.settled(room) { !it.joining }

        assertEquals(0L, log.asked[before], "asked after ${log.asked}")
    }

    @Test
    fun aRoomBrokenBehindTheLogDropsItsQueuedCardKeepsTheWaitingStickerAndTheBrokenMarker() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)

        harness.setOffline(true)
        val sticker = bob.queueStickerAndCard(room, ann.account())
        bob.kill()
        harness.setOffline(false)
        repeat(3) { ann.setRoomName(room, "Name $it") }
        harness.expireLog(room.bytes.toByteArray(), keepLast = 1)
        val back = harness.device("Bob again", home = bob.home)

        assertNotNull(back.settled(room) { it.broken != null }.broken)
        assertEquals(listOf<Sticker?>(sticker), back.stickersQueuedOnceTheCardIsDropped(room))
    }

    @Test
    fun aKillWhileARoomBreaksLeavesOnlyTheWaitingStickerQueuedAfterARestart() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)

        harness.setOffline(true)
        val sticker = bob.queueStickerAndCard(room, ann.account())
        bob.kill()
        harness.setOffline(false)
        repeat(3) { ann.setRoomName(room, "Name $it") }
        harness.expireLog(room.bytes.toByteArray(), keepLast = 1)

        sweepCrashPoints { index, point ->
            val home = TestHome(key = bob.home.key).also { bob.home.dir.copyRecursively(it.dir, overwrite = true) }
            harness.setOffline(true)
            val dying = harness.device("Bob dying $index", home = home, afterMlsWrite = point.hook)
            dying.awaitModel { m -> m.rooms.any { it.id == room } }
            point.during {
                harness.setOffline(false)
                dying.awaitPasses(
                    pass = { runCatching { dying.core.rooms.refresh() } },
                    probe = {
                        point.crashed ||
                            (dying.model.value.rooms.any { it.id == room && it.broken != null } && dying.queued(room).none { it.card != null })
                    },
                    done = { it },
                )
                dying.kill()
            }

            val back = harness.device("Bob back $index", home = home)
            val shown = back.settled(room) { it.broken != null }
            assertEquals(listOf<Sticker?>(sticker), back.stickersQueuedOnceTheCardIsDropped(room), "$point: a broken room keeps only the sticker")
            assertEquals("Dinner", shown.name.value, "$point: a broken room keeps its name")
            back.kill()
        }
    }

    @Test
    fun aDeviceBehindTheLogInOneRoomShowsItBrokenAndAKickWithANewLinkRestoresIt() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val other = ann.createRoom("Other")
        val bob = harness.joined(ann, "Bob", room)
        bob.join(ann.invite(other, maxUses = 1, ttl = TTL))
        bob.settled(other) { !it.joining }
        bob.stop()

        repeat(3) { ann.setRoomName(room, "Name $it") }
        harness.expireLog(room.bytes.toByteArray(), keepLast = 1)
        val back = harness.device("Bob again", home = bob.home)

        val shown = back.settled(room) { it.broken != null }
        assertNotNull(shown.broken)
        assertEquals("Dinner", shown.name.value)
        assertNull(back.settled(other).broken)

        ann.kick(room, bob.account())
        back.join(ann.invite(room, maxUses = 1, ttl = TTL))
        val restored = back.settled(room) { !it.joining && it.broken == null && it.name.value == "Name 2" }
        assertEquals(2, restored.members.size)
    }

    @Test
    fun aBrokenRoomIsNotLostByAFailedRejoinAlsoAfterARestartAndASecondTryJoinsIt() = recoveryScenario {
        val server = Rejoin()
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val home = harness.leftBehind(ann, "Bob", room)
        val back = harness.device("Bob again", home = home, wrapRoomService = server::wrap)
        back.settled(room) { it.broken != null }
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        val broken = back.core.rooms.state.value.rooms.getValue(room)
        ann.stop()

        server.refused.set(true)
        assertFailsWith<ClientError.Offline> { back.core.rooms.join(link, back.core.rooms.newRequestId()) {} }
        assertEquals(broken, back.core.rooms.state.value.rooms[room])
        back.kill()

        val again = harness.device("Bob once more", home = home, wrapRoomService = server::wrap)
        again.core.rooms.loaded.first { it }
        assertEquals(broken, again.core.rooms.state.value.rooms[room])

        server.refused.set(false)
        again.join(link)
        assertTrue(again.core.rooms.state.value.rooms.getValue(room).joining)
        assertNull(again.identity.crypto.broken(room.bytes.toByteArray()))

        harness.device("Ann again", home = ann.home)
        assertEquals(2, again.settled(room) { !it.joining && it.broken == null }.members.size)
    }

    @Test
    fun aRejoinCutOffAfterTheServerAcceptedItListsTheBrokenRoomOnceAndTakesTheWelcome() = recoveryScenario {
        val server = Rejoin()
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val home = harness.leftBehind(ann, "Bob", room)
        val back = harness.device("Bob again", home = home, wrapRoomService = server::wrap)
        back.settled(room) { it.broken != null }
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        val broken = back.core.rooms.state.value.rooms.getValue(room)
        ann.stop()

        killedOnceAccepted(back, server, link)
        val again = harness.device("Bob once more", home = home)
        again.core.rooms.loaded.first { it }
        assertEquals(broken, again.core.rooms.state.value.rooms[room])

        harness.device("Ann again", home = ann.home)
        assertEquals(2, again.settled(room) { !it.joining && it.broken == null }.members.size)
    }

    @Test
    fun aRejoinCutOffWhileTheWithdrawnRoomIsStillHeldDoesNotDropItFromTheList() = recoveryScenario {
        val server = Rejoin()
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val again = cutOffWhileWithdrawn(harness, server, ann, room)
        assertTrue(again.core.rooms.state.value.rooms[room]?.joining == true)

        server.leaveUnsent.set(false)
        harness.device("Ann once more", home = ann.home)
        assertEquals(2, again.settled(room) { !it.joining && it.broken == null }.members.size)
    }

    @Test
    fun leavingAWithdrawnRoomAfterACutOffRejoinTakesItOffTheList() = recoveryScenario {
        val server = Rejoin()
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val again = cutOffWhileWithdrawn(harness, server, ann, room)

        server.leaveUnsent.set(false)
        again.leave(room)

        assertNull(again.core.rooms.state.value.rooms[room])
    }

    @Test
    fun leavingABrokenRoomAfterACutOffRejoinDoesNotBringItBackAsJoining() = recoveryScenario {
        val server = Rejoin()
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val home = harness.leftBehind(ann, "Bob", room)
        val back = harness.device("Bob again", home = home, wrapRoomService = server::wrap)
        back.settled(room) { it.broken != null }
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        ann.stop()
        killedOnceAccepted(back, server, link)
        val again = harness.device("Bob once more", home = home)
        again.core.rooms.loaded.first { it }

        again.leave(room)

        assertNull(again.core.rooms.state.value.rooms[room])
    }

    @Test
    fun leavingABrokenRoomLeavesNoMlsStateOfItBehind() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        bob.stop()
        repeat(3) { ann.setRoomName(room, "Name $it") }
        harness.expireLog(room.bytes.toByteArray(), keepLast = 1)
        val back = harness.device("Bob again", home = bob.home)
        back.settled(room) { it.broken != null }

        back.leave(room)

        val group = room.bytes.toByteArray()
        assertNull(back.identity.crypto.broken(group))
        assertNull(back.identity.crypto.cursor(group))
    }

    @Test
    fun aRoomBehindTheLogWithASecondOwnDeviceIsRestoredWhenTheUserRemovesThatDeviceThereAndTheOtherRoomsStay() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val other = ann.createRoom("Other")
        val bob = harness.joined(ann, "Bob", room)
        bob.join(ann.invite(other, maxUses = 1, ttl = TTL))
        bob.settled(other) { !it.joining }
        val phone = harness.device("Bob phone")
        phone.joinAccountOf(bob)
        phone.settled(room) { !it.joining && it.broken == null }
        phone.settled(other) { !it.joining && it.broken == null }
        phone.stop()

        repeat(3) { ann.setRoomName(room, "Name $it") }
        bob.settled(room) { it.name.value == "Name 2" }
        harness.expireLog(room.bytes.toByteArray(), keepLast = 1)
        val back = harness.device("Bob phone again", home = phone.home)
        val shown = back.settled(room) { it.broken != null }
        assertNotNull(shown.broken)
        assertEquals("Dinner", shown.name.value)
        assertNull(back.settled(other).broken)

        bob.rooms.removeOwnDevice(room, back.awaitModel { it.me != null }.me!!.device)

        val restored = back.settled(room) { !it.joining && it.broken == null && it.name.value == "Name 2" }
        assertEquals(2, restored.members.size)
        assertNull(back.settled(other).broken)
    }

    @Test
    fun aBrokenDeviceRevokedAndPairedAsNewLeavesTheNewOneInTheRoomWithTheLatestState() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val phone = harness.device("Bob phone")
        phone.joinAccountOf(bob)
        phone.settled(room) { !it.joining && it.broken == null }
        phone.stop()
        repeat(3) { ann.setRoomName(room, "Name $it") }
        bob.settled(room) { it.name.value == "Name 2" }
        harness.expireLog(room.bytes.toByteArray(), keepLast = 1)
        val broken = harness.device("Bob phone again", home = phone.home)
        broken.settled(room) { it.broken != null }

        bob.revokeDevice(broken.awaitModel { it.me != null }.me!!.device)
        val fresh = harness.device("Bob new phone")
        fresh.joinAccountOf(bob)

        assertEquals("Name 2", fresh.settled(room) { !it.joining && it.broken == null && it.name.value == "Name 2" }.name.value)
        assertEquals(2, ann.settled(room).members.size)
    }

    @Test
    fun aCrossedLeaveInTheLogIsReplayedFromTheProposalsOfAnOfflineDevice() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val carol = harness.joined(ann, "Carol", room)
        bob.stop()

        carol.leave(room)
        ann.settled(room) { it.members.size == 2 }
        ann.setRoomName(room, "After")
        val back = harness.device("Bob again", home = bob.home)

        val seen = back.settled(room) { it.name.value == "After" && it.members.size == 2 }
        assertNull(seen.broken)
        assertEquals(emptyList(), back.log.fields("warn:rooms_entry_skipped"))
    }

    @Test
    fun aDeviceWithClearedStorageOffersPairingAndPairsBackIntoItsRooms() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val phone = harness.device("Bob phone")
        phone.joinAccountOf(bob)
        phone.settled(room) { !it.joining }
        phone.stop()
        phone.home.dir.deleteRecursively()
        phone.home.dir.mkdirs()

        val cleared = harness.device("Bob phone cleared", home = phone.home)
        assertNull(cleared.awaitModel { it.rooms.isEmpty() }.me)

        cleared.joinAccountOf(bob)
        cleared.settled(room) { !it.joining && it.broken == null }
    }

    @Test
    fun aRoomEveryHonestDeviceRefusesIsRecreatedByAMemberWithTheOthersInvited() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val carol = harness.joined(ann, "Carol", room)

        bob.renameBehindTheRules(room, "Hijack")

        assertNotNull(ann.settled(room) { it.broken != null }.broken)
        assertNotNull(carol.settled(room) { it.broken != null }.broken)
        assertEquals("Dinner", ann.settled(room).name.value)
        val again = ann.createRoom("Dinner")
        val link = ann.invite(again, maxUses = 2, ttl = TTL)
        bob.join(link)
        carol.join(link)
        assertEquals(3, ann.settled(again) { it.members.size == 3 }.members.size)
        assertNull(carol.settled(again) { !it.joining }.broken)
    }

    @Test
    fun aPersonOnTheInviteOfAnInviterWhoseRoomBrokeIsToldInsteadOfWaiting() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        bob.renameBehindTheRules(room, "Hijack")
        ann.settled(room) { it.broken != null }

        val carol = harness.person("Carol").also { it.join(link) }

        carol.awaitModel { m -> m.rooms.any { it.id == room && it.refused } }
    }

    @Test
    fun anOwnLeafNeverAcknowledgedStaysThroughOtherCommitsUntilTheUserRemovesItOnAnotherOwnDevice() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val phone = harness.device("Bob phone")
        phone.joinAccountOf(bob)
        phone.settled(room) { !it.joining && it.broken == null }
        val lost = phone.awaitModel { it.me != null }.me!!.device
        phone.stop()
        phone.home.dir.deleteRecursively()
        phone.home.dir.mkdirs()

        val group = room.bytes.toByteArray()
        val bobAccount = bob.account().bytes
        suspend fun bobLeaves() = ann.identity.crypto.members(group).count { it.account.toByteString() == bobAccount }
        ann.setRoomName(room, "Later")
        bob.settled(room) { it.name.value == "Later" }
        assertEquals(2, bobLeaves())

        val before = ann.identity.crypto.epoch(group)
        bob.rooms.removeOwnDevice(room, lost)

        ann.settled(room)
        assertTrue(ann.identity.crypto.epoch(group) > before)
        assertNull(ann.settled(room).broken)
    }

    @Test
    fun aStoredInviteThatDoesNotDecodeLosesNoMessageOfTheRooms() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val damaged = RowWrite(INVITE, "damaged".encodeUtf8(), "ffff".decodeHex())
        ann.identity.crypto.createGroup(ByteArray(32) { 9 }, rows = listOf(damaged))

        bob.stickText(room, ann.account(), "Milk")

        val me = ann.account()
        ann.awaitModel(30.seconds) { "Milk" in it.stickerTexts(room, me) }
    }

    @Test
    fun aFailedMlsWriteBeforeTheRoomsAreFirstShownDoesNotLeaveThemHiddenUntilARestart() = recoveryScenario {
        val first = harness.person("Ann")
        first.createRoom("Dinner")
        first.stop()
        val failing = AtomicBoolean()
        val ann = harness.device("Ann again", home = first.home, start = false, afterMlsWrite = { if (failing.get()) error("disk full") })
        ann.identity.start()
        (harness.pace as TestPace).held {
            failing.set(true)
            repeat(2) { assertFailsWith<MlsStateLost> { ann.identity.crypto.createGroup(ByteArray(32)) } }
            failing.set(false)
            ann.rooms.start()
            ann.log.awaitCount(1, "warn:rooms_publish_failed")
        }

        assertNotNull(withTimeoutOrNull(30.seconds) { ann.rooms.state.first { state -> state.rooms.values.any { it.policy?.name == "Dinner" } } })
        ann.identity.crypto.createGroup(ByteArray(32))
    }

    @Test
    fun theModelSaysTheRoomsAreReadOnlyOnceTheyAre() = recoveryScenario {
        val first = harness.person("Ann")
        val room = first.createRoom("Dinner")
        val bob = harness.joined(first, "Bob", room)
        first.stickText(room, bob.account(), "Milk")
        val photo = File(checkNotNull(javaClass.getResource("/photos/avatar.jpg")).toURI())
        first.post(LocalFile(photo.path), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        first.awaitModel { it.media.uploads.isEmpty() && it.media.items[room].orEmpty().isNotEmpty() }
        first.stop()
        val ann = harness.device("Ann again", home = first.home, start = false)

        val before = ann.core.model.value
        assertNotNull(before.me)
        assertFalse(before.roomsLoaded)

        ann.identity.start()
        ann.rooms.start()
        val after = assertNotNull(withTimeoutOrNull(30.seconds) { ann.core.model.first { it.roomsLoaded } })
        assertEquals(listOf(room), after.rooms.map { it.id })
        assertTrue(after.feed[room].orEmpty().isNotEmpty(), "the notes of a room come after the room is said to be read")
        assertTrue(after.media.items[room].orEmpty().isNotEmpty(), "the photos of a room come after the room is said to be read")
    }

    @Test
    fun roomsStartedBeforeTheDeviceIsOpenShowOnceItIs() = recoveryScenario {
        val first = harness.person("Ann")
        first.createRoom("Dinner")
        first.stop()
        val ann = harness.device("Ann again", home = first.home, start = false)

        ann.rooms.start()
        assertNull(withTimeoutOrNull(1.seconds) { ann.rooms.loaded.first { it } })
        ann.identity.start()

        assertNotNull(withTimeoutOrNull(30.seconds) { ann.rooms.state.first { state -> state.rooms.values.any { it.policy?.name == "Dinner" } } })
    }

    @Test
    fun aStickerStoredByARunAFailedMlsWriteCutShortShowsWithoutARestart() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val bobAccount = bob.account()
        bob.stop()
        harness.logged(room) { ann.stickText(room, bobAccount, "One") }

        val failed = AtomicBoolean()
        val store = AtomicReference<MlsStore>()
        val back = harness.device("Bob again", home = bob.home, start = false, afterMlsWrite = {
            val stored = store.get()?.rows("object", room.bytes)?.keys.orEmpty()
            if (stored.any { "/note/" in it.utf8() } && failed.compareAndSet(false, true)) error("disk full")
        })
        store.set(back.core.stores.mls)
        back.core.start()

        back.awaitModel { "One" in it.stickerTexts(room, bobAccount) }
        assertTrue(failed.get())
    }

    @Test
    fun aCrashAfterAnyStorageWriteOfProcessingACommitConvergesOnRestart() = recoveryScenario {
        sweepSampledCrashPoints { index, point ->
            val ann = harness.person("Ann $index")
            val room = ann.createRoom("Dinner")
            val bob = harness.device("Bob $index", afterMlsWrite = point.hook).also { it.createAccount("Bob $index") }
            val group = room.bytes.toByteArray()
            val before = ann.identity.crypto.epoch(group)
            bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
            bob.settled(room) { !it.joining }
            ann.awaitWelcomeCommits(bob, group, before)

            val processed = point.during {
                ann.setRoomName(room, "Later $index")
                bob.awaitPasses(
                    pass = { runCatching { bob.core.rooms.refresh() } },
                    probe = { point.crashed || bob.model.value.rooms.any { it.id == room && it.name.value == "Later $index" } },
                    done = { it },
                )
            }
            check(processed) { "$point: the commit was never processed" }
            bob.kill()

            val back = harness.device("Bob again $index", home = bob.home)
            back.settled(room) { it.name.value == "Later $index" }
            assertEquals(ann.identity.crypto.epoch(group), back.identity.crypto.epoch(group), "$point: same epoch")
            assertEquals(
                ann.identity.crypto.members(group).map { it.key.toByteString() }.toSet(),
                back.identity.crypto.members(group).map { it.key.toByteString() }.toSet(),
                "$point: same members",
            )
        }
    }

    @Test
    fun aRoomLeftByItsLastAccountIsNoLongerCountedByTheServer() = recoveryScenario {
        val calls = LeaveCalls()
        val ann = harness.device("Ann", wrapRoomService = calls::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        assertTrue(calls.counted(room))

        ann.leave(room)

        assertFalse(calls.counted(room))
    }

    @Test
    fun aBrokenRoomThatWasLeftIsNoLongerCountedByTheServer() = recoveryScenario {
        val calls = LeaveCalls()
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val home = harness.leftBehind(ann, "Bob", room)
        val back = harness.device("Bob again", home = home, wrapRoomService = calls::wrap)
        back.settled(room) { it.broken != null }

        back.leave(room)

        assertFalse(calls.counted(room))
    }

    @Test
    fun aRoomEveryoneLeftBeforeAnyCommitIsNoLongerCountedForEither() = recoveryScenario {
        val annCalls = LeaveCalls()
        val bobCalls = LeaveCalls()
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        ann.stop()
        bob.stop()
        val bobAlone = harness.device("Bob alone", start = false, home = bob.home, wrapRoomService = bobCalls::wrap)
        bobAlone.identity.start()
        bobAlone.rooms.leave(room)
        val annAlone = harness.device("Ann alone", start = false, home = ann.home, wrapRoomService = annCalls::wrap)
        annAlone.identity.start()
        annAlone.rooms.leave(room)

        annAlone.rooms.refresh()
        bobAlone.rooms.refresh()

        assertNull(annAlone.rooms.state.value.rooms[room])
        assertNull(bobAlone.rooms.state.value.rooms[room])
        assertFalse(annCalls.counted(room))
        assertFalse(bobCalls.counted(room))
    }

    @Test
    fun aLeaveWithNoAnswerKeepsTheRoomUntilALaterLeaveReachesTheServer() = recoveryScenario {
        val calls = LeaveCalls()
        val ann = harness.device("Ann", wrapRoomService = calls::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        calls.failure.set(IOException("no answer"))

        assertFailsWith<ClientError.Offline> { ann.core.rooms.leave(room) }
        assertNotNull(ann.core.rooms.state.value.rooms[room])

        calls.failure.set(null)
        ann.leave(room)
        assertNull(ann.core.rooms.state.value.rooms[room])
        assertFalse(calls.counted(room))
    }

    @Test
    fun aRoomStillLeavesTheDeviceWhenTheServerHasNoLeaveCall() = recoveryScenario {
        val calls = LeaveCalls()
        val ann = harness.device("Ann", wrapRoomService = calls::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        calls.failure.set(GrpcException(GrpcStatus.UNIMPLEMENTED, "unknown method"))

        ann.leave(room)

        assertNull(ann.core.rooms.state.value.rooms[room])
    }

    @Test
    fun aBrokenSiblingCanStillLeaveARoomItsAccountAlreadyLeft() = recoveryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val phone = harness.device("Ann phone")
        phone.joinAccountOf(ann)
        phone.settled(room) { !it.joining && it.broken == null }
        phone.stop()
        repeat(3) { ann.setRoomName(room, "Name $it") }
        harness.expireLog(room.bytes.toByteArray(), keepLast = 1)
        val broken = harness.device("Ann phone again", home = phone.home)
        broken.settled(room) { it.broken != null }
        ann.leave(room)

        broken.leave(room)

        assertNull(broken.core.rooms.state.value.rooms[room])
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
