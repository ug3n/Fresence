package app.fresence.desktop.windows

import androidx.compose.ui.awt.ComposeWindow
import java.awt.Window
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemoryLayout
import java.lang.foreign.MemorySegment
import java.lang.foreign.StructLayout
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandle
import java.lang.invoke.MethodHandles
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap

internal class WinApiException(val code: Int) : RuntimeException("Win32 error $code")

// Handles, pointers and WPARAM/LPARAM are passed as 64-bit integers; every supported target is 64-bit Windows.
internal object Win32 {
    val BOOL = ValueLayout.JAVA_INT
    val DWORD = ValueLayout.JAVA_INT
    val HANDLE = ValueLayout.JAVA_LONG
    val POINTER = ValueLayout.ADDRESS

    // MSG on x64 is 48 bytes.
    val MSG: StructLayout = MemoryLayout.structLayout(
        ValueLayout.JAVA_LONG.withName("hwnd"),
        ValueLayout.JAVA_INT.withName("message"),
        MemoryLayout.paddingLayout(4),
        ValueLayout.JAVA_LONG.withName("wParam"),
        ValueLayout.JAVA_LONG.withName("lParam"),
        ValueLayout.JAVA_INT.withName("time"),
        ValueLayout.JAVA_INT.withName("ptX"),
        ValueLayout.JAVA_INT.withName("ptY"),
        MemoryLayout.paddingLayout(4),
    )

    // PROPVARIANT on x64 is 24 bytes: vt at 0, the LPWSTR pointer of the union at 8.
    val PROPVARIANT: StructLayout = MemoryLayout.structLayout(
        ValueLayout.JAVA_SHORT.withName("vt"),
        MemoryLayout.paddingLayout(6),
        ValueLayout.ADDRESS.withName("value"),
        MemoryLayout.paddingLayout(8),
    )

    // PROPERTYKEY is 20 bytes: a GUID and a DWORD, 4-byte aligned.
    val PROPERTY_KEY: StructLayout = MemoryLayout.structLayout(
        MemoryLayout.sequenceLayout(16, ValueLayout.JAVA_BYTE).withName("fmtid"),
        ValueLayout.JAVA_INT.withName("pid"),
    )

    const val VT_LPWSTR: Short = 31

    private val linker = Linker.nativeLinker()
    private val libraries = ConcurrentHashMap<String, SymbolLookup>()
    private val errorCapture by lazy { Linker.Option.captureCallState("GetLastError") }
    private val errorLayout by lazy { Linker.Option.captureStateLayout() }
    private val errorOffset by lazy { errorLayout.byteOffset(MemoryLayout.PathElement.groupElement("GetLastError")) }

    // With captureError the handle takes a segment from newErrorCapture() as its first argument; read it with errorOf.
    fun function(dll: String, name: String, returns: MemoryLayout?, vararg params: MemoryLayout, captureError: Boolean = false): MethodHandle {
        val library = libraries.getOrPut(dll) { SymbolLookup.libraryLookup(dll, Arena.global()) }
        val address = library.find(name).orElseThrow { UnsatisfiedLinkError("$dll!$name") }
        val descriptor = if (returns == null) FunctionDescriptor.ofVoid(*params) else FunctionDescriptor.of(returns, *params)
        return if (captureError) linker.downcallHandle(address, descriptor, errorCapture) else linker.downcallHandle(address, descriptor)
    }

    fun newErrorCapture(arena: Arena): MemorySegment = arena.allocate(errorLayout)

    fun errorOf(capture: MemorySegment): Int = capture.get(ValueLayout.JAVA_INT, errorOffset)

    fun wide(arena: Arena, text: String): MemorySegment = arena.allocateFrom(text, Charsets.UTF_16LE)

    fun wideAt(pointer: MemorySegment, limitBytes: Long): String = pointer.reinterpret(limitBytes).getString(0, Charsets.UTF_16LE)

    fun upcall(lookup: MethodHandles.Lookup, receiver: Any, method: String, descriptor: FunctionDescriptor, arena: Arena): MemorySegment {
        val target = lookup.findVirtual(receiver.javaClass, method, descriptor.toMethodType()).bindTo(receiver)
        return linker.upcallStub(target, descriptor, arena)
    }

    fun StructLayout.offset(field: String): Long = byteOffset(MemoryLayout.PathElement.groupElement(field))

    // skiko resolves the HWND through JAWT in native code; FFM has no JNIEnv or jobject to call JAWT itself.
    fun windowHandle(window: Window): Long = (window as? ComposeWindow)?.windowHandle ?: 0L

    // `this` is bound; the COM methods used here return an HRESULT or a ULONG, so an int.
    fun comMethod(self: MemorySegment, slot: Int, params: List<MemoryLayout> = emptyList()): MethodHandle {
        val table = self.reinterpret(POINTER.byteSize()).get(POINTER, 0)
        val function = table.reinterpret((slot + 1) * POINTER.byteSize()).get(POINTER, slot * POINTER.byteSize())
        return linker.downcallHandle(function, FunctionDescriptor.of(ValueLayout.JAVA_INT, POINTER, *params.toTypedArray())).bindTo(self)
    }

    fun succeed(hresult: Int, slot: Int? = null): Int {
        if (hresult < 0) error("hresult=0x%08x slot=%s".format(hresult, slot))
        return hresult
    }

    fun guid(arena: Arena, text: String): MemorySegment {
        val hex = text.filter { it.isLetterOrDigit() }
        val bytes = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(hex.substring(0, 8).toUInt(16).toInt())
            .putShort(hex.substring(8, 12).toInt(16).toShort())
            .putShort(hex.substring(12, 16).toInt(16).toShort())
            .put(hex.substring(16).chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        return arena.allocateFrom(ValueLayout.JAVA_BYTE, *bytes.array())
    }

    fun propertyKey(arena: Arena, fmtid: String, pid: Int): MemorySegment {
        val key = arena.allocate(PROPERTY_KEY)
        key.copyFrom(guid(arena, fmtid))
        key.set(ValueLayout.JAVA_INT, PROPERTY_KEY.offset("pid"), pid)
        return key
    }
}

internal class ComObject(val self: MemorySegment) : AutoCloseable {
    fun call(slot: Int, vararg args: Any): Int {
        val params = args.map {
            when (it) {
                is MemorySegment -> Win32.POINTER
                is Int -> ValueLayout.JAVA_INT
                is Long -> ValueLayout.JAVA_LONG
                else -> error("unsupported COM argument ${it.javaClass.name}")
            }
        }
        return Win32.succeed(Win32.comMethod(self, slot, params).invokeWithArguments(args.toList()) as Int, slot)
    }

    fun query(arena: Arena, iid: MemorySegment): ComObject {
        val out = arena.allocate(Win32.POINTER)
        call(0, iid, out)
        return ComObject(out.get(Win32.POINTER, 0))
    }

    override fun close() {
        Win32.comMethod(self, 2).invoke()
    }
}

internal object Ole32 {
    const val COINIT_MULTITHREADED = 0
    const val COINIT_APARTMENTTHREADED = 2
    const val CLSCTX_INPROC_SERVER = 1
    private val coInitializeEx = Win32.function("ole32", "CoInitializeEx", Win32.DWORD, Win32.POINTER, Win32.DWORD)
    val coUninitialize = Win32.function("ole32", "CoUninitialize", null)
    val coCreateInstance = Win32.function("ole32", "CoCreateInstance", Win32.DWORD, Win32.POINTER, Win32.POINTER, Win32.DWORD, Win32.POINTER, Win32.POINTER)
    val propVariantClear = Win32.function("ole32", "PropVariantClear", Win32.DWORD, Win32.POINTER)

    fun initialize(model: Int): Int = coInitializeEx.invoke(MemorySegment.NULL, model) as Int
}
