package app.fresence.client.delivery

import app.fresence.client.AWAIT_CEILING
import app.fresence.client.NextHarness
import app.fresence.client.TestPace
import app.fresence.client.awaitPasses
import app.fresence.client.scenario
import app.fresence.model.ClientError
import com.squareup.wire.GrpcCall
import fresence.identity.v1.SessionServiceClient
import fresence.rooms.v1.CreateGroupRequest
import fresence.rooms.v1.CreateGroupResponse
import fresence.rooms.v1.RoomServiceClient
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.junit.ClassRule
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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

private val SHORT_READ_TIMEOUT = 1.seconds
private val NETWORK_MOVE = 10.seconds
private val LEFT_CALLS_CUT = 20.seconds
private val SHORT_IDLE_WINDOW = SHORT_READ_TIMEOUT + 200.milliseconds

// An HTTP CONNECT proxy in front of the harness server, like the relay of tools/run/desktop or a proxy set on a phone's Wi-Fi.
private class ConnectProxy(private val target: Int) : AutoCloseable {
    private val listener = ServerSocket(0, BACKLOG, InetAddress.getLoopbackAddress())
    val tunnels = AtomicInteger()
    private val network = AtomicInteger()
    val address: SocketAddress = InetSocketAddress(InetAddress.getLoopbackAddress(), listener.localPort)

    init {
        thread(isDaemon = true, name = "connect-proxy") {
            while (!listener.isClosed) {
                val client = try {
                    listener.accept()
                } catch (_: IOException) {
                    return@thread
                }
                thread(isDaemon = true, name = "connect-proxy-tunnel") { tunnel(client) }
            }
        }
    }

    private fun tunnel(client: Socket) {
        val input = client.getInputStream()
        val header = StringBuilder()
        while (!header.endsWith("\r\n\r\n")) {
            val b = input.read()
            if (b < 0) return client.close()
            header.append(b.toChar())
        }
        tunnels.incrementAndGet()
        val born = network.get()
        val upstream = Socket(InetAddress.getLoopbackAddress(), target)
        client.getOutputStream().apply {
            write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray())
            flush()
        }
        thread(isDaemon = true) { pipe(born, upstream.getInputStream(), client.getOutputStream(), client, upstream) }
        pipe(born, input, upstream.getOutputStream(), client, upstream)
    }

    private fun pipe(born: Int, from: InputStream, to: OutputStream, vararg sockets: Socket) {
        try {
            from.copyTo(to.whileOn(born))
        } catch (_: IOException) {
            Unit
        } finally {
            sockets.forEach { runCatching { it.close() } }
        }
    }

    private fun OutputStream.whileOn(born: Int) = object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()))

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (network.get() != born) return
            this@whileOn.write(b, off, len)
            this@whileOn.flush()
        }
    }

    // The tunnels of the old network stay open and carry nothing, as after a phone left its Wi-Fi.
    fun leaveNetwork() {
        network.incrementAndGet()
    }

    override fun close() = listener.close()

    companion object {
        private const val BACKLOG = 50
    }
}

class ProxiedStreamScenarioTest {
    private val before = ProxySelector.getDefault()
    private lateinit var proxy: ConnectProxy

    @BeforeTest
    fun routeThroughProxy() {
        proxy = ConnectProxy(URI(harness.url).port)
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> = listOf(Proxy(Proxy.Type.HTTP, proxy.address))

            override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) = Unit
        })
    }

    @AfterTest
    fun restoreProxy() {
        ProxySelector.setDefault(before)
        proxy.close()
    }

    @Test
    fun theFirstStreamThroughAnHttpProxyOutlivesTheBaseReadTimeout() = scenario {
        val ann = harness.device("Ann", readTimeout = SHORT_READ_TIMEOUT.toJavaDuration()).also { it.createAccount("Ann") }
        withTimeout(AWAIT_CEILING) { ann.delivery.state.first { it.link is StreamLink.Online } }

        val dropped = withTimeoutOrNull(SHORT_IDLE_WINDOW) { ann.delivery.state.first { it.link !is StreamLink.Online } }

        assertNull(dropped, "the stream left Online")
        assertEquals(emptyList(), ann.log.events.filter { it == "info:delivery_stream_ended" })
        assertEquals(1, proxy.tunnels.get(), "one tunnel carries the calls and the stream")
    }

    @Test
    fun theStreamOutlivesTheMediaReadTimeoutWhenAMediaCallOpenedTheTunnelFirst() = scenario {
        val ann = harness.device("Ann", start = false, wrapMediaHttp = { media ->
            val short = media.newBuilder().readTimeout(SHORT_READ_TIMEOUT.toJavaDuration()).build()
            short.newCall(Request.Builder().url(harness.url).build()).execute().close()
            short
        })
        assertEquals(1, proxy.tunnels.get(), "the media call opened the tunnel")
        ann.core.start()
        ann.createAccount("Ann")
        withTimeout(AWAIT_CEILING) { ann.delivery.state.first { it.link is StreamLink.Online } }

        val dropped = withTimeoutOrNull(SHORT_IDLE_WINDOW) { ann.delivery.state.first { it.link !is StreamLink.Online } }

        assertNull(dropped, "the stream left Online")
        assertEquals(emptyList(), ann.log.events.filter { it == "info:delivery_stream_ended" })
    }

    @Test
    fun theStreamAndTheCallsLeaveADeadConnectionAsSoonAsTheNetworkChanges() = scenario {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        ann.core.setNetwork(Network(available = true, metered = false, handle = 1))
        withTimeout(AWAIT_CEILING) { ann.delivery.state.first { it.link is StreamLink.Online } }

        proxy.leaveNetwork()
        ann.core.setNetwork(Network(available = true, metered = true, handle = 2))

        withTimeout(NETWORK_MOVE) {
            ann.delivery.state.first { it.link !is StreamLink.Online }
            ann.delivery.state.first { it.link is StreamLink.Online }
            ann.core.createRoom("Dinner")
        }
    }

    @Test
    fun aSignInCaughtByANetworkChangeDoesNotHoldTheStreamAndTheCalls() = scenario {
        val challenges = AtomicInteger()
        val ann = harness.device("Ann", wrapSessionService = { real ->
            object : SessionServiceClient by real {
                override fun Challenge() = real.Challenge().also { challenges.incrementAndGet() }
            }
        }).also { it.createAccount("Ann") }
        ann.core.setNetwork(Network(available = true, metered = false, handle = 1))
        withTimeout(AWAIT_CEILING) { ann.delivery.state.first { it.link is StreamLink.Online } }

        proxy.leaveNetwork()
        val before = challenges.get()
        val renewal = launch { ann.core.session.signInAgain() }
        ann.awaitPasses(pass = {}, probe = { challenges.get() }, done = { it > before })
        ann.core.setNetwork(Network(available = true, metered = true, handle = 2))

        withTimeout(NETWORK_MOVE) {
            ann.delivery.state.first { it.link !is StreamLink.Online }
            ann.delivery.state.first { it.link is StreamLink.Online }
            ann.core.createRoom("Dinner")
        }
        renewal.join()
    }

    @Test
    fun aCallCaughtByANetworkChangeDoesNotHoldTheNextOne() = scenario {
        val begun = MutableStateFlow(0)
        val ann = harness.device("Ann", wrapRoomService = { real ->
            object : RoomServiceClient by real {
                override fun CreateGroup(): GrpcCall<CreateGroupRequest, CreateGroupResponse> {
                    val call = real.CreateGroup()
                    return object : GrpcCall<CreateGroupRequest, CreateGroupResponse> by call {
                        override suspend fun execute(request: CreateGroupRequest) = coroutineScope {
                            val answer = async(start = CoroutineStart.UNDISPATCHED) { call.execute(request) }
                            begun.update { it + 1 }
                            answer.await()
                        }
                    }
                }
            }
        }).also { it.createAccount("Ann") }
        ann.core.setNetwork(Network(available = true, metered = false, handle = 1))
        withTimeout(AWAIT_CEILING) { ann.delivery.state.first { it.link is StreamLink.Online } }

        proxy.leaveNetwork()
        val before = begun.value
        val caught = async { runCatching { ann.core.createRoom("Lunch") } }
        begun.first { it > before }
        ann.core.setNetwork(Network(available = true, metered = true, handle = 2))

        withTimeout(LEFT_CALLS_CUT) { ann.core.createRoom("Dinner") }
        assertEquals(ClientError.Offline, caught.await().exceptionOrNull())
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace())
    }
}
