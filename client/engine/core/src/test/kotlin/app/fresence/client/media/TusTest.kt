package app.fresence.client.media

import app.fresence.model.ClientError
import com.sun.net.httpserver.HttpServer
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import okhttp3.Headers.Companion.toHeaders
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.Sink
import okio.Timeout
import okio.buffer
import java.io.IOException
import java.net.InetSocketAddress
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

private fun tus(code: Int, body: String, headers: Map<String, String> = emptyMap(), sent: (Request) -> Unit = {}) = Tus(
    OkHttpClient.Builder().addInterceptor(
        Interceptor { chain ->
            sent(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("stub")
                .headers(headers.toHeaders())
                .body(body.toResponseBody("text/plain".toMediaType())).build()
        },
    ).build(),
    "http://stub",
)

class TusTest {
    @Test
    fun aSlowAnswerToAChunkIsNotGivenUpAsSoonAsTheOtherCalls() = runTest {
        val answer = CountDownLatch(1)
        val handlers = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = handlers
        server.createContext("/") { exchange ->
            answer.await()
            exchange.responseHeaders.add("Upload-Offset", "3")
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.start()
        try {
            val origin = "http://127.0.0.1:${server.address.port}"
            val tus = Tus(OkHttpClient.Builder().readTimeout(Duration.ofMillis(200)).build(), origin)
            val chunk = async(start = CoroutineStart.UNDISPATCHED) { tus.append("$origin/1", ByteString.EMPTY, 0, ByteArray(3)) }

            // Sent after the chunk, so once it is given up the chunk has waited longer than the other calls do.
            assertFailsWith<IOException> { tus.received("$origin/1", ByteString.EMPTY) }
            answer.countDown()

            assertEquals(Received.Part(3), chunk.await())
        } finally {
            answer.countDown()
            server.stop(0)
            handlers.shutdown()
        }
    }

    // Over HTTP/2 whatever one write hands the transport has to cross the link within one write timeout.
    @Test
    fun aChunkOnASlowUplinkIsWrittenInPiecesThatEachGetTheirOwnTimeout() = runTest {
        val writes = mutableListOf<Long>()
        val transport = object : Sink {
            override fun write(source: Buffer, byteCount: Long) {
                writes += byteCount
                source.skip(byteCount)
            }

            override fun flush() = Unit

            override fun timeout() = Timeout.NONE

            override fun close() = Unit
        }
        val tus = tus(204, "", mapOf("Upload-Offset" to "$MEDIA_CHUNK_BYTES")) { request -> transport.buffer().use { request.body!!.writeTo(it) } }

        tus.append("http://stub/1", ByteString.EMPTY, 0, ByteArray(MEDIA_CHUNK_BYTES))

        assertEquals(MEDIA_CHUNK_BYTES.toLong(), writes.sum())
        assertTrue(writes.max() <= 64 * 1024, "one write of ${writes.max()} bytes")
    }

    @Test
    fun aFullOffsetIsStoredOnlyWithTheMediaIdOfTheUpload() = runTest {
        val media = "0a0b".decodeHex()
        suspend fun answered(vararg headers: Pair<String, String>) =
            tus(204, "", mapOf("Upload-Offset" to "3") + headers).append("http://stub/1", media, 0, ByteArray(3))

        assertEquals(Received.Part(3), answered())
        assertEquals(Received.Part(3), answered("Media-Id" to "0c0d"))
        assertEquals(Received.Stored, answered("Media-Id" to "0a0b"))
        assertEquals(Received.Part(3), tus(200, "", mapOf("Upload-Offset" to "3")).received("http://stub/1", media))
    }

    @Test
    fun anUploadStillHeldByABrokenConnectionIsTriedAgain() = runTest {
        assertFailsWith<ClientError.Offline> { tus(423, "").received("http://stub/1", ByteString.EMPTY) }
    }

    @Test
    fun theQuotaCodesOfTheServerAreLimits() = runTest {
        listOf(
            "media_quota" to "media_quota: the account quota of 100 MiB is used\n",
            "media_upload_quota" to "media_upload_quota: the account has 4 unfinished uploads\n",
        ).forEach { (reason, body) ->
            val error = assertFailsWith<ClientError.Limit>(reason) { tus(429, body).create(1000, Kind.KIND_PHOTO, emptyList(), 1.hours, ByteString.EMPTY) }
            assertEquals(reason, error.reason)
        }
    }

    @Test
    fun anUnlinkedRefusalNamesTheLimitFromTheBody() = runTest {
        val error = assertFailsWith<ClientError.NotAllowed> {
            tus(403, "account_unlinked: join a room to unlock, limit media_upload\n").create(1000, Kind.KIND_PHOTO, emptyList(), 1.hours, ByteString.EMPTY)
        }
        assertEquals(ClientError.NotAllowed("account_unlinked", "media_upload"), error)
    }

    @Test
    fun aForbiddenBodyWithoutTheUnlinkedCodeStaysForbidden() = runTest {
        val error = assertFailsWith<ClientError.NotAllowed> {
            tus(403, "forbidden: nope\n").create(1000, Kind.KIND_PHOTO, emptyList(), 1.hours, ByteString.EMPTY)
        }
        assertEquals(ClientError.NotAllowed("forbidden"), error)
    }

    @Test
    fun aTooLargeObjectKeepsItsOwnCode() = runTest {
        val error = assertFailsWith<ClientError.Limit> {
            tus(413, "media_too_large: too big\n").create(1000, Kind.KIND_PHOTO, emptyList(), 1.hours, ByteString.EMPTY)
        }
        assertEquals("media_too_large", error.reason)
    }
}
