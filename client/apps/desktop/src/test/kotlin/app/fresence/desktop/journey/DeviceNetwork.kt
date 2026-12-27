package app.fresence.desktop.journey

import app.fresence.client.Relay
import app.fresence.client.delivery.Network
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import kotlin.concurrent.thread

internal class DeviceNetwork : AutoCloseable {
    private val tunnels = ConnectProxy()
    private val relay = Relay().also { it.target = tunnels.port }
    private val state = MutableStateFlow(Network(available = true, metered = false))
    val signal: Flow<Network> = state

    // OkHttp takes the default selector when a client is built and keeps it, so only the clients built here use the proxy.
    fun <T> carries(build: () -> T): T {
        val before = ProxySelector.getDefault()
        ProxySelector.setDefault(Through(InetSocketAddress(InetAddress.getLoopbackAddress(), relay.port)))
        return try {
            build()
        } finally {
            ProxySelector.setDefault(before)
        }
    }

    fun cut() {
        check(tunnels.used) { "nothing went through this network, so cutting it cuts nothing" }
        relay.block(true)
        state.value = Network(available = false, metered = false)
    }

    fun restore() {
        relay.block(false)
        state.value = Network(available = true, metered = false)
    }

    override fun close() {
        relay.close()
        tunnels.close()
    }
}

private class Through(private val proxy: SocketAddress) : ProxySelector() {
    override fun select(uri: URI) = listOf(Proxy(Proxy.Type.HTTP, proxy))

    override fun connectFailed(uri: URI, address: SocketAddress, failure: IOException) = Unit
}

private class ConnectProxy : AutoCloseable {
    private val listener = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
    val port: Int = listener.localPort

    @Volatile
    var used = false
        private set

    init {
        thread(isDaemon = true, name = "journey-proxy") {
            while (true) {
                val client = runCatching { listener.accept() }.getOrNull() ?: return@thread
                thread(isDaemon = true, name = "journey-tunnel") { runCatching { client.use(::tunnel) } }
            }
        }
    }

    private fun tunnel(client: Socket) {
        val target = URI("tcp://" + client.getInputStream().readHead().substringAfter("CONNECT ").substringBefore(' '))
        Socket(target.host, target.port).use { server ->
            used = true
            client.getOutputStream().write("HTTP/1.1 200 OK\r\n\r\n".toByteArray())
            thread(isDaemon = true, name = "journey-tunnel-back") {
                runCatching { server.getInputStream().copyTo(client.getOutputStream()) }
                runCatching { client.close() }
            }
            client.getInputStream().copyTo(server.getOutputStream())
        }
    }

    override fun close() = listener.close()
}

private fun InputStream.readHead(): String = buildString {
    while (!endsWith("\r\n\r\n")) append(read().also { check(it >= 0) { "proxy request ended early" } }.toChar())
}
