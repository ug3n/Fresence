package app.fresence.client.rooms

import app.fresence.client.Hold
import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.WallJumpClock
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.awaitWelcomeCommits
import app.fresence.client.delivery.Network
import app.fresence.client.delivery.refusedWith
import app.fresence.client.identity.accountGroupId
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import app.fresence.model.RoomView
import app.fresence.model.stickerStacks
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcStatus
import fresence.content.v1.Device
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.GetChainRequest
import fresence.identity.v1.GetChainResponse
import fresence.rooms.v1.AckWelcomesRequest
import fresence.rooms.v1.AckWelcomesResponse
import fresence.rooms.v1.GetWelcomesRequest
import fresence.rooms.v1.GetWelcomesResponse
import fresence.rooms.v1.PendingWelcome
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import org.junit.ClassRule
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

private val TTL = 1.days

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private suspend fun TestDevice.deviceId(): DeviceId = checkNotNull(awaitModel { it.me != null }.me).device

private suspend fun TestDevice.settled(id: RoomId, predicate: (RoomView) -> Boolean = { true }): RoomView {
    core.rooms.refresh()
    return awaitModel { m -> m.rooms.any { it.id == id && predicate(it) } }.rooms.single { it.id == id }
}

private suspend fun TestDevice.noRoom(id: RoomId) {
    core.rooms.refresh()
    awaitModel { m -> m.rooms.none { it.id == id } }
}

private suspend fun TestDevice.leaves(room: RoomId, account: AccountId): Int =
    identity.crypto.members(room.bytes.toByteArray()).count { it.account.contentEquals(account.bytes.toByteArray()) }

private suspend fun TestDevice.awaitLeaves(room: RoomId, account: AccountId, count: Int, others: List<TestDevice> = emptyList()) {
    val seen = awaitPasses(
        pass = {
            for (d in others + this) runCatching { d.core.rooms.refresh() }
        },
        probe = { leaves(room, account) },
        done = { it == count },
    )
    assertEquals(count, seen)
}

private suspend fun NextHarness.person(name: String, wrap: (RoomServiceClient) -> RoomServiceClient = { it }): TestDevice =
    device(name, wrapRoomService = wrap).also { it.createAccount(name) }

private data class RefusedJoin(val laptop: TestDevice, val bob: TestDevice, val room: RoomId)

private suspend fun NextHarness.refusedJoin(): RefusedJoin {
    val phone = person("Ann")
    val room = phone.createRoom("Dinner")
    val laptop = device("Ann laptop")
    laptop.joinAccountOf(phone)
    laptop.settled(room) { !it.joining }
    val served = WelcomeFeed()
    val bob = person("Bob", served::wrap)
    served.hold.set(true)
    bob.join(phone.invite(room, maxUses = 1, ttl = TTL))
    laptop.awaitLeaves(room, bob.account(), 1, listOf(phone))
    laptop.revokeDevice(phone.deviceId())
    phone.stop()

    served.hold.set(false)
    bob.core.rooms.refresh()
    bob.log.awaitCount(1, "warn:rooms_welcome_refused")
    val refused = bob.awaitModel { m -> m.rooms.any { it.id == room && it.refused } }.rooms.single { it.id == room }
    assertTrue(refused.joining)
    return RefusedJoin(laptop, bob, room)
}

private suspend fun NextHarness.joined(host: TestDevice, name: String, room: RoomId): TestDevice {
    val guest = person(name)
    val before = host.identity.crypto.epoch(room.bytes.toByteArray())
    guest.join(host.invite(room, maxUses = 1, ttl = TTL))
    guest.settled(room) { !it.joining }
    host.awaitWelcomeCommits(guest, room.bytes.toByteArray(), before)
    return guest
}

private fun welcomeScenario(block: suspend CoroutineScope.() -> Unit) = scenario {
    try {
        block()
    } finally {
        RoomsWelcomeScenarioTest.harness.stopDevices()
    }
}

private class SentMessages {
    private val requests = CopyOnWriteArrayList<SendMessageRequest>()

    fun inEpoch(room: RoomId, epoch: ULong): Int = requests.filter { it.group_id == room.bytes && it.epoch == epoch.toLong() }.distinctBy { it.message }.size

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
            val call = real.SendMessage()
            return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                    requests += request
                    return call.execute(request)
                }
            }
        }
    }
}

private class WelcomeFeed {
    val seen = CopyOnWriteArrayList<PendingWelcome>()
    val replay = AtomicReference<List<PendingWelcome>>(emptyList())
    val relabel = AtomicReference<ByteString?>(null)
    val hold = AtomicBoolean()
    val acks = CopyOnWriteArrayList<AckWelcomesRequest>()
    val loseNextAck = AtomicBoolean()

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun AckWelcomes(): GrpcCall<AckWelcomesRequest, AckWelcomesResponse> {
            val call = real.AckWelcomes()
            return object : GrpcCall<AckWelcomesRequest, AckWelcomesResponse> by call {
                override suspend fun execute(request: AckWelcomesRequest): AckWelcomesResponse {
                    acks += request
                    if (loseNextAck.getAndSet(false)) throw IOException("lost before the server")
                    return call.execute(request)
                }
            }
        }

        override fun GetWelcomes(): GrpcCall<GetWelcomesRequest, GetWelcomesResponse> {
            val call = real.GetWelcomes()
            return object : GrpcCall<GetWelcomesRequest, GetWelcomesResponse> by call {
                override suspend fun execute(request: GetWelcomesRequest): GetWelcomesResponse {
                    if (hold.get()) return GetWelcomesResponse()
                    val answer = call.execute(request)
                    seen.addAll(answer.welcomes)
                    val label = relabel.get()
                    val served = if (label == null) answer.welcomes else answer.welcomes.map { it.copy(group_id = label) }
                    return answer.copy(welcomes = served + replay.get())
                }
            }
        }
    }
}

private typealias AckCall = GrpcCall<AckWelcomesRequest, AckWelcomesResponse>

private fun ackingThrough(wrap: (AckCall) -> AckCall): (RoomServiceClient) -> RoomServiceClient = { real ->
    object : RoomServiceClient by real {
        override fun AckWelcomes() = wrap(real.AckWelcomes())
    }
}

private fun GrpcCall<AckWelcomesRequest, AckWelcomesResponse>.cutOnce(armed: AtomicBoolean, cut: () -> Unit) =
    object : GrpcCall<AckWelcomesRequest, AckWelcomesResponse> by this {
        override suspend fun execute(request: AckWelcomesRequest): AckWelcomesResponse {
            if (armed.getAndSet(false)) {
                cut()
                throw IOException("the network is lost")
            }
            return this@cutOnce.execute(request)
        }
    }

private fun GrpcCall<AckWelcomesRequest, AckWelcomesResponse>.lostUntil(open: AtomicBoolean) =
    object : GrpcCall<AckWelcomesRequest, AckWelcomesResponse> by this {
        override suspend fun execute(request: AckWelcomesRequest): AckWelcomesResponse {
            if (!open.get()) throw IOException("lost before the server")
            return this@lostUntil.execute(request)
        }
    }

private fun AppModel.notesOn(room: RoomId, owner: AccountId): List<String> =
    stickerStacks(room)[owner]?.let { it.shown + it.waiting }.orEmpty().mapNotNull { it.sticker.items.singleOrNull()?.text?.text }

private suspend fun TestDevice.awaitSticker(room: RoomId, owner: AccountId, text: String) = awaitModel("the sticker $text") { m ->
    m.stickerStacks(room)[owner]?.shown.orEmpty().any { it.sticker.items.singleOrNull()?.text?.text == text }
}

private fun refusingTheChainOf(account: AccountId, times: Int): (AccountServiceClient) -> AccountServiceClient {
    val left = AtomicInteger(times)
    return { real ->
        object : AccountServiceClient by real {
            override fun GetChain(): GrpcCall<GetChainRequest, GetChainResponse> {
                val call = real.GetChain()
                return object : GrpcCall<GetChainRequest, GetChainResponse> by call {
                    override suspend fun execute(request: GetChainRequest): GetChainResponse {
                        if (request.account_id == account.bytes && left.getAndDecrement() > 0) throw refusedWith(GrpcStatus.UNAVAILABLE, "")
                        return call.execute(request)
                    }
                }
            }
        }
    }
}

class RoomsWelcomeScenarioTest {
    @Test
    fun aRoomOpensByItselfAfterTheServerCouldNotTellWhoAMemberIs() = welcomeScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val carol = harness.person("Carol")
        carol.joinAndWait(ann.invite(room, maxUses = 1, ttl = TTL))
        val bob = harness.device("Bob", wrapAccountService = refusingTheChainOf(carol.account(), times = 3)).also { it.createAccount("Bob") }

        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))

        bob.awaitModel("the room open") { m -> m.rooms.any { it.id == room && !it.joining && it.members.size == 3 } }
    }

    @Test
    fun aNoteWrittenBeforeTheJoinConfirmationGoesOutOnceAfterARestart() = welcomeScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val annId = ann.account()
        val acks = AtomicBoolean(false)
        val losingAcks = ackingThrough { it.lostUntil(acks) }
        val bob = harness.person("Bob", losingAcks)

        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
        bob.awaitModel("the room at Bob") { m -> m.rooms.any { it.id == room && !it.joining } }
        harness.setOffline(true)
        bob.stickText(room, annId, "kept")
        bob.kill()
        harness.setOffline(false)
        val back = harness.device("Bob", home = bob.home, wrapRoomService = losingAcks)
        back.awaitModel("the room after the restart") { m -> m.rooms.any { it.id == room && !it.joining } }
        val written = runCatching { back.stickText(room, annId, "after") }

        assertNull(written.exceptionOrNull())
        acks.set(true)
        back.core.setNetwork(Network(available = true, metered = false))
        val seen = ann.awaitModel("both notes") { m -> m.notesOn(room, annId).containsAll(listOf("kept", "after")) }
        assertEquals(listOf("after", "kept"), seen.notesOn(room, annId).sorted())
        back.awaitModel("nothing left unsent") { it.pending.isEmpty() }
    }

    @Test
    fun aNoteWrittenRightAfterTheNetworkCutTheJoinConfirmationGoesOut() = welcomeScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val annId = ann.account()
        val armed = AtomicBoolean(true)
        val bob = harness.person("Bob", ackingThrough { it.cutOnce(armed) { harness.setOffline(true) } })

        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
        bob.awaitModel("the room at Bob") { m -> !armed.get() && m.rooms.any { it.id == room && !it.joining } }
        harness.setOffline(false)
        bob.core.setNetwork(Network(available = true, metered = false))
        val written = runCatching { bob.stickText(room, annId, "cut") }

        ann.awaitSticker(room, annId, "cut")
        assertNull(written.exceptionOrNull())
        bob.awaitModel("nothing left unsent") { it.pending.isEmpty() }
    }

    @Test
    fun aDeviceEntryWrittenOnALinkedDeviceBeforeTheServerHeardItsJoinReachesTheFirstOne() = welcomeScenario {
        val phone = harness.person("Ann")
        val hold = Hold()
        val desktop = harness.device("Ann desktop", wrapRoomService = ackingThrough(hold::on))
        val kettle = Device(device_id = "kettle".encodeUtf8(), name = "Kettle")

        // The edit returns after it read the log back, and that waits for the join holding the ack: it is not awaited here.
        hold.overtake(action = { desktop.joinAccountOf(phone) }) {
            desktop.awaitModel("the account at the desktop") { it.me != null }
            launch { desktop.editAccount(null) { it.copy(devices = it.devices + kettle) } }
            phone.awaitModel("the desktop's entry") { m -> m.me?.content?.devices.orEmpty().any { it.name == "Kettle" } }
        }
    }

    @Test
    fun aRevokedDeviceLeafIsRemovedOnceByHonestDevicesAndANewDeviceIsAddedAfterwards() = welcomeScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val bobAccount = bob.account()
        val phone = harness.device("Bob phone")
        phone.joinAccountOf(bob)
        phone.settled(room) { !it.joining && it.broken == null }
        ann.awaitLeaves(room, bobAccount, 2)

        bob.revokeDevice(phone.deviceId())
        phone.stop()
        ann.awaitLeaves(room, bobAccount, 1, listOf(bob))
        bob.awaitLeaves(room, bobAccount, 1, listOf(ann))

        val fresh = harness.device("Bob new phone")
        fresh.joinAccountOf(bob)
        fresh.settled(room) { !it.joining && it.broken == null }
        ann.awaitLeaves(room, bobAccount, 2, listOf(bob))
        assertNull(ann.settled(room).broken)
        assertNull(bob.settled(room).broken)
        assertEquals(emptyList(), ann.log.fields("warn:room_commit_refused"))
        assertEquals(emptyList(), bob.log.fields("warn:room_commit_refused"))
    }

    @Test
    fun aRefusedWelcomeDeletesItsKeyPackageKeySoTheSameWelcomeServedLaterJoinsNothing() = welcomeScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val served = WelcomeFeed()
        val bob = harness.person("Bob", served::wrap)
        served.relabel.set(ByteString.of(*ByteArray(32) { 7 }))
        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
        bob.log.awaitCount(1, "warn:rooms_welcome_refused")
        val original = served.seen.filter { it.group_id == room.bytes }

        served.relabel.set(null)
        served.replay.set(original)
        repeat(3) { bob.core.rooms.refresh() }

        assertTrue(original.isNotEmpty())
        assertNull(bob.core.rooms.state.value.rooms[room]?.policy)
        assertTrue(bob.awaitModel { m -> m.rooms.any { it.id == room } }.rooms.single { it.id == room }.joining)
    }

    @Test
    fun aWelcomeThatFailsToJoinIsAckedRejectedAndNeverJoined() = welcomeScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val served = WelcomeFeed()
        val bob = harness.person("Bob", served::wrap)
        served.relabel.set(ByteString.of(*ByteArray(32) { 7 }))
        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
        bob.log.awaitCount(1, "warn:rooms_welcome_refused")
        val welcome = served.seen.single { it.group_id == room.bytes }
        bob.awaitPasses(
            pass = { runCatching { bob.core.rooms.refresh() } },
            probe = { served.acks.any { welcome.id in it.rejected_ids } },
            done = { it },
        )
        assertTrue(served.acks.none { welcome.id in it.joined_ids })
    }

    @Test
    fun aDeviceKilledWhileTakingAWelcomeDoesNotShowTheRoomAsJoiningAfterItIsRemoved() = welcomeScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val watched = AtomicReference<TestDevice>()
        val died = AtomicBoolean()
        var records = 0
        val bob = harness.device("Bob", afterMlsWrite = {
            val joining = watched.get()
            if (joining != null && joining.core.stores.mls.records().size > records && died.compareAndSet(false, true)) error("killed")
        }).also { it.createAccount("Bob") }
        records = bob.core.stores.mls.records().size
        watched.set(bob)
        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
        bob.awaitPasses(
            pass = {
                ann.core.rooms.refresh()
                runCatching { bob.core.rooms.refresh() }
            },
            probe = { died.get() },
            done = { it },
        )
        assertTrue(died.get())
        bob.kill()

        val disk = harness.device("Bob disk", home = bob.home, start = false)
        disk.identity.start()
        assertTrue(disk.identity.crypto.held(room.bytes.toByteArray()), "killed before the group was written")
        disk.kill()

        val back = harness.device("Bob again", home = bob.home)
        back.settled(room) { !it.joining }
        ann.rooms.kick(room, back.account())
        back.noRoom(room)
    }

    @Test
    fun aWelcomeOfAHeldGroupIsAckedJoined() = welcomeScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val served = WelcomeFeed()
        val phone = harness.device("Bob phone", wrapRoomService = served::wrap)
        phone.joinAccountOf(bob)
        phone.settled(room) { !it.joining && it.broken == null }
        val first = served.seen.single { it.group_id == room.bytes }
        served.replay.set(listOf(first))
        phone.awaitPasses(
            pass = { runCatching { phone.core.rooms.refresh() } },
            probe = { served.acks.count { first.id in it.joined_ids } },
            done = { it >= 2 },
        )
        assertTrue(served.acks.none { first.id in it.rejected_ids })
    }

    @Test
    fun aRoomWhoseFirstWelcomeAckWasLostIsAckedOnALaterPass() = welcomeScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val served = WelcomeFeed()
        val bob = harness.person("Bob", served::wrap)
        served.loseNextAck.set(true)

        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))

        val acked = bob.awaitPasses(
            pass = { runCatching { bob.core.rooms.refresh() } },
            probe = { served.acks.count { it.joined_ids.isNotEmpty() } },
            done = { it >= 2 },
        )
        assertTrue(acked >= 2)
        assertEquals(2, bob.settled(room) { !it.joining && it.broken == null }.members.size)
    }

    @Test
    fun aDuplicateWelcomeOfAHeldRoomChangesNothingAndAReAddAfterARemovalIsAcceptedOnce() = welcomeScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val bobAccount = bob.account()
        val served = WelcomeFeed()
        val phone = harness.device("Bob phone", wrapRoomService = served::wrap)
        phone.joinAccountOf(bob)
        phone.settled(room) { !it.joining && it.broken == null }
        val first = served.seen.filter { it.group_id == room.bytes }
        assertEquals(1, first.size)
        served.replay.set(first)
        repeat(2) { phone.core.rooms.refresh() }
        assertNull(phone.settled(room).broken)
        assertEquals(2, phone.leaves(room, bobAccount))

        served.replay.set(emptyList())
        val before = phone.identity.crypto.epoch(room.bytes.toByteArray())
        bob.rooms.removeOwnDevice(room, phone.deviceId())
        phone.core.rooms.refresh()
        phone.awaitPasses(
            pass = {
                runCatching { phone.core.rooms.refresh() }
                runCatching { bob.core.rooms.refresh() }
            },
            probe = { served.seen.count { it.group_id == room.bytes } },
            done = { it >= 2 },
        )

        assertEquals(2, served.seen.count { it.group_id == room.bytes })
        val back = phone.settled(room) { !it.joining && it.broken == null }
        assertEquals(2, back.members.size)
        assertEquals(2, phone.leaves(room, bobAccount))
        assertTrue(phone.identity.crypto.epoch(room.bytes.toByteArray()) > before)
        assertEquals(emptyList(), ann.log.fields("warn:room_commit_refused"))
    }

    @Test
    fun anAccountLeavingFromOneDeviceRemovesItsSiblingInlineAndItselfByReferenceAndBothDeleteTheirState() = welcomeScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val bobAccount = bob.account()
        val phone = harness.device("Bob phone")
        phone.joinAccountOf(bob)
        phone.settled(room) { !it.joining && it.broken == null }
        ann.awaitLeaves(room, bobAccount, 2)

        phone.leave(room)

        ann.awaitLeaves(room, bobAccount, 0, listOf(phone, bob))
        bob.noRoom(room)
        phone.noRoom(room)
        assertEquals(1, ann.settled(room) { it.members.size == 1 }.members.size)
        assertNull(bob.identity.crypto.cursor(room.bytes.toByteArray()))
        assertNull(phone.identity.crypto.cursor(room.bytes.toByteArray()))
        assertEquals(emptyList(), ann.log.fields("warn:room_commit_refused"))
    }

    @Test
    fun aWelcomeSignedByAnInviterRevokedBeforeItWasFetchedIsRefusedAndAKickPlusANewLinkJoinsTheRoom() = welcomeScenario {
        val (laptop, bob, room) = harness.refusedJoin()
        val bobAccount = bob.account()

        laptop.kick(room, bobAccount)
        laptop.awaitLeaves(room, bobAccount, 0)
        bob.join(laptop.invite(room, maxUses = 1, ttl = TTL))
        val joined = bob.settled(room) { !it.joining }
        assertNull(joined.broken)
        assertFalse(joined.refused)
        assertEquals(2, joined.members.size)
    }

    @Test
    fun aRefusalMarkedSeenStaysSeenAfterARestartAndTheNextAskStartsUnseen() = welcomeScenario {
        val (laptop, bob, room) = harness.refusedJoin()
        val bobAccount = bob.account()
        assertFalse(bob.settled(room).refusalSeen)

        bob.dismissRefusal(room)
        bob.awaitModel { m -> m.rooms.any { it.id == room && it.refusalSeen } }
        bob.stop()
        val served = WelcomeFeed()
        served.hold.set(true)
        val back = harness.device("Bob again", home = bob.home, wrapRoomService = served::wrap)

        val kept = back.awaitModel { m -> m.rooms.any { it.id == room } }.rooms.single { it.id == room }
        assertTrue(kept.refused && kept.refusalSeen, "$kept")

        laptop.kick(room, bobAccount)
        laptop.awaitLeaves(room, bobAccount, 0)
        back.join(laptop.invite(room, maxUses = 1, ttl = TTL))
        val asked = back.awaitModel { m -> m.rooms.any { it.id == room && !it.refused } }.rooms.single { it.id == room }
        assertTrue(asked.joining && !asked.refusalSeen, "$asked")
    }

    @Test
    fun twoAccountsLeavingAtOnceEndWithTheStateDeletedOnEveryDeviceAndNoRefusedCommit() = welcomeScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)

        leaveTogether(room, listOf(ann, bob))
    }

    @Test
    fun fiveAccountsLeavingAtOnceEndWithTheStateDeletedOnEveryDeviceAndNoRefusedCommit() = welcomeScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val others = listOf("Bob", "Cleo", "Dan", "Eve").map { harness.joined(ann, it, room) }

        leaveTogether(room, listOf(ann) + others)
    }

    @Test
    fun aLeafKeyIsRenewedAfterAWelcomeAndThenEverySevenDaysOnAQuietGroup() = welcomeScenario {
        val clock = WallJumpClock()
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.device("Bob", clock = clock).also { it.createAccount("Bob") }
        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
        bob.settled(room) { !it.joining }
        val group = room.bytes.toByteArray()
        val accountGroup = accountGroupId(bob.account())
        suspend fun epochs() = bob.identity.crypto.epoch(group) to bob.identity.crypto.epoch(accountGroup)

        // the Add of Bob, then the commit Bob owes for the Welcome, with no further pass asked of him
        assertEquals(2uL to 0uL, bob.awaitPasses(pass = {}, probe = { epochs() }, done = { it == 2uL to 0uL }))

        clock.by = 6.days
        bob.rooms.refresh()
        assertEquals(2uL to 0uL, epochs())

        clock.by = 7.days + 1.hours
        val pace = harness.pace as TestPace
        assertEquals(3uL to 1uL, bob.awaitPasses(pass = { pace.advance(1.hours) }, probe = { epochs() }, done = { it == 3uL to 1uL }))

        // the clock that stamped that renewal ran ahead and is now set right
        clock.by = 0.days
        assertEquals(4uL to 2uL, bob.awaitPasses(pass = { pace.advance(1.hours) }, probe = { epochs() }, done = { it == 4uL to 2uL }))

        ann.settled(room)
        assertEquals(4uL, ann.identity.crypto.epoch(group))
    }

    @Test
    fun aDeviceRenewsItsLeafOnceItHasSentItsShareOfTheEpoch() = welcomeScenario {
        val share = 8
        val sent = SentMessages()
        val ann = harness.device("Ann", sendsPerLeaf = share.toLong(), wrapRoomService = sent::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val bobAccount = bob.account()
        val group = room.bytes.toByteArray()
        val epoch = ann.identity.crypto.epoch(group)

        var notes = 0
        while (notes < share && ann.identity.crypto.epoch(group) == epoch) ann.stickText(room, bobAccount, "note ${notes++}")
        assertEquals(epoch + 1uL, ann.awaitPasses(pass = {}, probe = { ann.identity.crypto.epoch(group) }, done = { it > epoch }))
        val spent = sent.inEpoch(room, epoch)
        assertTrue(spent >= share, "the leaf was renewed after $spent messages of $share")

        bob.settled(room)
        assertEquals(epoch + 1uL, bob.identity.crypto.epoch(group))
    }

    private suspend fun leaveTogether(room: RoomId, everyone: List<TestDevice>) = coroutineScope {
        everyone.map { async { it.leave(room) } }.awaitAll()
        repeat(4) { everyone.forEach { runCatching { it.core.rooms.refresh() } } }

        everyone.forEach {
            it.noRoom(room)
            assertNull(it.identity.crypto.cursor(room.bytes.toByteArray()))
            assertEquals(emptyList(), it.log.fields("warn:room_commit_refused"))
        }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
