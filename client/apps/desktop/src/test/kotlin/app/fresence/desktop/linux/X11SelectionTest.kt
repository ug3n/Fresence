package app.fresence.desktop.linux

import org.junit.Assume.assumeTrue
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.io.File
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemoryLayout
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_LONG
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val XVFB = "/usr/bin/Xvfb"
private const val OWNED_BYTES = 5_000_000
private val TEST_DISPLAYS = 200..299
private const val SOCKET_POLLS = 500
private const val SOCKET_POLL_MS = 10L
private const val IN_CHUNKS = "chunks"
private const val IN_ONE_PROPERTY = "one"

private fun ownedPicture() = ByteArray(OWNED_BYTES) { (it % 251).toByte() }

/** A second JVM, because the clipboard has to belong to another X client. */
object SelectionOwner {
    @JvmStatic
    fun main(args: Array<String>) {
        if (args.single() == IN_ONE_PROPERTY) ownInOneProperty() else ownThroughAwt()
    }

    // AWT hands a selection this large out in chunks.
    private fun ownThroughAwt() {
        val png = DataFlavor("image/png;class=java.io.InputStream")
        val picture = object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(png)
            override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == png
            override fun getTransferData(flavor: DataFlavor): Any = ownedPicture().inputStream()
        }
        Toolkit.getDefaultToolkit().systemClipboard.setContents(picture, null)
        println("owned")
        Thread.sleep(TimeUnit.MINUTES.toMillis(1))
    }

    // The XWayland bridge of Hyprland writes the whole picture at once, however large it is.
    private fun ownInOneProperty(): Unit = Arena.ofConfined().use { arena ->
        val linker = Linker.nativeLinker()
        val library = SymbolLookup.libraryLookup("libX11.so.6", arena)
        fun call(name: String, returns: MemoryLayout, vararg params: MemoryLayout) =
            linker.downcallHandle(library.find(name).orElseThrow(), FunctionDescriptor.of(returns, *params))

        val display = call("XOpenDisplay", ADDRESS, ADDRESS).invokeWithArguments(MemorySegment.NULL) as MemorySegment
        val internAtom = call("XInternAtom", JAVA_LONG, ADDRESS, ADDRESS, JAVA_INT)
        fun atom(name: String) = internAtom.invokeWithArguments(display, arena.allocateFrom(name), 0) as Long
        val root = call("XDefaultRootWindow", JAVA_LONG, ADDRESS).invokeWithArguments(display) as Long
        val window = call("XCreateSimpleWindow", JAVA_LONG, ADDRESS, JAVA_LONG, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_LONG, JAVA_LONG)
            .invokeWithArguments(display, root, 0, 0, 1, 1, 0, 0L, 0L) as Long
        call("XSetSelectionOwner", JAVA_INT, ADDRESS, JAVA_LONG, JAVA_LONG, JAVA_LONG).invokeWithArguments(display, atom("CLIPBOARD"), window, 0L)
        call("XSync", JAVA_INT, ADDRESS, JAVA_INT).invokeWithArguments(display, 0)
        println("owned")

        val nextEvent = call("XNextEvent", JAVA_INT, ADDRESS, ADDRESS)
        val changeProperty = call("XChangeProperty", JAVA_INT, ADDRESS, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT)
        val sendEvent = call("XSendEvent", JAVA_INT, ADDRESS, JAVA_LONG, JAVA_INT, JAVA_LONG, ADDRESS)
        val flush = call("XFlush", JAVA_INT, ADDRESS)
        val png = atom("image/png")
        val picture = arena.allocateFrom(JAVA_BYTE, *ownedPicture())
        val event = arena.allocate(192, 8)
        while (true) {
            nextEvent.invokeWithArguments(display, event)
            if (event.get(JAVA_INT, 0) != 30) continue
            val requestor = event.get(JAVA_LONG, 40)
            val target = event.get(JAVA_LONG, 56)
            val property = event.get(JAVA_LONG, 64)
            if (target == png) changeProperty.invokeWithArguments(display, requestor, property, png, 8, 0, picture, OWNED_BYTES)
            // XSelectionEvent: SelectionNotify with the property, or none for a type it does not have.
            val answer = arena.allocate(192, 8)
            answer.set(JAVA_INT, 0, 31)
            answer.set(JAVA_LONG, 32, requestor)
            answer.set(JAVA_LONG, 40, event.get(JAVA_LONG, 48))
            answer.set(JAVA_LONG, 48, target)
            answer.set(JAVA_LONG, 56, if (target == png) property else 0L)
            answer.set(JAVA_LONG, 64, event.get(JAVA_LONG, 72))
            sendEvent.invokeWithArguments(display, requestor, 0, 0L, answer)
            flush.invokeWithArguments(display)
        }
    }
}

class X11SelectionTest {
    @Test
    fun aCopiedPictureOverTheJdkLimitInOnePropertyIsReadWhole() = assertReadWhole(IN_ONE_PROPERTY)

    @Test
    fun aCopiedPictureHandedOutInChunksIsReadWhole() = assertReadWhole(IN_CHUNKS)

    private fun assertReadWhole(way: String) = onXvfb(way) { display ->
        assertContentEquals(ownedPicture(), x11Selection("image/png", display))
        assertNull(x11Selection("image/webp", display))
    }

    private fun onXvfb(way: String, run: (display: String) -> Unit) {
        assumeTrue(File(XVFB).canExecute())
        // Not -displayfd: it skips the lock files, and then takes over the socket of a running Xwayland.
        val number = TEST_DISPLAYS.first { !File("/tmp/.X$it-lock").exists() && !socketOf(it).exists() }
        val display = ":$number"
        val server = ProcessBuilder(XVFB, display, "-nolisten", "tcp")
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        try {
            awaitSocket(socketOf(number), server)
            val java = File(System.getProperty("java.home"), "bin/java").path
            val options = listOf("-Djava.awt.headless=false", "--enable-native-access=ALL-UNNAMED", "-cp", System.getProperty("java.class.path"))
            val command = listOf(java) + options + listOf(SelectionOwner::class.java.name, way)
            val owner = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).apply { environment()["DISPLAY"] = display }.start()
            try {
                assertEquals("owned", owner.inputStream.bufferedReader().readLine())
                run(display)
            } finally {
                owner.destroyForcibly().waitFor()
            }
        } finally {
            // A polite stop lets Xvfb remove its socket and lock.
            server.destroy()
            if (!server.waitFor(5, TimeUnit.SECONDS)) server.destroyForcibly().waitFor()
        }
    }

    private fun socketOf(number: Int) = File("/tmp/.X11-unix/X$number")

    private fun awaitSocket(socket: File, server: Process) {
        repeat(SOCKET_POLLS) {
            if (socket.exists()) return
            check(server.isAlive) { "Xvfb exited" }
            Thread.sleep(SOCKET_POLL_MS)
        }
        error("Xvfb did not open $socket")
    }
}
