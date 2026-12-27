package app.fresence.desktop

import app.fresence.client.RecordingLog
import app.fresence.desktop.linux.reachableSocketPath
import app.fresence.desktop.os.HostOs
import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

object AppWithAnApiConnection {
    @JvmStatic
    fun main(args: Array<String>) {
        instanceAt(Path.of(args[0]))
        val api = ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(UnixDomainSocketAddress.of(args[1]))
        println("listening")
        // Holds the connection until the signal; the end of stdin ends the process if the test dies first.
        api.accept().use { System.`in`.read() }
    }
}

private fun instanceAt(socket: Path, onLaunch: (Launch) -> Unit = {}): SingleInstance {
    val lock = Files.createTempFile(socket.parent, "lock", null)
    return checkNotNull(SingleInstance.claim(lock, socket, Launch(LaunchRequest.OPEN), onLaunch = onLaunch))
}

object RacingLaunch {
    @JvmStatic
    fun main(args: Array<String>) {
        generateSequence(::readLine).forEach { line ->
            val round = Path.of(line)
            while (!Files.exists(round.resolve("go"))) Thread.onSpinWait()
            val instance = SingleInstance.claim(round.resolve("l"), round.resolve("s"), Launch(LaunchRequest.OPEN)) { println("got") }
            println(if (instance == null) "handed" else "won")
        }
    }
}

class SingleInstanceTest {
    private val socket = tempDir("fresence-instance").resolve("desktop.sock")

    @Test
    fun aRestartedAppStartsOnlyAfterTheOneItReplacesIsGone() {
        val replaced = ProcessBuilder("sleep", "1").start()

        awaitReplaced(arrayOf(afterExitArg(replaced.pid()), "--tray"))

        assertFalse(replaced.isAlive)
        assertEquals(Launch(LaunchRequest.TRAY), Launch.of(arrayOf(afterExitArg(replaced.pid()), "--tray")))
    }

    @Test
    fun twoLaunchesAtOneInstantStartOneApp() {
        val racers = List(2) {
            ProcessBuilder(
                ProcessHandle.current().info().command().get(),
                "-cp",
                System.getProperty("java.class.path"),
                RacingLaunch::class.java.name,
            ).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        }
        try {
            val replies = racers.map { it.inputStream.bufferedReader() }
            repeat(RACE_ROUNDS) { number ->
                val round = tempDir("fresence-race")
                racers.forEach { it.outputStream.apply { write("$round\n".toByteArray()) }.flush() }
                Files.createFile(round.resolve("go"))
                val said = replies.map { it.readLine() }.toMutableList()
                val winner = said.indexOfFirst { it != "handed" }
                if (winner >= 0 && "handed" in said) said += replies[winner].readLine()

                assertEquals(listOf("got", "handed", "won"), said.sorted(), "round $number")
            }
        } finally {
            racers.forEach { it.destroyForcibly() }
        }
    }

    @Test
    fun secondLaunchHandsItsRequestToTheFirst() {
        val received = LinkedBlockingQueue<Launch>()
        instanceAt(socket) { received.put(it) }.use {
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
        instanceAt(socket).use {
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
        val first = instanceAt(socket)
        first.close()
        instanceAt(socket).use {
            first.close()

            assertTrue(SingleInstance.forward(socket, Launch(LaunchRequest.OPEN)))
        }
    }

    @Test
    fun aLaunchBeforeTheFirstListensIsHandedOverOnceItDoes() {
        val lock = socket.resolveSibling("desktop.lock")
        val received = LinkedBlockingQueue<Launch>()
        holding(lock) {
            var first: SingleInstance? = null
            var waits = 0

            val second = SingleInstance.claim(lock, socket, Launch(LaunchRequest.EDIT_CARD), pause = {
                if (++waits == 3) first = instanceAt(socket) { received.put(it) }
            }) {}

            assertNull(second)
            assertEquals(Launch(LaunchRequest.EDIT_CARD), received.poll(5, TimeUnit.SECONDS))
            first?.close()
        }
    }

    @Test
    fun aLaunchGivesUpOnAFirstThatNeverListens() {
        val lock = socket.resolveSibling("desktop.lock")
        val time = TestTimeSource()
        holding(lock) {
            assertNull(SingleInstance.claim(lock, socket, Launch(LaunchRequest.OPEN), time, pause = { time += 1.seconds }) {})
        }
        assertFalse(Files.exists(socket))
    }

    @Test
    fun aLockLeftByACrashDoesNotBlockTheNextLaunch() {
        val lock = Files.createFile(socket.resolveSibling("desktop.lock"))

        val instance = SingleInstance.claim(lock, socket, Launch(LaunchRequest.OPEN)) {}

        assertNotNull(instance).close()
    }

    @Test
    fun aFileSystemWithoutLocksStillStartsTheApp() {
        val lock = socket.resolveSibling("desktop.lock")

        val instance = SingleInstance.claim(lock, socket, Launch(LaunchRequest.OPEN), acquire = { throw IOException("No locks available") }) {}

        assertNotNull(instance).use { assertTrue(SingleInstance.forward(socket, Launch(LaunchRequest.OPEN))) }
    }

    @Test
    fun aSocketPathTooLongForAUnixSocketStillStartsTheApp() {
        val lock = socket.resolveSibling("desktop.lock")
        val tooLong = socket.resolveSibling("r".repeat(108)).resolve("desktop.sock")

        val instance = SingleInstance.claim(lock, tooLong, Launch(LaunchRequest.OPEN)) {}

        val log = RecordingLog("desktop")
        assertNotNull(instance).use { it.logSocketFailure(log) }
        assertTrue(log.has("desktop_launch_socket_failed"), "${log.lines}")
        assertFalse(SingleInstance.forward(tooLong, Launch(LaunchRequest.OPEN)))
    }

    @Test
    fun aLaunchReachesTheAppUnderARuntimeDirectoryTooLongForASocket() {
        if (HostOs.current == HostOs.WINDOWS) return
        val shared = tempDir("s")
        val tooLong = socket.resolveSibling("r".repeat(108)).resolve("desktop.sock")

        val short = reachableSocketPath("fresence", tooLong, shared)

        instanceAt(Files.createDirectories(short.parent).resolve(short.fileName)).use {
            assertTrue(SingleInstance.forward(short, Launch(LaunchRequest.OPEN)))
        }
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(short.parent)))
        assertEquals(tooLong, reachableSocketPath("fresence", tooLong, shared, uid = { -1 }))
    }

    @Test
    fun theShortSocketNameIsTheOneTheCliComputes() {
        if (HostOs.current == HostOs.WINDOWS) return
        val tooLong = Path.of("/" + "r".repeat(108), "desktop.sock")

        assertEquals("8128b6a89c40dc80.sock", reachableSocketPath("fresence", tooLong, tempDir("s")).fileName.toString())
    }

    @Test
    fun quitWithNothingRunningTakesNothing() {
        val lock = socket.resolveSibling("desktop.lock")

        assertNull(SingleInstance.claim(lock, socket, Launch(LaunchRequest.QUIT)) {})

        assertFalse(Files.exists(socket))
        holding(lock) {}
    }

    private fun holding(lock: Path, block: () -> Unit) = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
        checkNotNull(channel.tryLock())
        block()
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
        instanceAt(socket) { received.put(it) }.use {
            assertTrue(SingleInstance.forward(socket, Launch.of(arrayOf("--incognito-hour"))))
            assertTrue(SingleInstance.forward(socket, Launch.of(arrayOf("--incognito-off"))))
            assertEquals(Launch(LaunchRequest.INCOGNITO_HOUR), received.poll(5, TimeUnit.SECONDS))
            assertEquals(Launch(LaunchRequest.INCOGNITO_OFF), received.poll(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun offerTravelsWithTheForwardedLaunch() {
        val received = LinkedBlockingQueue<Launch>()
        instanceAt(socket) { received.put(it) }.use {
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
        const val RACE_ROUNDS = 200
        val OFFER = "https://fresence.example/join#" + "A".repeat(43)
    }
}
