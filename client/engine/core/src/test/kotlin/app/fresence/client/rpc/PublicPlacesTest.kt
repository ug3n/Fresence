package app.fresence.client.rpc

import app.fresence.client.FakeHost
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private const val OUTSIDE = "127.0.0.2"

private fun address(literal: String): InetAddress = InetAddress.getByName(literal)

private val onlyOutside: (InetAddress) -> Boolean = { it != address(OUTSIDE) }

private val FakeHost.port get() = URI(url).port

private class OutsideHost(redirectTo: String? = null) : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress(OUTSIDE, 0), 0).apply {
        createContext("/") { exchange ->
            exchange.responseHeaders.add("Connection", "close")
            redirectTo?.let { exchange.responseHeaders.add("Location", it) }
            exchange.sendResponseHeaders(if (redirectTo == null) 200 else 302, -1)
            exchange.close()
        }
        start()
    }
    val port: Int get() = server.address.port

    override fun close() = server.stop(0)
}

private class Answers(vararg answers: List<String>) : Dns {
    private val left = ArrayDeque(answers.toList())

    override fun lookup(hostname: String): List<InetAddress> = left.removeFirst().map(::address)
}

private suspend fun OkHttpClient.status(url: String): Int = newCall(Request.Builder().url(url).build()).await().use { it.code }

class PublicPlacesTest {
    @Test
    fun anAddressInsideIsToldFromAPublicOne() {
        val inside = listOf(
            "0.0.0.0", "10.1.2.3", "100.64.0.1", "127.0.0.1", "127.8.8.8", "169.254.169.254", "172.16.0.1", "172.31.255.255",
            "192.168.1.1", "224.0.0.1", "255.255.255.255",
            "::", "::1", "fe80::1", "fc00::1", "fd12:3456::1", "fec0::1", "ff02::1", "::127.0.0.1",
            "64:ff9b::192.168.1.1", "64:ff9b:1::1", "2002:c0a8:101::1", "2001:0:4136:e378:8000:63bf:3fff:fdd2",
        )
        val outside = listOf(
            "1.1.1.1", "100.63.255.255", "100.128.0.1", "172.15.255.255", "172.32.0.1", "192.167.1.1", "198.18.0.5", "223.255.255.255",
            "2606:4700:4700::1111", "2a00:1450:4001:81b::200e", "64:ff9b::1.1.1.1",
        )

        assertEquals(emptyList(), inside.filterNot { leadsInside(address(it)) })
        assertEquals(emptyList(), outside.filter { leadsInside(address(it)) })
    }

    @Test
    fun anIpv4AddressMappedIntoIpv6IsReadAsIpv4() {
        fun mapped(ipv4: String) = Inet6Address.getByAddress(null, ByteArray(10) + byteArrayOf(-1, -1) + address(ipv4).address, 0)

        assertEquals(16, mapped("10.0.0.1").address.size)
        assertEquals(listOf(true, true, true, false), listOf("127.0.0.1", "10.0.0.1", "169.254.1.1", "1.1.1.1").map { leadsInside(mapped(it)) })
    }

    @Test
    fun everyAddressOfThisDeviceIsInside() {
        val own = NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }

        assertEquals(emptyList(), own.filterNot(::leadsInside))
    }

    @Test
    fun aTakenTileDoesNotAskThisDevice() = runTest {
        FakeHost().use { inside ->
            val text = BoundedText(OkHttpClient(), "test", maxBytes = 1024)
            for (host in listOf("127.0.0.1", "localhost", "[::1]", "[::ffff:127.0.0.1]", "2130706433")) {
                val url = "https://$host:${inside.port}/"
                assertFailsWith<PrivatePlaceRefused>(url) { text.fetch(url, taken = true) }
                assertFailsWith<PrivatePlaceRefused>(url) { text.fetchOfHost(checkNotNull(HttpsAddress.of(url)), emptyMap(), taken = true) }
            }
            assertEquals(emptyMap(), inside.requests.toMap())
        }
    }

    @Test
    fun aRedirectInsideIsNotFollowed() = runTest {
        FakeHost().use { inside ->
            OutsideHost(redirectTo = "${inside.url}/router").use { outside ->
                assertFailsWith<PrivatePlaceRefused> { publicPlacesOnly(OkHttpClient(), onlyOutside).status("http://$OUTSIDE:${outside.port}/") }
            }
            assertEquals(emptyMap(), inside.requests.toMap())
        }
    }

    @Test
    fun aNameThatMovesInsideAfterItsFirstAnswerIsRefused() = runTest {
        OutsideHost().use { outside ->
            val http = publicPlacesOnly(OkHttpClient.Builder().dns(Answers(listOf(OUTSIDE), listOf("127.0.0.1"))).build(), onlyOutside)
            val url = "http://rebinds.example:${outside.port}/"

            assertEquals(200, http.status(url))
            assertFailsWith<PrivatePlaceRefused> { http.status(url) }
        }
    }

    @Test
    fun aNameWithAnAddressInsideIsAskedAtItsPublicOneOnly() = runTest {
        OutsideHost().use { outside ->
            val checked = mutableListOf<InetAddress>()
            val http = publicPlacesOnly(OkHttpClient.Builder().dns(Answers(listOf("127.0.0.1", OUTSIDE))).build()) {
                synchronized(checked) { checked += it }
                onlyOutside(it)
            }

            assertEquals(200, http.status("http://both.example:${outside.port}/"))
            assertEquals(setOf(address("127.0.0.1"), address(OUTSIDE)), synchronized(checked) { checked.toSet() })
        }
    }

    @Test
    fun neitherAProxyNorAConnectionOfAnotherClientLeadsInside() = runTest {
        FakeHost().use { inside ->
            inside.serve("/x", "")
            val url = "${inside.url}/x"
            val open = OkHttpClient()
            assertEquals(200, open.status(url))
            val proxied = OkHttpClient.Builder().proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", inside.port))).build()

            for (http in listOf(open, proxied)) {
                assertFailsWith<PrivatePlaceRefused> { publicPlacesOnly(http, ::leadsInside).status(url) }
            }
            assertEquals(1, inside.requests["/x"])
        }
    }
}
