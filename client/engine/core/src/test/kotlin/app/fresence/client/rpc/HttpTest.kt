package app.fresence.client.rpc

import app.fresence.client.FakeHost
import app.fresence.client.TestClock
import app.fresence.client.TestEpoch
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class HttpTest {
    @Test
    fun theTokenGoesToTheOriginOnlyAndTheClientHeaderToEveryHost() = runTest {
        FakeHost().use { own ->
            FakeHost().use { other ->
                own.serve("/x", "")
                other.serve("/x", "")
                val tokens = TokenCache(TestClock(testScheduler)).apply { set("secret", TestEpoch + 1.hours) }
                val client = buildHttp(own.url, "desktop-linux/0.1.0", tokens).newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build()

                client.newCall(Request.Builder().url("${own.url}/x").build()).await().close()
                client.newCall(Request.Builder().url("${other.url}/x").build()).await().close()

                assertEquals("Bearer secret", own.authorizations["/x"])
                assertNull(other.authorizations["/x"])
                assertEquals("desktop-linux/0.1.0", other.clientHeaders["/x"])
            }
        }
    }

    @Test
    fun shuttingAClientDownFromTheMainThreadClosesItsSocketsElsewhere() = runTest {
        val closedOn = CopyOnWriteArrayList<Thread>()
        val sockets = object : SocketFactory() {
            override fun createSocket(): Socket = object : Socket() {
                override fun close() {
                    closedOn += Thread.currentThread()
                    super.close()
                }
            }

            override fun createSocket(host: String, port: Int): Socket = error("unused")
            override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket = error("unused")
            override fun createSocket(host: InetAddress, port: Int): Socket = error("unused")
            override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket = error("unused")
        }
        FakeHost().use { host ->
            host.serve("/x", "")
            val client = OkHttpClient.Builder().socketFactory(sockets).build()
            val clients = arrayOf(client, mediaHttp(client))
            clients.forEach { c -> c.newCall(Request.Builder().url("${host.url}/x").build()).await().use { it.body.string() } }

            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { main ->
                withContext(main) {
                    val caller = Thread.currentThread()
                    launch {
                        cancel()
                        shutDown(Dispatchers.IO, *clients)
                    }.join()

                    assertEquals(clients.size, closedOn.size)
                    assertTrue(caller !in closedOn)
                }
            }
        }
    }

    @Test
    fun onlyAUnaryCallAnsweredWithHttp200CountsAsAnswered() = runTest(timeout = 1.minutes) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            listOf(200, 502).forEach { status ->
                createContext("/$status") { exchange ->
                    exchange.sendResponseHeaders(status, -1)
                    exchange.close()
                }
            }
            createContext("/drop") { it.close() }
            start()
        }
        try {
            val url = "http://127.0.0.1:${server.address.port}"
            val http = buildHttp(url, "desktop-linux/0.1.0", TokenCache(TestClock(testScheduler))).newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build()
            var answered = 0
            val unary = unaryHttp(http) { answered++ }
            fun get(client: OkHttpClient, path: String) = client.newCall(Request.Builder().url("$url/$path").build()).execute().close()

            get(unary, "200")
            assertEquals(1, answered)

            assertFailsWith<IOException> { get(unary, "502") }
            assertFailsWith<IOException> { get(unary, "drop") }
            get(http, "200")
            assertEquals(1, answered)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun aUnaryCallIsCutAfterThirtySecondsAndHasNoReadTimeout() {
        val unary = unaryHttp(OkHttpClient())

        assertEquals(30_000, unary.callTimeoutMillis)
        assertEquals(0, unary.readTimeoutMillis)
    }

    @Test
    fun aReplyThatTricklesInSlowerThanTheReadTimeoutIsCutByTheCallTimeout() = runTest(timeout = 1.minutes) {
        val done = CountDownLatch(1)
        val trickle = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/slow") { exchange ->
                try {
                    exchange.sendResponseHeaders(200, 90)
                    repeat(90) {
                        exchange.responseBody.write('x'.code)
                        exchange.responseBody.flush()
                        if (done.await(1, TimeUnit.SECONDS)) return@repeat
                    }
                } catch (_: IOException) {
                } finally {
                    exchange.close()
                }
            }
            start()
        }
        try {
            val url = "http://127.0.0.1:${trickle.address.port}"
            val http = buildHttp(url, "desktop-linux/0.1.0", TokenCache(TestClock(testScheduler))).newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build()
            val started = TimeSource.Monotonic.markNow()

            val cut = unaryHttp(http).newBuilder().callTimeout(2, TimeUnit.SECONDS).build()

            assertFailsWith<IOException> { cut.newCall(Request.Builder().url("$url/slow").build()).execute().use { it.body.bytes() } }
            assertTrue(started.elapsedNow() < 10.seconds, "cut after ${started.elapsedNow()}")
        } finally {
            done.countDown()
            trickle.stop(0)
        }
    }
}
