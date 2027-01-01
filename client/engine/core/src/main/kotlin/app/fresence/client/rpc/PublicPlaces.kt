package app.fresence.client.rpc

import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

private const val IDLE_CONNECTIONS = 2
private const val IDLE_SECONDS = 10L
private const val IPV4_BYTES = 4
private const val MAPPED_ZEROS = 10

internal class PrivatePlaceRefused : IOException("the address leads to a private network or to this device")

// A proxy would resolve the name itself, and a shared pool may hold a connection nobody checked.
internal fun publicPlacesOnly(http: OkHttpClient, refuses: (InetAddress) -> Boolean): OkHttpClient = http.newBuilder()
    .proxy(Proxy.NO_PROXY)
    .socketFactory(CheckedSockets(refuses))
    .connectionPool(ConnectionPool(IDLE_CONNECTIONS, IDLE_SECONDS, TimeUnit.SECONDS))
    .build()

internal fun leadsInside(address: InetAddress): Boolean = isInside(address.address) || NetworkInterface.getByInetAddress(address) != null

private class CheckedSockets(private val refuses: (InetAddress) -> Boolean) : SocketFactory() {
    override fun createSocket(): Socket = object : Socket() {
        override fun connect(endpoint: SocketAddress?, timeout: Int) {
            val address = (endpoint as? InetSocketAddress)?.address
            if (address == null || refuses(address)) throw PrivatePlaceRefused()
            super.connect(endpoint, timeout)
        }
    }

    override fun createSocket(host: String, port: Int): Socket = unsupported()

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket = unsupported()

    override fun createSocket(host: InetAddress, port: Int): Socket = unsupported()

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket = unsupported()

    private fun unsupported(): Nothing = throw UnsupportedOperationException("only an unconnected socket is checked")
}

private class Block(text: String) {
    private val start = InetAddress.getByName(text.substringBefore('/')).address
    private val bits = text.substringAfter('/').toInt()

    operator fun contains(address: ByteArray): Boolean = address.size == start.size && (0 until bits).all { address.bit(it) == start.bit(it) }

    private fun ByteArray.bit(at: Int): Int = this[at / Byte.SIZE_BITS].toInt() shr (Byte.SIZE_BITS - 1 - at % Byte.SIZE_BITS) and 1
}

// Without 198.18.0.0/15, reserved for benchmarks: a VPN app with "fake IP" DNS answers every name from it.
private val insideIpv4 = listOf(
    "0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8", "169.254.0.0/16", "172.16.0.0/12", "192.0.0.0/24", "192.168.0.0/16",
    "224.0.0.0/4", "240.0.0.0/4",
).map(::Block)

private val globalIpv6 = Block("2000::/3")

// Teredo and 6to4 carry an IPv4 address of their own.
private val insideIpv6 = listOf("2001::/23", "2002::/16").map(::Block)

private val nat64 = Block("64:ff9b::/96")

private fun isInside(address: ByteArray): Boolean = when {
    address.size == IPV4_BYTES -> insideIpv4.any { address in it }
    address.isMappedIpv4() || address in nat64 -> isInside(address.copyOfRange(address.size - IPV4_BYTES, address.size))
    else -> address !in globalIpv6 || insideIpv6.any { address in it }
}

private fun ByteArray.isMappedIpv4(): Boolean =
    (0 until MAPPED_ZEROS).all { this[it] == 0.toByte() } && (MAPPED_ZEROS until size - IPV4_BYTES).all { this[it] == 0xff.toByte() }
