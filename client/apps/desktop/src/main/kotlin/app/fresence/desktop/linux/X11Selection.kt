package app.fresence.desktop.linux

import java.io.ByteArrayOutputStream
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
import java.lang.invoke.MethodHandle
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private const val PROPERTY_NOTIFY = 28
private const val SELECTION_NOTIFY = 31
private const val PROPERTY_CHANGE_MASK = 1L shl 22

// XEvent and the offsets of its members on 64-bit Linux.
private const val EVENT_BYTES = 192L
private const val SELECTION_EVENT_PROPERTY = 56L
private const val PROPERTY_EVENT_ATOM = 40L
private const val PROPERTY_EVENT_STATE = 56L
private const val PROPERTY_NEW_VALUE = 0

private const val SELECTION_MAX_BYTES = 128 shl 20
private val OWNER_SILENCE_LIMIT = 4.seconds

/**
 * The clipboard as `target`, or null when its owner does not hand it over. The JDK reads the first 4 000 000 bytes of a
 * selection and drops the rest (sun.awt.X11.XSelection.MAX_LENGTH), so it is read here.
 */
internal fun x11Selection(target: String, display: String? = null): ByteArray? = Arena.ofConfined().use { arena ->
    val connection = Xlib.openDisplay.invokeWithArguments(display?.let(arena::allocateFrom) ?: MemorySegment.NULL) as MemorySegment
    if (connection == MemorySegment.NULL) return null
    try {
        SelectionRead(arena, connection).read(target)
    } finally {
        Xlib.closeDisplay.invokeWithArguments(connection)
    }
}

private class SelectionRead(private val arena: Arena, private val display: MemorySegment) {
    private val window = createWindow()
    private val property = atom("FRESENCE_SELECTION")
    private val event = arena.allocate(EVENT_BYTES, 8)

    fun read(target: String): ByteArray? {
        Xlib.selectInput.invokeWithArguments(display, window, PROPERTY_CHANGE_MASK)
        Xlib.convertSelection.invokeWithArguments(display, atom("CLIPBOARD"), atom(target), property, window, 0L)
        if (!await(SELECTION_NOTIFY) || event.get(JAVA_LONG, SELECTION_EVENT_PROPERTY) == 0L) return null
        val first = take() ?: return null
        return if (first.type == atom("INCR")) chunks() else first.bytes
    }

    // The owner sends the next chunk each time the property is deleted, and an empty one at the end.
    private fun chunks(): ByteArray? {
        val whole = ByteArrayOutputStream()
        while (await(PROPERTY_NOTIFY)) {
            if (event.get(JAVA_LONG, PROPERTY_EVENT_ATOM) != property) continue
            if (event.get(JAVA_INT, PROPERTY_EVENT_STATE) != PROPERTY_NEW_VALUE) continue
            // A notice of a chunk already taken finds no property.
            val chunk = take() ?: continue
            val bytes = chunk.bytes ?: return null
            if (bytes.isEmpty()) return whole.toByteArray()
            if (whole.size() + bytes.size > SELECTION_MAX_BYTES) return null
            whole.write(bytes)
        }
        return null
    }

    private fun await(type: Int): Boolean {
        val asked = TimeSource.Monotonic.markNow()
        while (asked.elapsedNow() < OWNER_SILENCE_LIMIT) {
            if (Xlib.checkTypedWindowEvent.invokeWithArguments(display, window, type, event) as Int != 0) return true
            Thread.sleep(1)
        }
        return false
    }

    private class Property(val type: Long, val bytes: ByteArray?)

    private fun take(): Property? {
        val type = arena.allocate(JAVA_LONG)
        val format = arena.allocate(JAVA_INT)
        val count = arena.allocate(JAVA_LONG)
        val after = arena.allocate(JAVA_LONG)
        val data = arena.allocate(ADDRESS)
        val words = SELECTION_MAX_BYTES / 4L
        val status = Xlib.getWindowProperty.invokeWithArguments(display, window, property, 0L, words, 1, 0L, type, format, count, after, data) as Int
        if (status != 0) return null
        val held = data.get(ADDRESS, 0)
        return try {
            val items = count.get(JAVA_LONG, 0)
            // Only bytes are wanted, and an empty property ends the chunks in any format.
            val size = items.takeIf { format.get(JAVA_INT, 0) == 8 || items == 0L }
            when {
                type.get(JAVA_LONG, 0) == 0L || after.get(JAVA_LONG, 0) != 0L -> null
                else -> Property(type.get(JAVA_LONG, 0), size?.let { held.reinterpret(it).toArray(JAVA_BYTE) })
            }
        } finally {
            if (held != MemorySegment.NULL) Xlib.free.invokeWithArguments(held)
        }
    }

    private fun atom(name: String) = Xlib.internAtom.invokeWithArguments(display, arena.allocateFrom(name), 0) as Long

    private fun createWindow(): Long {
        val root = Xlib.defaultRootWindow.invokeWithArguments(display) as Long
        return Xlib.createSimpleWindow.invokeWithArguments(display, root, 0, 0, 1, 1, 0, 0L, 0L) as Long
    }
}

private object Xlib {
    private val linker = Linker.nativeLinker()
    private val library = SymbolLookup.libraryLookup("libX11.so.6", Arena.global())

    val openDisplay = function("XOpenDisplay", ADDRESS, ADDRESS)
    val closeDisplay = function("XCloseDisplay", JAVA_INT, ADDRESS)
    val defaultRootWindow = function("XDefaultRootWindow", JAVA_LONG, ADDRESS)
    val createSimpleWindow =
        function("XCreateSimpleWindow", JAVA_LONG, ADDRESS, JAVA_LONG, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_LONG, JAVA_LONG)
    val internAtom = function("XInternAtom", JAVA_LONG, ADDRESS, ADDRESS, JAVA_INT)
    val selectInput = function("XSelectInput", JAVA_INT, ADDRESS, JAVA_LONG, JAVA_LONG)
    val convertSelection = function("XConvertSelection", JAVA_INT, ADDRESS, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG)
    val checkTypedWindowEvent = function("XCheckTypedWindowEvent", JAVA_INT, ADDRESS, JAVA_LONG, JAVA_INT, ADDRESS)
    val getWindowProperty = function(
        "XGetWindowProperty",
        JAVA_INT,
        ADDRESS, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_INT, JAVA_LONG, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS,
    )
    val free = function("XFree", JAVA_INT, ADDRESS)

    private fun function(name: String, returns: MemoryLayout, vararg params: MemoryLayout): MethodHandle =
        linker.downcallHandle(library.find(name).orElseThrow { UnsatisfiedLinkError("libX11.so.6!$name") }, FunctionDescriptor.of(returns, *params))
}
