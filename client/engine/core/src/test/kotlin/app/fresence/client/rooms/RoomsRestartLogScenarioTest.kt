package app.fresence.client.rooms

import app.fresence.client.CrashPoint
import app.fresence.client.FaultInjector
import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.awaitWelcomeCommits
import app.fresence.client.scenario
import app.fresence.client.stickerTexts
import app.fresence.model.AccountId
import app.fresence.model.RoomId
import app.fresence.model.RoomView
import com.squareup.wire.GrpcCall
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendCommitRequest
import fresence.rooms.v1.SendCommitResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import org.junit.ClassRule
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private val TTL = 1.days

private fun restartScenario(block: suspend CoroutineScope.() -> Unit) = scenario {
    try {
        block()
    } finally {
        RoomsRestartLogScenarioTest.faults.clear()
        RoomsRestartLogScenarioTest.harness.stopDevices()
    }
}

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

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

private suspend fun TestDevice.stickersSeen(room: RoomId, target: AccountId, wanted: Set<String>): List<String> {
    core.rooms.refresh()
    return awaitModel(30.seconds) { it.stickerTexts(room, target).containsAll(wanted) }.stickerTexts(room, target)
}

private class CommitGate {
    val gate = AtomicReference<CompletableDeferred<Unit>?>(null)
    val reached = CompletableDeferred<Unit>()

    fun wrap(client: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by client {
        override fun SendCommit(): GrpcCall<SendCommitRequest, SendCommitResponse> {
            val call = client.SendCommit()
            return object : GrpcCall<SendCommitRequest, SendCommitResponse> by call {
                override suspend fun execute(request: SendCommitRequest): SendCommitResponse {
                    gate.get()?.let { gated ->
                        reached.complete(Unit)
                        gated.await()
                        call.execute(request)
                        throw IOException("reply lost")
                    }
                    return call.execute(request)
                }
            }
        }
    }
}

class RoomsRestartLogScenarioTest {
    @Test
    fun anOwnCommitBehindApplicationMessagesOnTwoLogPagesIsMergedAfterAllThoseMessagesWereReadAcrossARestart() = restartScenario {
        val trace = CommitGate()
        val point = CrashPoint(at = 2)
        val ann = harness.device("Ann", wrapRoomService = trace::wrap, afterMlsWrite = point.hook).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val group = room.bytes.toByteArray()

        val release = CompletableDeferred<Unit>()
        trace.gate.set(release)
        val renamed = async { runCatching { ann.setRoomName(room, "Supper") } }
        trace.reached.await()
        val titles = setOf("One", "Two", "Three")
        val annId = checkNotNull(ann.awaitModel { it.me != null }.me).account
        titles.forEach { bob.stickText(room, annId, it) }
        release.complete(Unit)
        assertTrue(renamed.await().isFailure)
        trace.gate.set(null)

        faults.arm("GetLog", "cut_page", times = 1000, keep = 1)
        point.during { ann.awaitPasses(pass = { runCatching { ann.core.rooms.refresh() } }, probe = { point.crashed }, done = { it }) }
        assertTrue(point.crashed, "the restart point between two log pages was never reached")
        ann.kill()

        val back = harness.device("Ann again", home = ann.home)
        faults.clear()
        assertEquals("Supper", back.settled(room) { it.name.value == "Supper" }.name.value)
        val shown = runCatching { back.stickersSeen(room, annId, titles) }
        assertTrue(
            shown.isSuccess,
            "stickers missing; before restart: ${ann.log.events.distinct()}; after: ${back.log.events.distinct()}; " +
                "bob has ${bob.model.value.stickerTexts(room, annId)}",
        )
        assertEquals(titles, shown.getOrThrow().filter { it in titles }.toSet())
        assertEquals(1, back.stickersSeen(room, annId, titles).count { it == "One" })
        assertEquals(bob.identity.crypto.epoch(group), back.identity.crypto.epoch(group))
        assertNull(back.settled(room).broken)
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
        val faults = FaultInjector(harness)
    }
}
