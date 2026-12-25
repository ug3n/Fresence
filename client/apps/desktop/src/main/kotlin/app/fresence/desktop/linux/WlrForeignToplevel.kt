package app.fresence.desktop.linux

import app.fresence.client.runtime.catchNonCancel
import app.fresence.desktop.ForegroundWindow
import app.fresence.desktop.WindowSource
import app.fresence.desktop.os.OwnWindows
import app.fresence.desktop.os.ScreenGeometry
import app.fresence.desktop.os.WindowWatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.Channels
import java.nio.channels.SocketChannel
import java.nio.file.Path

private const val DISPLAY_VARIABLE = "WAYLAND_DISPLAY"
private const val MANAGER_INTERFACE = "zwlr_foreign_toplevel_manager_v1"
private const val MANAGER_VERSION = 1

// The object ids this client creates. The compositor accepts a new id only in this order, without gaps.
private const val DISPLAY = 1
private const val REGISTRY = 2
private const val GLOBALS_LISTED = 3
private const val MANAGER = 4
private const val TOPLEVELS_LISTED = 5

private const val SYNC = 0
private const val GET_REGISTRY = 1
private const val BIND = 0
private const val DESTROY_TOPLEVEL = 7

private const val PROTOCOL_ERROR = 0
private const val GLOBAL = 0
private const val NEW_TOPLEVEL = 0
private const val MANAGER_FINISHED = 1
private const val TITLE = 0
private const val APP_ID = 1
private const val STATE = 4
private const val DONE = 5
private const val CLOSED = 6
private const val ACTIVATED = 2

private const val HEADER_BYTES = 8
private const val WORD_BYTES = 4

internal class WlrForeignToplevel(private val env: (String) -> String? = System::getenv) : Compositor {
    override val windows = WindowConnection { scope ->
        val focused = MutableStateFlow<Result<Toplevel?>?>(null)
        scope.launch(Dispatchers.IO) {
            catchNonCancel({ focused.value = Result.failure(it) }) {
                runInterruptible {
                    SocketChannel.open(UnixDomainSocketAddress.of(socketPath())).use { channel ->
                        ToplevelClient(channel) { focused.value = Result.success(it) }.follow()
                    }
                }
            }
        }
        object : WindowSource {
            override val label = "wlr-foreign-toplevel"

            override suspend fun window() = focused.filterNotNull().first().getOrThrow()?.toForegroundWindow()
        }
    }

    override val windowWatch: WindowWatch? = null

    override val screenLock: (() -> Boolean?)? = null

    override val ownWindows: OwnWindows? = null

    override val screenGeometry: ScreenGeometry? = null

    override val unscaledXwaylandScale: (() -> Float?)? = null

    override val dropsWork = true

    override fun arrangeAutostart(entry: Path, launcher: String, argument: String, enabled: Boolean): AutostartHint? = null

    private fun socketPath(): Path {
        val display = Path.of(checkNotNull(env(DISPLAY_VARIABLE)) { "$DISPLAY_VARIABLE unset" })
        if (display.isAbsolute) return display
        return Path.of(checkNotNull(env("XDG_RUNTIME_DIR")) { "XDG_RUNTIME_DIR unset" }).resolve(display)
    }

    companion object {
        fun detect(env: (String) -> String?): WlrForeignToplevel? = if (env(DISPLAY_VARIABLE) != null) WlrForeignToplevel(env) else null
    }
}

private data class Toplevel(val title: String = "", val appId: String = "", val active: Boolean = false) {
    fun toForegroundWindow() = ForegroundWindow(title = title, app = if (appId.isEmpty()) "" else appName(appId), windowClass = appId)
}

private class ToplevelClient(private val channel: SocketChannel, private val publish: (focused: Toplevel?) -> Unit) {
    private val input = Channels.newInputStream(channel).buffered()
    private val pending = mutableMapOf<Int, Toplevel>()
    private val committed = mutableMapOf<Int, Toplevel>()
    private var managerName: Int? = null
    private var listed = false

    fun follow(): Nothing {
        send(DISPLAY, GET_REGISTRY, words(REGISTRY))
        send(DISPLAY, SYNC, words(GLOBALS_LISTED))
        while (true) handle(input.readEvent())
    }

    private fun handle(event: Event) {
        when (event.sender) {
            DISPLAY -> if (event.opcode == PROTOCOL_ERROR) {
                throw IOException("Wayland error on object ${event.int()}, code ${event.int()}: ${event.string()}")
            }
            REGISTRY -> if (event.opcode == GLOBAL) {
                val name = event.int()
                if (event.string() == MANAGER_INTERFACE) managerName = name
            }
            GLOBALS_LISTED -> bindManager()
            MANAGER -> when (event.opcode) {
                NEW_TOPLEVEL -> pending[event.int()] = Toplevel()
                MANAGER_FINISHED -> throw IOException("the compositor stopped listing windows")
            }
            TOPLEVELS_LISTED -> {
                listed = true
                publishFocused()
            }
            else -> handleToplevel(event)
        }
    }

    private fun bindManager() {
        val name = managerName ?: throw WindowsNotOffered("the compositor has no $MANAGER_INTERFACE")
        send(REGISTRY, BIND, words(name) + wireString(MANAGER_INTERFACE) + words(MANAGER_VERSION, MANAGER))
        send(DISPLAY, SYNC, words(TOPLEVELS_LISTED))
    }

    private fun handleToplevel(event: Event) {
        val toplevel = pending[event.sender] ?: return
        when (event.opcode) {
            TITLE -> pending[event.sender] = toplevel.copy(title = event.string())
            APP_ID -> pending[event.sender] = toplevel.copy(appId = event.string())
            STATE -> pending[event.sender] = toplevel.copy(active = ACTIVATED in event.array())
            DONE -> {
                committed[event.sender] = toplevel
                publishFocused()
            }
            CLOSED -> {
                pending -= event.sender
                committed -= event.sender
                publishFocused()
                send(event.sender, DESTROY_TOPLEVEL)
            }
        }
    }

    private fun publishFocused() {
        if (listed) publish(committed.values.firstOrNull { it.active })
    }

    private fun send(target: Int, opcode: Int, arguments: ByteArray = ByteArray(0)) {
        val size = HEADER_BYTES + arguments.size
        val message = wireBuffer(size).putInt(target).putInt((size shl 16) or opcode).put(arguments).flip()
        while (message.hasRemaining()) channel.write(message)
    }
}

private class Event(val sender: Int, val opcode: Int, private val arguments: ByteBuffer) {
    fun int(): Int = arguments.int

    // The length counts the terminating NUL, and the next argument starts on a word boundary.
    fun string(): String {
        val length = int()
        val bytes = ByteArray(length).also { arguments.get(it) }
        arguments.position(arguments.position() + padding(length))
        return String(bytes, 0, (length - 1).coerceAtLeast(0), Charsets.UTF_8)
    }

    fun array(): List<Int> = List(int() / WORD_BYTES) { int() }
}

private fun InputStream.readEvent(): Event {
    val header = readExactly(HEADER_BYTES)
    val sender = header.int
    val sizeAndOpcode = header.int
    val size = sizeAndOpcode ushr 16
    if (size < HEADER_BYTES) throw IOException("Wayland message of $size bytes")
    return Event(sender, sizeAndOpcode and 0xffff, readExactly(size - HEADER_BYTES))
}

private fun InputStream.readExactly(size: Int): ByteBuffer {
    val bytes = readNBytes(size)
    if (bytes.size < size) throw EOFException("the compositor closed the connection")
    return ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder())
}

private fun wireBuffer(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.nativeOrder())

private fun padding(length: Int): Int = (WORD_BYTES - length % WORD_BYTES) % WORD_BYTES

private fun words(vararg values: Int): ByteArray = wireBuffer(values.size * WORD_BYTES).apply { values.forEach { putInt(it) } }.array()

private fun wireString(value: String): ByteArray {
    val bytes = value.toByteArray()
    val length = bytes.size + 1
    return words(length) + bytes.copyOf(length + padding(length))
}
