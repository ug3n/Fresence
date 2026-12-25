package app.fresence.desktop

import app.fresence.desktop.os.HostOs
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

object AppWithAnApiConnection {
    @JvmStatic
    fun main(args: Array<String>) {
        SingleInstance.listen(Path.of(args[0])) {}
        val api = ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(UnixDomainSocketAddress.of(args[1]))
        println("listening")
        // Holds the connection until the signal; the end of stdin ends the process if the test dies first.
        api.accept().use { System.`in`.read() }
    }
}

class SingleInstanceTest {
    private val socket = tempDir("fresence-instance").resolve("desktop.sock")

    @Test
    fun secondLaunchHandsItsRequestToTheFirst() {
        val received = LinkedBlockingQueue<Launch>()
        SingleInstance.listen(socket) { received.put(it) }.use {
            assertTrue(SingleInstance.forward(socket, Launch(LaunchRequest.EDIT_CARD)))
            assertTrue(SingleInstance.forward(socket, Launch(LaunchRequest.OPEN)))
            assertEquals(Launch(LaunchRequest.EDIT_CARD), received.poll(5, TimeUnit.SECONDS))
            assertEquals(Launch(LaunchRequest.OPEN), received.poll(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun requestIsLoggedAsSnakeCaseAction() {
        assertEquals("incognito_hour", LaunchRequest.INCOGNITO_HOUR.action)
        assertEquals("edit_card", LaunchRequest.EDIT_CARD.action)
    }

    @Test
    fun firstLaunchFindsNoOneToForwardTo() {
        assertFalse(SingleInstance.forward(socket, Launch(LaunchRequest.OPEN)))
    }

    @Test
    fun socketLeftByACrashDoesNotBlockTheNextLaunch() {
        Files.createFile(socket)
        assertFalse(SingleInstance.forward(socket, Launch(LaunchRequest.OPEN)))
        SingleInstance.listen(socket) {}.use {
            assertTrue(SingleInstance.forward(socket, Launch(LaunchRequest.OPEN)))
        }
    }

    @Test
    fun anAppStoppedByASignalDoesNotReadAsItsApiTurnedOff() {
        if (HostOs.current == HostOs.WINDOWS) return
        val api = socket.resolveSibling("api.sock")
        val app = ProcessBuilder(
            ProcessHandle.current().info().command().get(),
            "-cp",
            System.getProperty("java.class.path"),
            AppWithAnApiConnection::class.java.name,
            socket.toString(),
            api.toString(),
        ).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            assertEquals("listening", app.inputStream.bufferedReader().readLine())
            SocketChannel.open(UnixDomainSocketAddress.of(api)).use { connection ->
                app.toHandle().destroy()

                assertEquals(-1, connection.read(ByteBuffer.allocate(1)))
                assertFalse(Files.exists(socket), "the launch socket outlived the API connection")
            }
        } finally {
            app.destroyForcibly()
        }
    }

    @Test
    fun closingAgainLeavesTheSocketOfTheNextInstance() {
        val first = SingleInstance.listen(socket) {}
        first.close()
        SingleInstance.listen(socket) {}.use {
            first.close()

            assertTrue(SingleInstance.forward(socket, Launch(LaunchRequest.OPEN)))
        }
    }

    @Test
    fun editCardFlagIsRecognised() {
        assertEquals(LaunchRequest.EDIT_CARD, LaunchRequest.of(arrayOf("--edit-card")))
        assertEquals(LaunchRequest.OPEN, LaunchRequest.of(emptyArray()))
        assertEquals(LaunchRequest.OPEN, LaunchRequest.of(arrayOf("--unknown")))
    }

    @Test
    fun trayFlagStartsWithoutAWindow() {
        assertEquals(LaunchRequest.TRAY, LaunchRequest.of(arrayOf("--tray")))
        assertFalse(Launch.of(arrayOf("--tray")).opensWindow)
        assertTrue(Launch.of(emptyArray()).opensWindow)
        assertTrue(Launch.of(arrayOf("--edit-card")).opensWindow)
    }

    @Test
    fun trayFlagWithAnOfferStillOpensTheWindow() {
        assertTrue(Launch.of(arrayOf("--tray", OFFER)).opensWindow)
    }

    @Test
    fun packLinkReachesTheWindowEvenWhenDamaged() {
        val link = "fresence://pack/not-a-pack"
        assertEquals(Launch(LaunchRequest.OPEN, link), Launch.of(arrayOf(link)))
    }

    @Test
    fun inviteLinksReachTheWindowInBothForms() {
        for (link in listOf("fresence://join#AAAA", "https://fresence.ug3n.com/join#AAAA")) {
            assertEquals(Launch(LaunchRequest.OPEN, link), Launch.of(arrayOf(link)), link)
            assertTrue(Launch.of(arrayOf("--tray", link)).opensWindow, link)
        }
    }

    @Test
    fun quitNeverOpensTheWindow() {
        assertEquals(Launch(LaunchRequest.QUIT), Launch.of(arrayOf("--quit")))
        assertFalse(Launch.of(arrayOf("--quit")).opensWindow)
        assertEquals(Launch(LaunchRequest.QUIT), Launch.decode(Launch(LaunchRequest.QUIT).encode()))
    }

    @Test
    fun trayLaunchSurvivesForwarding() {
        assertEquals(Launch(LaunchRequest.TRAY), Launch.decode(Launch(LaunchRequest.TRAY).encode()))
    }

    @Test
    fun jumpListTasksAreRecognisedAndKeepTheWindowClosed() {
        assertEquals(Launch(LaunchRequest.INCOGNITO_HOUR), Launch.of(arrayOf("--incognito-hour")))
        assertEquals(Launch(LaunchRequest.INCOGNITO), Launch.of(arrayOf("--incognito")))
        assertEquals(Launch(LaunchRequest.INCOGNITO_OFF), Launch.of(arrayOf("--incognito-off")))
        assertFalse(Launch.of(arrayOf("--incognito-hour")).opensWindow)
        assertFalse(Launch.of(arrayOf("--incognito")).opensWindow)
        assertFalse(Launch.of(arrayOf("--incognito-off")).opensWindow)
    }

    @Test
    fun jumpListTaskReachesTheRunningApp() {
        val received = LinkedBlockingQueue<Launch>()
        SingleInstance.listen(socket) { received.put(it) }.use {
            assertTrue(SingleInstance.forward(socket, Launch.of(arrayOf("--incognito-hour"))))
            assertTrue(SingleInstance.forward(socket, Launch.of(arrayOf("--incognito-off"))))
            assertEquals(Launch(LaunchRequest.INCOGNITO_HOUR), received.poll(5, TimeUnit.SECONDS))
            assertEquals(Launch(LaunchRequest.INCOGNITO_OFF), received.poll(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun offerTravelsWithTheForwardedLaunch() {
        val received = LinkedBlockingQueue<Launch>()
        SingleInstance.listen(socket) { received.put(it) }.use {
            assertTrue(SingleInstance.forward(socket, Launch(LaunchRequest.OPEN, OFFER)))
            assertEquals(Launch(LaunchRequest.OPEN, OFFER), received.poll(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun offerIsPickedFromArguments() {
        assertEquals(Launch(LaunchRequest.OPEN, OFFER), Launch.of(arrayOf(OFFER)))
        assertEquals(Launch(LaunchRequest.OPEN, OFFER), Launch.of(arrayOf("--unknown", OFFER)))
    }

    @Test
    fun unparseableArgumentsAreIgnored() {
        assertEquals(Launch(LaunchRequest.OPEN), Launch.of(arrayOf("fresence://garbage", "https://example.com")))
    }

    private companion object {
        val OFFER = "https://fresence.example/join#" + "A".repeat(43)
    }
}
