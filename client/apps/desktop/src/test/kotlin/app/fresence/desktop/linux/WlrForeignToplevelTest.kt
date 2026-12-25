package app.fresence.desktop.linux

import app.fresence.desktop.ForegroundWindow
import app.fresence.desktop.WindowSource
import app.fresence.desktop.tempDir
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val MANAGER_INTERFACE = "zwlr_foreign_toplevel_manager_v1"
private const val EDITOR = -0x1000000
private const val BROWSER = EDITOR + 1
private const val ACTIVATED = 2
private const val BARRIER = BROWSER + 1

private val Editor = ForegroundWindow("~/notes", appName("kitty"), windowClass = "kitty")
private val Browser = ForegroundWindow("Docs", appName("firefox"), windowClass = "firefox")

private class Request(val target: Int, val opcode: Int)

private class FakeClient(private val channel: SocketChannel) {
    private var registry = 0
    private var manager = 0
    private var callback = 0

    fun listGlobals(vararg interfaces: String) {
        registry = read().let { (_, arguments) -> arguments.int }
        callback = read().let { (_, arguments) -> arguments.int }
        interfaces.forEachIndexed { name, value -> event(registry, 0, ints(name + 1) + string(value) + ints(1)) }
        event(callback, 0, ints(0))
    }

    fun awaitBind() {
        val (_, arguments) = read()
        arguments.position(arguments.limit() - Int.SIZE_BYTES)
        manager = arguments.int
        callback = read().let { (_, sync) -> sync.int }
    }

    fun finishList() = event(callback, 0, ints(0))

    fun window(handle: Int, title: String, appId: String, active: Boolean = false) {
        event(manager, 0, ints(handle))
        title(handle, title)
        event(handle, 1, string(appId))
        activated(handle, active)
    }

    fun title(handle: Int, title: String) = event(handle, 0, string(title))

    fun activated(handle: Int, active: Boolean) {
        event(handle, 4, if (active) ints(Int.SIZE_BYTES, ACTIVATED) else ints(0))
        done(handle)
    }

    fun done(handle: Int) = event(handle, 5)

    fun closed(handle: Int) = event(handle, 6)

    fun finishManager() = event(manager, 1)

    fun protocolError() = event(1, 0, ints(manager, 0) + string("invalid request"))

    fun nextRequest(): Request = read().first

    // The client answers a closed window with a request, so by then it has applied every event sent before it.
    fun settle() {
        event(manager, 0, ints(BARRIER))
        closed(BARRIER)
        check(nextRequest().target == BARRIER)
    }

    fun sawTheEnd(): Boolean = channel.read(ByteBuffer.allocate(1)) == -1

    fun hangUp() = channel.close()

    private fun event(sender: Int, opcode: Int, arguments: ByteArray = ByteArray(0)) {
        val size = 2 * Int.SIZE_BYTES + arguments.size
        val message = ByteBuffer.wrap(ints(sender, (size shl 16) or opcode) + arguments)
        while (message.hasRemaining()) channel.write(message)
    }

    private fun read(): Pair<Request, ByteBuffer> {
        val header = exactly(2 * Int.SIZE_BYTES)
        val target = header.int
        val sizeAndOpcode = header.int
        return Request(target, sizeAndOpcode and 0xffff) to exactly((sizeAndOpcode ushr 16) - 2 * Int.SIZE_BYTES)
    }

    private fun exactly(size: Int): ByteBuffer {
        val buffer = ByteBuffer.allocate(size).order(ByteOrder.nativeOrder())
        while (buffer.hasRemaining()) check(channel.read(buffer) >= 0) { "the client hung up" }
        return buffer.flip()
    }

    private fun ints(vararg values: Int): ByteArray =
        ByteBuffer.allocate(values.size * Int.SIZE_BYTES).order(ByteOrder.nativeOrder()).apply { values.forEach { putInt(it) } }.array()

    private fun string(value: String): ByteArray {
        val bytes = value.toByteArray()
        return ints(bytes.size + 1) + bytes.copyOf((bytes.size + Int.SIZE_BYTES) / Int.SIZE_BYTES * Int.SIZE_BYTES)
    }
}

private class Connected(val client: FakeClient, val source: WindowSource, val scope: CoroutineScope) {
    suspend fun awaitFailure() = withTimeout(5.seconds) {
        while (true) {
            source.window()
            yield()
        }
    }
}

private fun connected(block: suspend Connected.() -> Unit) {
    val runtimeDir = tempDir("wlr")
    val env = mapOf("WAYLAND_DISPLAY" to "wayland-7", "XDG_RUNTIME_DIR" to runtimeDir.toString())
    ServerSocketChannel.open(StandardProtocolFamily.UNIX).use { server ->
        server.bind(UnixDomainSocketAddress.of(runtimeDir.resolve("wayland-7")))
        val scope = CoroutineScope(Job())
        try {
            val source = WlrForeignToplevel(env::get).windows.open(scope)
            server.accept().use { channel -> runBlocking { Connected(FakeClient(channel), source, scope).block() } }
        } finally {
            scope.cancel()
        }
    }
}

private fun listing(block: suspend Connected.() -> Unit) = connected {
    client.listGlobals("wl_seat", MANAGER_INTERFACE)
    client.awaitBind()
    block()
}

class WlrForeignToplevelTest {
    @Test
    fun theFocusedWindowFollowsTheActivatedState() = listing {
        client.window(EDITOR, "~/notes", "kitty", active = true)
        client.window(BROWSER, "Docs", "firefox")
        client.finishList()
        assertEquals(Editor, source.window())

        client.activated(EDITOR, false)
        client.activated(BROWSER, true)
        client.settle()
        assertEquals(Browser, source.window())

        client.activated(BROWSER, false)
        client.settle()
        assertNull(source.window())
    }

    @Test
    fun noDataUntilTheOpenWindowsAreListed() = listing {
        client.window(EDITOR, "~/notes", "kitty", active = true)
        assertNull(withTimeoutOrNull(200.milliseconds) { Result.success(source.window()) })

        client.finishList()
        assertEquals(Editor, source.window())
    }

    @Test
    fun aChangeCountsOnceTheCompositorSaysDone() = listing {
        client.window(EDITOR, "~/notes", "kitty", active = true)
        client.window(BROWSER, "Docs", "firefox")
        client.finishList()
        assertEquals(Editor, source.window())

        client.title(EDITOR, "~/draft")
        client.closed(BROWSER)
        assertEquals(BROWSER, client.nextRequest().target)
        assertEquals(Editor, source.window())

        client.done(EDITOR)
        client.settle()
        assertEquals(Editor.copy(title = "~/draft"), source.window())
    }

    @Test
    fun closingTheFocusedWindowLeavesNothingFocusedAndReleasesItsHandle() = listing {
        client.window(EDITOR, "~/notes", "kitty", active = true)
        client.finishList()
        assertEquals(Editor, source.window())

        client.closed(EDITOR)
        val request = client.nextRequest()
        assertEquals(EDITOR to 7, request.target to request.opcode)
        assertNull(source.window())
    }

    @Test
    fun aCompositorWithoutTheProtocolSaysItOffersNoWindows() = connected {
        client.listGlobals("wl_seat", "wl_shm")
        assertFailsWith<WindowsNotOffered> { withTimeout(5.seconds) { source.window() } }
    }

    @Test
    fun aBrokenConnectionFailsTheRead() {
        listOf<FakeClient.() -> Unit>(FakeClient::hangUp, FakeClient::finishManager, FakeClient::protocolError).forEach { breakIt ->
            listing {
                client.window(EDITOR, "~/notes", "kitty", active = true)
                client.finishList()
                assertEquals(Editor, source.window())

                client.breakIt()
                assertFailsWith<IOException> { awaitFailure() }
            }
        }
    }

    @Test
    fun cancellingTheScopeClosesTheConnection() = listing {
        client.finishList()
        assertNull(source.window())

        scope.cancel()
        assertEquals(true, withTimeout(5.seconds) { runInterruptible { client.sawTheEnd() } })
    }
}
