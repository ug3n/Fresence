package app.fresence.client.rpc

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class Listener : AutoCloseable {
    private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
    val asked = CopyOnWriteArrayList<String>()
    val port: Int get() = server.localPort

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                runCatching { server.accept().use { asked += it.getInputStream().bufferedReader().readLine().orEmpty() } }
            }
        }
    }

    override fun close() = server.close()
}

private fun movedToAnotherHost(asked: MutableList<String>) = OkHttpClient.Builder().addInterceptor { chain ->
    asked += chain.request().url.toString()
    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_2).code(302).message("moved")
        .header("Location", "https://other.example/take").body("".toResponseBody()).build()
}.build()

class BoundedTextTest {
    @Test
    fun anAddressWithoutTlsIsRefusedBeforeAnyRequestLeaves() = runTest {
        val asked = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain -> error("asked ${chain.request().url}".also(asked::add)) }.build()

        for (taken in listOf(false, true)) {
            val failure = assertFailsWith<BoundedTextFailure> {
                BoundedText(http, "test", maxBytes = 1024).fetch("http://192.168.1.1/status", taken)
            }

            assertEquals("only https:// is allowed", failure.message)
        }
        assertTrue(asked.isEmpty(), "$asked")
    }

    @Test
    fun anOwnTileReachesAPrivateAddress() = runTest {
        Listener().use { home ->
            val text = BoundedText(OkHttpClient(), "test", maxBytes = 1024)
            val url = "https://127.0.0.1:${home.port}/"

            for (ask in listOf(suspend { text.fetch(url, taken = false) }, suspend { text.fetchOfHost(HttpsAddress.of(url)!!, emptyMap(), false) })) {
                val before = home.asked.size
                val failure = assertFailsWith<IOException> { ask() }

                assertFalse(failure is PrivatePlaceRefused)
                assertTrue(home.asked.size > before)
            }
        }
    }

    @Test
    fun onlyAnOwnTileGoesThroughTheProxy() = runTest {
        Listener().use { proxy ->
            val http = OkHttpClient.Builder().proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxy.port))).build()
            val text = BoundedText(http, "test", maxBytes = 1024)

            assertFailsWith<IOException> { text.fetch("https://nas.invalid/", taken = true) }
            assertEquals(emptyList(), proxy.asked.toList())
            assertFailsWith<IOException> { text.fetch("https://nas.invalid/", taken = false) }
            assertEquals("CONNECT nas.invalid:443 HTTP/1.1", proxy.asked.first())
        }
    }

    @Test
    fun aTakenTileIsNotRedirectedToAnotherHost() = runTest {
        val asked = mutableListOf<String>()
        val text = BoundedText(movedToAnotherHost(asked), "test", maxBytes = 1024)

        val failure = assertFailsWith<BoundedTextFailure> { text.fetch("https://one.example/", taken = true) }

        assertEquals("the address redirects to another host", failure.message)
        assertEquals(listOf("https://one.example/"), asked)
    }
}
