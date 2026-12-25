package app.fresence.client.delivery

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.joinAndWait
import app.fresence.client.runtime.Pace
import app.fresence.client.scenario
import app.fresence.model.AccountId
import com.google.rpc.ErrorInfo
import com.google.rpc.Status
import com.squareup.wire.AnyMessage
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.content.v1.Card
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
import kotlinx.coroutines.CompletableDeferred
import okio.ByteString
import org.junit.ClassRule
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private const val SPEEDUP = 600

internal object HurriedPace : Pace {
    override fun now(): Duration = Pace.Real.now() * SPEEDUP

    override suspend fun <T> race(wait: Duration, block: suspend () -> T): T? = Pace.Real.race(wait / SPEEDUP, block)
}

private class FullRoom {
    val full = AtomicReference<ByteString?>(null)
    val refused = CompletableDeferred<Unit>()

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
            val call = real.SendMessage()
            return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                    if (request.group_id != full.get()) return call.execute(request)
                    refused.complete(Unit)
                    val status = GrpcStatus.RESOURCE_EXHAUSTED
                    val info = AnyMessage.pack(ErrorInfo(reason = "room_log_quota", domain = "fresence"))
                    throw GrpcException(status, "full", Status(code = status.code, details = listOf(info)).encode(), null)
                }
            }
        }
    }
}

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

class CardPublisherLimitScenarioTest {
    @Test
    fun aCardAFullRoomRefusedGoesOutOnTheBackoffOnceTheRoomHasSpace() = scenario {
        val full = FullRoom()
        val ann = harness.device("ann", wrapRoomService = full::wrap).also { it.createAccount("Ann") }
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        val room = ann.createRoom("Full")
        bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
        val annId = ann.account()
        full.full.set(room.bytes)

        ann.editAccount(null) { it.copy(main_card = (it.main_card ?: Card()).copy(name = "Ann renamed")) }
        full.refused.await()
        full.full.set(null)

        val seen = bob.awaitModel(20.seconds) { it.cards[room]?.get(annId)?.card?.name == "Ann renamed" }
        assertEquals("Ann renamed", seen.cards[room]?.get(annId)?.card?.name)
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true, pace = HurriedPace)
    }
}
