package app.fresence.desktop.linux

import app.fresence.client.readVectors
import app.fresence.desktop.ForegroundWindow
import app.fresence.desktop.tempDir
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.ServerSocketChannel
import java.nio.file.Files
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@Serializable
private class WindowVector(val name: String, val reply: String, val title: String, val app: String)

class HyprlandWindowTest {
    @Test
    fun `reading an activewindow reply matches Go`() {
        val differing = readVectors<List<WindowVector>>("collect_window").filter { v ->
            val window = parseActiveWindow(v.reply)
            window.copy(windowClass = "") != ForegroundWindow(v.title, v.app)
        }
        assertEquals(emptyList(), differing.map { it.name }, "vectors where the Kotlin port disagrees with Go")
    }

    @Test
    fun `a reply that is not an object is a failure`() {
        assertFailsWith<IllegalArgumentException> { parseActiveWindow("[]") }
        assertFailsWith<SerializationException> { parseActiveWindow("") }
    }

    @Test
    fun `the request socket is asked for the active window as json and nothing else`() {
        val dir = tempDir("hypr")
        val socket = dir.resolve(".socket.sock")
        val asked = StringBuilder()
        ServerSocketChannel.open(StandardProtocolFamily.UNIX).use { server ->
            server.bind(UnixDomainSocketAddress.of(socket))
            val serving = thread {
                server.accept().use { client ->
                    val buffer = ByteBuffer.allocate(256)
                    client.read(buffer)
                    asked.append(String(buffer.array(), 0, buffer.position()))
                    client.write(ByteBuffer.wrap("""{"class": "kitty", "title": "~"}""".toByteArray()))
                }
            }

            val window = parseActiveWindow(Hyprland.activeWindow(socket))
            serving.join()

            assertEquals("j/activewindow", asked.toString())
            assertEquals(ForegroundWindow("~", "Kitty", windowClass = "kitty"), window)
        }
        Files.deleteIfExists(socket)
        Files.deleteIfExists(dir)
    }
}
