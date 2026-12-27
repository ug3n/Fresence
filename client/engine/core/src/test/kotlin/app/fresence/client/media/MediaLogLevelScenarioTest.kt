package app.fresence.client.media

import app.fresence.client.AWAIT_CEILING
import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.awaitWhere
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import com.google.rpc.ErrorInfo
import com.google.rpc.Status
import com.squareup.wire.AnyMessage
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.media.v1.DeleteMediaRequest
import fresence.media.v1.DeleteMediaResponse
import fresence.media.v1.GetMediaRequest
import fresence.media.v1.GetMediaResponse
import fresence.media.v1.MediaServiceClient
import okio.ByteString
import org.junit.ClassRule
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

private val TTL = 1.days

private fun photo(): LocalFile {
    val header = byteArrayOf(-1, -40, -1, -64, 0, 17, 8, 1, -32, 2, -128, 3, 1, 34, 0, 2, 17, 1, 3, 17, 1)
    val bytes = header + Random(1).nextBytes(10_000)
    val file = File.createTempFile("fresence-source", ".jpg")
    file.writeBytes(bytes)
    file.deleteOnExit()
    return LocalFile(file.absolutePath)
}

private fun serverAnswer(status: GrpcStatus, reason: String): GrpcException {
    val info = AnyMessage.pack(ErrorInfo(reason = reason, domain = "fresence"))
    return GrpcException(status, "message", Status(code = status.code, details = listOf(info)).encode(), null)
}

private class FaultyMedia {
    val fetch = AtomicReference<((GetMediaResponse) -> GetMediaResponse)?>(null)
    val delete = AtomicReference<Exception?>(null)
    val deletesAsked = ConcurrentLinkedQueue<ByteString>()

    fun wrap(real: MediaServiceClient): MediaServiceClient = object : MediaServiceClient by real {
        override fun GetMedia(): GrpcCall<GetMediaRequest, GetMediaResponse> {
            val call = real.GetMedia()
            return object : GrpcCall<GetMediaRequest, GetMediaResponse> by call {
                override suspend fun execute(request: GetMediaRequest): GetMediaResponse {
                    val answer = call.execute(request)
                    return fetch.get()?.invoke(answer) ?: answer
                }
            }
        }

        override fun DeleteMedia(): GrpcCall<DeleteMediaRequest, DeleteMediaResponse> {
            val call = real.DeleteMedia()
            return object : GrpcCall<DeleteMediaRequest, DeleteMediaResponse> by call {
                override suspend fun execute(request: DeleteMediaRequest): DeleteMediaResponse {
                    deletesAsked += request.media_id
                    delete.get()?.let { throw it }
                    return call.execute(request)
                }
            }
        }
    }
}

private val TestDevice.errors: List<String> get() = log.events.filter { it.startsWith("error:") }

private class Home(val owner: TestDevice, val viewer: TestDevice, val room: RoomId)

private suspend fun NextHarness.home(owner: FaultyMedia = FaultyMedia(), viewer: FaultyMedia = FaultyMedia()): Home {
    val ann = device("Ann", wrapMediaService = owner::wrap).also { it.createAccount("Ann") }
    val bob = device("Bob", wrapMediaService = viewer::wrap).also { it.createAccount("Bob") }
    val room = ann.createRoom("Home")
    bob.joinAndWait(ann.invite(room, 1, TTL))
    return Home(ann, bob, room)
}

private suspend fun Home.post() = owner.post(photo(), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)

private suspend fun Home.posted() = viewer.awaitModel { it.media.items[room].orEmpty().size == 1 }.media.items.getValue(room).single()

class MediaLogLevelScenarioTest {
    @Test
    fun aFetchTheServerFailsIsAWarningAndTheFileStillArrives() = scenario {
        val faults = FaultyMedia()
        val home = harness.home(viewer = faults)
        faults.fetch.set { throw serverAnswer(GrpcStatus.INTERNAL, "store_failed") }
        home.post()

        home.viewer.log.awaitCount(2, "warn:media_fetch_failed")
        faults.fetch.set(null)

        home.viewer.awaitModel { it.media.files.size == 1 }
        assertEquals(emptyList(), home.viewer.errors)
    }

    @Test
    fun aFetchThatFailsInTheAppItselfIsAnErrorWithItsCause() = scenario {
        val faults = FaultyMedia()
        val home = harness.home(viewer = faults)
        faults.fetch.set { it.copy(url = "not a url") }
        home.post()

        home.viewer.log.awaitCount(1, "error:media_fetch_failed")

        assertIs<IllegalArgumentException>(home.viewer.log.causes("error:media_fetch_failed").first())
    }

    @Test
    fun aDeleteTheServerFailsIsAWarningAndGoesThroughLater() = scenario {
        val faults = FaultyMedia()
        val home = harness.home(owner = faults)
        home.post()
        val item = home.posted()
        faults.delete.set(serverAnswer(GrpcStatus.INTERNAL, "store_failed"))

        home.owner.deleteMedia(item.ref.id)
        home.owner.log.awaitCount(1, "warn:media_operation_failed")
        faults.delete.set(null)

        home.viewer.awaitModel { it.media.items[home.room].orEmpty().isEmpty() }
        assertEquals(emptyList(), home.owner.errors)
    }

    @Test
    fun aRefusedDeleteIsAnErrorIsNotSentAgainAndThePostStaysDeleted() = scenario {
        val faults = FaultyMedia()
        val home = harness.home(owner = faults)
        home.post()
        home.post()
        val (first, second) = home.viewer.awaitModel { it.media.items[home.room].orEmpty().size == 2 }.media.items.getValue(home.room)
        faults.delete.set(serverAnswer(GrpcStatus.PERMISSION_DENIED, "denied"))

        home.owner.deleteMedia(first.ref.id)
        home.owner.log.awaitCount(1, "error:media_operation_refused")
        faults.delete.set(null)
        home.owner.deleteMedia(second.ref.id)

        home.viewer.awaitModel { it.media.items[home.room].orEmpty().isEmpty() }
        home.owner.core.stores.outbox.state.awaitWhere(AWAIT_CEILING, "the media ops to drain", { "media_ops ${it.media_ops}" }) {
            it.media_ops.isEmpty()
        }
        assertEquals(listOf(first.ref.id.bytes, second.ref.id.bytes), faults.deletesAsked.toList())
    }

    @Test
    fun aFailedCallIsLoggedByBothSidesUnderOneTraceId() = scenario {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        harness.sql("ALTER TABLE rooms.groups RENAME TO groups_gone")
        try {
            assertFailsWith<ClientError.Failed> { ann.createRoom("Home") }
        } finally {
            harness.sql("ALTER TABLE rooms.groups_gone RENAME TO groups")
        }

        val trace = ann.log.fields("warn:rpc_failed").first()["trace_id"] as String

        val lines = harness.serverLog().filter { trace in it }
        assertEquals(1, lines.count { "rpc_request_handled" in it }, lines.toString())
    }

    @Test
    fun anUnreachableServerLogsNoError() = scenario {
        val home = harness.home()
        home.post()
        val item = home.posted()
        harness.setOffline(true)
        try {
            home.owner.deleteMedia(item.ref.id)
            home.post()
            home.owner.log.awaitCount(1, "info:media_operation_offline")
            home.owner.log.awaitCount(1, "info:media_upload_offline")
            assertFailsWith<ClientError.Offline> { home.owner.createRoom("Offline") }

            assertEquals(emptyList(), home.owner.errors)
            assertEquals(emptyList(), home.viewer.errors)
        } finally {
            harness.setOffline(false)
        }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
