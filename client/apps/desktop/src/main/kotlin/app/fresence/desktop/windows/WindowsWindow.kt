package app.fresence.desktop.windows

import app.fresence.desktop.ForegroundWindow
import app.fresence.desktop.WindowSource
import app.fresence.desktop.windows.Win32.offset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandles
import java.util.concurrent.ConcurrentHashMap

private const val PROCESS_QUERY_LIMITED_INFORMATION = 0x1000
private const val APP_USER_MODEL_ID_MAX_LENGTH = 130
private const val IMAGE_PATH_MAX_LENGTH = 32768
private const val S_FALSE = 1
private const val RPC_E_CHANGED_MODE = 0x80010106.toInt()
private const val PROPERTY_STORE_GET_VALUE = 5
private const val EXE_SUFFIX = ".exe"
private const val FRAME_HOST_EXE = "ApplicationFrameHost"
private const val CHAR_SIZE = 2L

private val IID_PROPERTY_STORE = Win32.guid(Arena.global(), "{886d8eeb-8cf2-4446-8d02-cdba1dbdcf99}")
private val PKEY_APP_USER_MODEL_ID = Win32.propertyKey(Arena.global(), "{9f4c2855-9f79-4b39-a8d0-e1d42de1d5f3}", 5)
private val ENUM_CHILD_PROC = FunctionDescriptor.of(ValueLayout.JAVA_INT, Win32.HANDLE, ValueLayout.JAVA_LONG)

// Most executables that leave out \VarFileInfo\Translation still carry US English in Unicode or in Windows-1252.
private val FALLBACK_TRANSLATIONS = listOf(LangCodepage(0x0409, 0x04b0), LangCodepage(0x0409, 0x04e4))

private object User32Window {
    val foregroundWindow = Win32.function("user32", "GetForegroundWindow", Win32.HANDLE)
    val windowThreadProcessId = Win32.function("user32", "GetWindowThreadProcessId", Win32.DWORD, Win32.HANDLE, Win32.POINTER)
    val enumChildWindows = Win32.function("user32", "EnumChildWindows", Win32.BOOL, Win32.HANDLE, Win32.POINTER, ValueLayout.JAVA_LONG)
    val windowTextLength = Win32.function("user32", "GetWindowTextLengthW", ValueLayout.JAVA_INT, Win32.HANDLE)
    val windowText = Win32.function("user32", "GetWindowTextW", ValueLayout.JAVA_INT, Win32.HANDLE, Win32.POINTER, ValueLayout.JAVA_INT)
}

private object Kernel32Window {
    val openProcess = Win32.function("kernel32", "OpenProcess", Win32.HANDLE, Win32.DWORD, Win32.BOOL, Win32.DWORD)
    val closeHandle = Win32.function("kernel32", "CloseHandle", Win32.BOOL, Win32.HANDLE)
    val queryImageName = Win32.function("kernel32", "QueryFullProcessImageNameW", Win32.BOOL, Win32.HANDLE, Win32.DWORD, Win32.POINTER, Win32.POINTER)
    val applicationUserModelId = Win32.function("kernel32", "GetApplicationUserModelId", ValueLayout.JAVA_INT, Win32.HANDLE, Win32.POINTER, Win32.POINTER)
}

private object Shell32Window {
    val propertyStoreForWindow = Win32.function("shell32", "SHGetPropertyStoreForWindow", Win32.DWORD, Win32.HANDLE, Win32.POINTER, Win32.POINTER)
}

private object VersionInfo {
    val size = Win32.function("version", "GetFileVersionInfoSizeW", Win32.DWORD, Win32.POINTER, Win32.POINTER)
    val read = Win32.function("version", "GetFileVersionInfoW", Win32.BOOL, Win32.POINTER, Win32.DWORD, Win32.DWORD, Win32.POINTER)
    val query = Win32.function("version", "VerQueryValueW", Win32.BOOL, Win32.POINTER, Win32.POINTER, Win32.POINTER, Win32.POINTER)
}

internal object WindowsWindowSource : WindowSource {
    private val appNames = ConcurrentHashMap<String, String>()

    override suspend fun window(): ForegroundWindow? = runInterruptible(Dispatchers.IO) { foreground() }

    private fun foreground(): ForegroundWindow? {
        val hwnd = User32Window.foregroundWindow.invoke() as Long
        if (hwnd == 0L) return null
        val title = windowText(hwnd)
        val windowAppId = windowAppId(hwnd)
        val framePid = processId(hwnd)
        if (framePid == 0) return ForegroundWindow(title, app = "", appId = windowAppId)
        val frameExe = processImage(framePid).orEmpty()
        val pid = appProcessId(framePid, frameExe, ChildWindows.processIds(hwnd))
        val exe = if (pid == framePid) frameExe else processImage(pid).orEmpty()
        return ForegroundWindow(
            title = title,
            app = if (exe.isEmpty()) "" else appNames.getOrPut(exe) { appName(exe, fileDescription(exe)) },
            appId = windowAppId.ifEmpty { withProcess(pid, ::packageAppId).orEmpty() },
            exe = exe,
        )
    }
}

internal fun appProcessId(framePid: Int, frameExe: String, childPids: List<Int>): Int {
    if (!exeStem(frameExe).equals(FRAME_HOST_EXE, ignoreCase = true)) return framePid
    return childPids.firstOrNull { it != 0 && it != framePid } ?: framePid
}

private fun processId(hwnd: Long): Int = Arena.ofConfined().use { arena ->
    val pid = arena.allocate(ValueLayout.JAVA_INT)
    if (User32Window.windowThreadProcessId.invoke(hwnd, pid) as Int == 0) 0 else pid.get(ValueLayout.JAVA_INT, 0)
}

// The stub lives as long as the process; the callback runs synchronously on the calling thread.
private object ChildWindows {
    private val collected = ThreadLocal<MutableList<Int>>()
    private val callback by lazy { Win32.upcall(MethodHandles.lookup(), this, "onChild", ENUM_CHILD_PROC, Arena.global()) }

    fun processIds(hwnd: Long): List<Int> {
        val pids = mutableListOf<Int>()
        collected.set(pids)
        try {
            User32Window.enumChildWindows.invoke(hwnd, callback, 0L)
        } finally {
            collected.remove()
        }
        return pids
    }

    fun onChild(child: Long, lParam: Long): Int {
        runCatching { collected.get()?.add(processId(child)) }
        return 1
    }
}

internal fun processImage(pid: Int): String? = withProcess(pid) { process ->
    Arena.ofConfined().use { arena ->
        val buffer = arena.allocate(IMAGE_PATH_MAX_LENGTH * CHAR_SIZE)
        val length = arena.allocate(ValueLayout.JAVA_INT)
        length.set(ValueLayout.JAVA_INT, 0, IMAGE_PATH_MAX_LENGTH)
        if (Kernel32Window.queryImageName.invoke(process, 0, buffer, length) as Int == 0) null else buffer.getString(0, Charsets.UTF_16LE)
    }
}

private fun windowText(hwnd: Long): String {
    val length = User32Window.windowTextLength.invoke(hwnd) as Int
    if (length == 0) return ""
    return Arena.ofConfined().use { arena ->
        val buffer = arena.allocate((length + 1) * CHAR_SIZE)
        User32Window.windowText.invoke(hwnd, buffer, length + 1)
        buffer.getString(0, Charsets.UTF_16LE)
    }
}

private fun <T> withProcess(pid: Int, read: (Long) -> T?): T? {
    val process = Kernel32Window.openProcess.invoke(PROCESS_QUERY_LIMITED_INFORMATION, 0, pid) as Long
    if (process == 0L) return null
    return try {
        read(process)
    } finally {
        Kernel32Window.closeHandle.invoke(process)
    }
}

private fun packageAppId(process: Long): String? = Arena.ofConfined().use { arena ->
    val buffer = arena.allocate(APP_USER_MODEL_ID_MAX_LENGTH * CHAR_SIZE)
    val length = arena.allocate(ValueLayout.JAVA_INT)
    length.set(ValueLayout.JAVA_INT, 0, APP_USER_MODEL_ID_MAX_LENGTH)
    if (Kernel32Window.applicationUserModelId.invoke(process, length, buffer) as Int != 0) null else buffer.getString(0, Charsets.UTF_16LE)
}

private fun windowAppId(hwnd: Long): String = withCom {
    Arena.ofConfined().use { arena ->
        val out = arena.allocate(Win32.POINTER)
        val hresult = Shell32Window.propertyStoreForWindow.invoke(hwnd, IID_PROPERTY_STORE, out) as Int
        if (hresult < 0) return@use ""
        val store = out.get(Win32.POINTER, 0)
        if (store.address() == 0L) return@use ""
        ComObject(store).use { properties ->
            val value = arena.allocate(Win32.PROPVARIANT)
            if (runCatching { properties.call(PROPERTY_STORE_GET_VALUE, PKEY_APP_USER_MODEL_ID, value) }.isFailure) return@use ""
            try {
                val text = value.get(Win32.POINTER, Win32.PROPVARIANT.offset("value"))
                val isString = value.get(ValueLayout.JAVA_SHORT, Win32.PROPVARIANT.offset("vt")) == Win32.VT_LPWSTR
                if (isString && text.address() != 0L) Win32.wideAt(text, APP_USER_MODEL_ID_MAX_LENGTH * CHAR_SIZE) else ""
            } finally {
                Ole32.propVariantClear.invoke(value)
            }
        }
    }
}.orEmpty()

private fun <T> withCom(block: () -> T): T? {
    val hresult = Ole32.initialize(Ole32.COINIT_MULTITHREADED)
    val initialized = hresult == 0 || hresult == S_FALSE
    if (!initialized && hresult != RPC_E_CHANGED_MODE) return null
    return try {
        block()
    } finally {
        if (initialized) Ole32.coUninitialize.invoke()
    }
}

private fun fileDescription(exePath: String): String = Arena.ofConfined().use { arena ->
    val path = Win32.wide(arena, exePath)
    val size = VersionInfo.size.invoke(path, MemorySegment.NULL) as Int
    if (size == 0) return@use ""
    val info = arena.allocate(size.toLong())
    if (VersionInfo.read.invoke(path, 0, size, info) as Int == 0) return@use ""
    descriptionQueries(declaredTranslations(arena, info)).firstNotNullOfOrNull { query ->
        val text = arena.allocate(Win32.POINTER)
        val chars = arena.allocate(ValueLayout.JAVA_INT)
        val found = VersionInfo.query.invoke(info, Win32.wide(arena, query), text, chars) as Int != 0
        val count = chars.get(ValueLayout.JAVA_INT, 0)
        if (found && count > 0) {
            String(text.get(Win32.POINTER, 0).reinterpret(count * CHAR_SIZE).toArray(ValueLayout.JAVA_CHAR_UNALIGNED)).substringBefore('\u0000')
        } else {
            null
        }
    }.orEmpty()
}

private fun declaredTranslations(arena: Arena, info: MemorySegment): List<LangCodepage> {
    val table = arena.allocate(Win32.POINTER)
    val size = arena.allocate(ValueLayout.JAVA_INT)
    if (VersionInfo.query.invoke(info, Win32.wide(arena, "\\VarFileInfo\\Translation"), table, size) as Int == 0) return emptyList()
    val bytes = size.get(ValueLayout.JAVA_INT, 0)
    val entries = table.get(Win32.POINTER, 0).reinterpret(bytes.toLong())
    return (0 until bytes / LangCodepage.SIZE).map { i ->
        val at = i.toLong() * LangCodepage.SIZE
        val lang = entries.get(ValueLayout.JAVA_SHORT_UNALIGNED, at).toInt() and 0xffff
        LangCodepage(lang, entries.get(ValueLayout.JAVA_SHORT_UNALIGNED, at + 2).toInt() and 0xffff)
    }
}

internal data class LangCodepage(val lang: Int, val codepage: Int) {
    companion object {
        const val SIZE = 4
    }
}

internal fun descriptionQueries(declared: List<LangCodepage>): List<String> =
    (declared + FALLBACK_TRANSLATIONS).map { "\\StringFileInfo\\%04x%04x\\FileDescription".format(it.lang, it.codepage) }

internal fun appName(exePath: String, description: String): String = description.trim().ifEmpty { exeStem(exePath) }

internal fun exeStem(path: String): String {
    val base = path.substring(path.lastIndexOfAny(charArrayOf('\\', '/')) + 1)
    return if (base.length > EXE_SUFFIX.length && base.endsWith(EXE_SUFFIX, ignoreCase = true)) base.dropLast(EXE_SUFFIX.length) else base
}
