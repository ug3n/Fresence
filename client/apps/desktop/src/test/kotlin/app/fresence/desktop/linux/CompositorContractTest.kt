package app.fresence.desktop.linux

import app.fresence.desktop.ForegroundWindow
import app.fresence.desktop.OwnWindow
import app.fresence.desktop.tempDir
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.awt.Point
import java.awt.Rectangle
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.ServerSocketChannel
import java.nio.file.Files
import java.nio.file.Path
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private const val SIGNATURE = "HYPRLAND_INSTANCE_SIGNATURE"
private const val OWN_PID = 4242L

private val Own = OwnWindow(wmClass = "fresence", title = "Fresence")

private class Listed(val session: Map<String, String>, val unanswering: Compositor)

private fun listed(): List<Listed> = listOf(
    Listed(mapOf(SIGNATURE to "s"), Hyprland(env = { null }, exec = { null }, unitActive = { true }, pid = OWN_PID)),
    Listed(mapOf("WAYLAND_DISPLAY" to "wayland-1"), WlrForeignToplevel(env = { null })),
)

private fun unanswered(): List<Compositor> = listed().map { it.unanswering } + UnknownCompositor

private fun recorded(name: String): String = checkNotNull(Hyprland::class.java.getResource("/hyprland/$name.json")) { name }.readText()

private fun recordedExec(args: List<String>): String = when {
    args.first() != "-j" -> "ok"
    else -> recorded(args[1])
}

private fun withRequestSocket(runtimeDir: Path, block: () -> Unit) {
    val socket = Files.createDirectories(runtimeDir.resolve("hypr").resolve("s")).resolve(".socket.sock")
    ServerSocketChannel.open(StandardProtocolFamily.UNIX).use { server ->
        server.bind(UnixDomainSocketAddress.of(socket))
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    server.accept().use { client ->
                        val buffer = ByteBuffer.allocate(256)
                        client.read(buffer)
                        val command = String(buffer.array(), 0, buffer.position()).removePrefix("j/")
                        client.write(ByteBuffer.wrap(recorded(command).toByteArray()))
                    }
                }
            }
        }
        block()
    }
}

class CompositorContractTest {
    @Test
    fun everyListedCompositorHasACaseHere() {
        assertEquals(
            listed().map { it.unanswering::class },
            compositorDetectors.map { detect -> listed().firstNotNullOf { detect(it.session::get) }::class },
        )
    }

    @Test
    fun anUnknownDesktopSupportsNothingAndAHyprlandSessionIsDetected() {
        assertEquals(emptyList(), detectCompositors { null })
        assertIs<Hyprland>(detectCompositors(mapOf(SIGNATURE to "s")::get).first())
        assertNull(UnknownCompositor.windows)
        assertNull(UnknownCompositor.windowWatch)
        assertNull(UnknownCompositor.screenLock)
        assertNull(UnknownCompositor.ownWindows)
        assertNull(UnknownCompositor.screenGeometry)
        assertNull(UnknownCompositor.unscaledXwaylandScale)
        assertTrue(UnknownCompositor.dropsWork)
    }

    @Test
    fun aCompositorThatAnswersNothingDegradesWithoutThrowingFromQueries() = runBlocking {
        unanswered().forEach { compositor ->
            val name = compositor::class.simpleName
            assertNull(compositor.unscaledXwaylandScale?.invoke(), name)
            assertNull(compositor.screenGeometry?.cursor(), name)
            assertNull(compositor.screenGeometry?.workArea(null), name)
            assertNull(compositor.screenGeometry?.workArea(Point(0, 0)), name)
            assertNull(compositor.arrangeAutostart(Path.of("autostart", "fresence.desktop"), "/opt/Fresence", "--tray", true), name)
            compositor.ownWindows?.floatOwnWindow("Fresence flyout")
            compositor.ownWindows?.focusOwnWindow("Fresence")
            compositor.windowWatch?.let { assertTrue(it.shown(Own, flowOf(true)).first(), name) }
        }
    }

    @Test
    fun aReadThatNothingAnswersFailsInsteadOfSayingUnsupported() = runBlocking<Unit> {
        unanswered().forEach { compositor ->
            compositor.screenLock?.let { read -> assertFailsWith<IllegalStateException> { read() } }
            compositor.windows?.let { windows ->
                val connection = CoroutineScope(Job())
                assertFails { withTimeout(1.seconds) { windows.open(connection).window() } }
                connection.cancel()
            }
        }
    }

    @Test
    fun hyprlandAnswersFromItsRecordedReplies() {
        val runtimeDir = tempDir("hypr-contract")
        val env = mapOf(SIGNATURE to "s", "XDG_RUNTIME_DIR" to runtimeDir.toString())
        val hyprland = Hyprland(env = env::get, exec = ::recordedExec, unitActive = { false }, pid = OWN_PID)
        withRequestSocket(runtimeDir) {
            runBlocking {
                assertEquals(ForegroundWindow("~/notes", "Kitty", windowClass = "kitty"), hyprland.windows.open(this).window())
                assertEquals(false, hyprland.screenLock())
                assertFalse(hyprland.windowWatch.shown(Own, flowOf(true)).first { !it })
            }
            assertEquals(1.6f, hyprland.unscaledXwaylandScale())
            assertEquals(Point(1600, 800), hyprland.cursor())
            assertEquals(Rectangle(0, 64, 2880, 1736), hyprland.workArea(Point(1600, 800)))
            assertFalse(hyprland.dropsWork)
        }
    }

    @Test
    fun focusingTheOwnWindowNamesTheAddressOfThisProcess() = runBlocking {
        val sent = mutableListOf<List<String>>()
        val hyprland = Hyprland(env = { null }, exec = { args -> recordedExec(args).also { sent += args } }, pid = OWN_PID)
        hyprland.focusOwnWindow("Fresence")
        assertEquals(listOf("dispatch", "hl.dsp.focus({window = \"address:0x55aa\"})"), sent.last())
    }
}
