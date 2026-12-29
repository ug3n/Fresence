package app.fresence.desktop.journey

import app.fresence.client.Relay
import app.fresence.client.delivery.Network
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import okio.Buffer
import okio.BufferedSink
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.Throttler
import okio.sink
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.text.Charsets.ISO_8859_1

private const val SLOW_BYTES_PER_SECOND = 16_384L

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

    fun stallsAfter(bytes: Int) = tunnels.stall.set(Stall(bytes))

    val stalled: Boolean get() = tunnels.stall.get()?.reached == true

    fun flows() {
        tunnels.stall.getAndSet(null)?.lift()
    }

    val waitsToCut: Boolean get() = tunnels.trap.get() != null

    // The device writes the request and the server never gets it, as when the network goes in the middle of a call.
    fun cutWhenItSends(path: String) = tunnels.trap.set(Trap(onTheWire(path), ::cut))

    fun slow() {
        tunnels.throttler.bytesPerSecond(SLOW_BYTES_PER_SECOND)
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

private class Trap(val bytes: String, val spring: () -> Unit)

private class Stall(bytes: Int) {
    private val left = AtomicInteger(bytes)
    private val lifted = CountDownLatch(1)
    val reached: Boolean get() = left.get() < 0

    fun holds(size: Int) {
        if (left.addAndGet(-size) < 0) lifted.await()
    }

    fun lift() = lifted.countDown()
}

// HPACK sends a path Huffman coded, and OkHttp keeps its coder internal.
private fun onTheWire(path: String): String {
    val huffman = Class.forName("okhttp3.internal.http2.Huffman")
    val coded = Buffer()
    huffman.getMethod("encode", ByteString::class.java, BufferedSink::class.java)
        .invoke(huffman.getField("INSTANCE").get(null), path.encodeUtf8(), coded)
    return coded.readByteString().string(ISO_8859_1)
}

private class ConnectProxy : AutoCloseable {
    val trap = AtomicReference<Trap?>()
    val throttler = Throttler()
    private val listener = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
    val port: Int = listener.localPort

    @Volatile
    var used = false
        private set

    val stall = AtomicReference<Stall?>()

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
                runCatching { answer(server.getInputStream(), client.getOutputStream()) }
                runCatching { client.close() }
            }
            forward(client.getInputStream(), server.getOutputStream())
        }
    }

    private fun forward(from: InputStream, to: OutputStream) {
        val chunk = ByteArray(DEFAULT_BUFFER_SIZE)
        val slowed = throttler.sink(to.sink())
        var recent = ""
        while (true) {
            val size = from.read(chunk)
            if (size < 0) return
            val armed = trap.get()
            if (armed != null) {
                recent = recent.takeLast(armed.bytes.length - 1) + String(chunk, 0, size, ISO_8859_1)
                if (armed.bytes in recent && trap.compareAndSet(armed, null)) return armed.spring()
            }
            stall.get()?.holds(size)
            slowed.write(Buffer().write(chunk, 0, size), size.toLong())
            slowed.flush()
        }
    }

    private fun answer(from: InputStream, to: OutputStream) {
        val chunk = ByteArray(DEFAULT_BUFFER_SIZE)
        val slowed = throttler.sink(to.sink())
        while (true) {
            val size = from.read(chunk)
            if (size < 0) return
            slowed.write(Buffer().write(chunk, 0, size), size.toLong())
            slowed.flush()
        }
    }

    override fun close() = listener.close()
}

private fun InputStream.readHead(): String = buildString {
    while (!endsWith("\r\n\r\n")) append(read().also { check(it >= 0) { "proxy request ended early" } }.toChar())
}
