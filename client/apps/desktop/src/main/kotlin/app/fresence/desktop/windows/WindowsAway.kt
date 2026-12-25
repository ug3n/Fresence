package app.fresence.desktop.windows

import app.fresence.client.runtime.Logger
import app.fresence.desktop.windows.Win32.offset
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.MemoryLayout
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandles
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

private const val WM_WTSSESSION_CHANGE = 0x02B1
private const val WM_POWERBROADCAST = 0x0218
private const val WM_QUIT = 0x0012
private const val PBT_POWERSETTINGCHANGE = 0x8013
internal const val WTS_SESSION_LOCK = 0x7
internal const val WTS_SESSION_UNLOCK = 0x8
private const val NOTIFY_FOR_THIS_SESSION = 0
private const val DEVICE_NOTIFY_WINDOW_HANDLE = 0
private const val SESSION_WATCH_CLASS = "FresenceSessionWatch"
private const val DISPLAY_OFF: Byte = 0

internal data class WindowsSession(val locked: Boolean = false, val displayOff: Boolean = false) {
    val away: Boolean get() = locked || displayOff

    fun afterSessionChange(code: Int): WindowsSession = when (code) {
        WTS_SESSION_LOCK -> copy(locked = true)
        WTS_SESSION_UNLOCK -> copy(locked = false)
        else -> this
    }

    fun afterDisplayState(state: Byte): WindowsSession = copy(displayOff = state == DISPLAY_OFF)
}

private object User32Session {
    val registerClass = Win32.function("user32", "RegisterClassExW", ValueLayout.JAVA_SHORT, Win32.POINTER)
    val createWindow = Win32.function(
        "user32", "CreateWindowExW", Win32.HANDLE, Win32.DWORD, Win32.POINTER, Win32.POINTER, Win32.DWORD,
        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
        Win32.HANDLE, Win32.HANDLE, Win32.HANDLE, Win32.POINTER, captureError = true,
    )

    @Suppress("ktlint:standard:max-line-length")
    val defWindowProc = Win32.function(
        "user32",
        "DefWindowProcW",
        ValueLayout.JAVA_LONG,
        Win32.HANDLE,
        ValueLayout.JAVA_INT,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
    )

    @Suppress("ktlint:standard:max-line-length")
    val registerPowerNotification = Win32.function(
        "user32",
        "RegisterPowerSettingNotification",
        Win32.HANDLE,
        Win32.HANDLE,
        Win32.POINTER,
        Win32.DWORD,
        captureError = true,
    )
    val unregisterPowerNotification = Win32.function("user32", "UnregisterPowerSettingNotification", Win32.BOOL, Win32.HANDLE)
    val getMessage = Win32.function("user32", "GetMessageW", Win32.BOOL, Win32.POINTER, Win32.HANDLE, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)
    val translateMessage = Win32.function("user32", "TranslateMessage", Win32.BOOL, Win32.POINTER)
    val dispatchMessage = Win32.function("user32", "DispatchMessageW", ValueLayout.JAVA_LONG, Win32.POINTER)
    val destroyWindow = Win32.function("user32", "DestroyWindow", Win32.BOOL, Win32.HANDLE)
    val unregisterClass = Win32.function("user32", "UnregisterClassW", Win32.BOOL, Win32.POINTER, Win32.HANDLE)

    @Suppress("ktlint:standard:max-line-length")
    val postThreadMessage = Win32.function(
        "user32",
        "PostThreadMessageW",
        Win32.BOOL,
        Win32.DWORD,
        ValueLayout.JAVA_INT,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
    )
}

private object Wtsapi32Session {
    val register = Win32.function("wtsapi32", "WTSRegisterSessionNotification", Win32.BOOL, Win32.HANDLE, Win32.DWORD, captureError = true)
    val unregister = Win32.function("wtsapi32", "WTSUnRegisterSessionNotification", Win32.BOOL, Win32.HANDLE)
}

private object Kernel32Session {
    val moduleHandle = Win32.function("kernel32", "GetModuleHandleW", Win32.HANDLE, Win32.POINTER)
    val currentThreadId = Win32.function("kernel32", "GetCurrentThreadId", Win32.DWORD)
}

private val WINDOW_PROC = FunctionDescriptor.of(ValueLayout.JAVA_LONG, Win32.HANDLE, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG)

// WNDCLASSEXW on x64 is 80 bytes.
private val WNDCLASSEX = MemoryLayout.structLayout(
    ValueLayout.JAVA_INT.withName("cbSize"),
    ValueLayout.JAVA_INT.withName("style"),
    ValueLayout.ADDRESS.withName("lpfnWndProc"),
    ValueLayout.JAVA_INT.withName("cbClsExtra"),
    ValueLayout.JAVA_INT.withName("cbWndExtra"),
    ValueLayout.JAVA_LONG.withName("hInstance"),
    ValueLayout.JAVA_LONG.withName("hIcon"),
    ValueLayout.JAVA_LONG.withName("hCursor"),
    ValueLayout.JAVA_LONG.withName("hbrBackground"),
    ValueLayout.ADDRESS.withName("lpszMenuName"),
    ValueLayout.ADDRESS.withName("lpszClassName"),
    ValueLayout.JAVA_LONG.withName("hIconSm"),
)

private const val POWER_SETTING_DATA_LENGTH_OFFSET = 16L
private const val POWER_SETTING_DATA_OFFSET = 20L
private const val POWER_SETTING_HEADER_SIZE = 24L

private val CONSOLE_DISPLAY_STATE: MemorySegment = Arena.global().allocate(16).copyFrom(
    MemorySegment.ofArray(
        ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x6FE69556).putShort(0x704A).putShort(0x47A0)
            .put(byteArrayOf(0x8F.toByte(), 0x24, 0xC2.toByte(), 0x8D.toByte(), 0x93.toByte(), 0x6F, 0xDA.toByte(), 0x47))
            .array(),
    ),
)

private class SessionWindowProc(private val publish: (Boolean) -> Unit) {
    private var session = WindowsSession()

    fun onMessage(hwnd: Long, message: Int, wParam: Long, lParam: Long): Long {
        val next = runCatching {
            when {
                message == WM_WTSSESSION_CHANGE -> session.afterSessionChange(wParam.toInt())
                message == WM_POWERBROADCAST && wParam.toInt() == PBT_POWERSETTINGCHANGE -> displayState(lParam)?.let(session::afterDisplayState)
                else -> null
            }
        }.getOrNull() ?: return User32Session.defWindowProc.invoke(hwnd, message, wParam, lParam) as Long
        session = next
        publish(next.away)
        return 1
    }
}

// Session and power-setting notifications arrive only as window messages, so a hidden window
// on its own thread pumps them.
internal fun windowsAway(log: Logger): Flow<Boolean> = callbackFlow {
    val pumpThread = AtomicInteger(0)
    thread(isDaemon = true, name = "desktop-session-watch") {
        Arena.ofConfined().use { arena ->
            val capture = Win32.newErrorCapture(arena)
            val proc = Win32.upcall(MethodHandles.lookup(), SessionWindowProc { trySend(it) }, "onMessage", WINDOW_PROC, arena)
            val instance = Kernel32Session.moduleHandle.invoke(MemorySegment.NULL) as Long
            val className = Win32.wide(arena, SESSION_WATCH_CLASS)
            val windowClass = arena.allocate(WNDCLASSEX)
            windowClass.set(ValueLayout.JAVA_INT, WNDCLASSEX.offset("cbSize"), WNDCLASSEX.byteSize().toInt())
            windowClass.set(ValueLayout.ADDRESS, WNDCLASSEX.offset("lpfnWndProc"), proc)
            windowClass.set(ValueLayout.JAVA_LONG, WNDCLASSEX.offset("hInstance"), instance)
            windowClass.set(ValueLayout.ADDRESS, WNDCLASSEX.offset("lpszClassName"), className)
            User32Session.registerClass.invoke(windowClass)
            @Suppress("ktlint:standard:max-line-length")
            val window = User32Session.createWindow.invoke(
                capture, 0, className,
                Win32.wide(
                    arena,
                    "",
                ),
                0, 0, 0, 0, 0, 0L, 0L, instance, MemorySegment.NULL,
            ) as Long
            if (window == 0L) {
                log.warn("desktop_away_window_failed", "code" to Win32.errorOf(capture))
                close()
                return@thread
            }
            pumpThread.set(Kernel32Session.currentThreadId.invoke() as Int)
            val sessions = Wtsapi32Session.register.invoke(capture, window, NOTIFY_FOR_THIS_SESSION) as Int != 0
            if (!sessions) log.warn("desktop_away_lock_watch_failed", "code" to Win32.errorOf(capture))
            val display = User32Session.registerPowerNotification.invoke(capture, window, CONSOLE_DISPLAY_STATE, DEVICE_NOTIFY_WINDOW_HANDLE) as Long
            if (display == 0L) log.warn("desktop_away_display_watch_failed", "code" to Win32.errorOf(capture))
            val message = arena.allocate(Win32.MSG)
            while (User32Session.getMessage.invoke(message, 0L, 0, 0) as Int > 0) {
                User32Session.translateMessage.invoke(message)
                User32Session.dispatchMessage.invoke(message)
            }
            if (sessions) Wtsapi32Session.unregister.invoke(window)
            if (display != 0L) User32Session.unregisterPowerNotification.invoke(display)
            User32Session.destroyWindow.invoke(window)
            User32Session.unregisterClass.invoke(className, instance)
        }
    }
    awaitClose {
        pumpThread.get().takeIf { it != 0 }?.let { User32Session.postThreadMessage.invoke(it, WM_QUIT, 0L, 0L) }
    }
}

private fun displayState(lParam: Long): Byte? {
    val setting = MemorySegment.ofAddress(lParam).reinterpret(POWER_SETTING_HEADER_SIZE)
    if (setting.asSlice(0, CONSOLE_DISPLAY_STATE.byteSize()).mismatch(CONSOLE_DISPLAY_STATE) != -1L) return null
    if (setting.get(ValueLayout.JAVA_INT, POWER_SETTING_DATA_LENGTH_OFFSET) <= 0) return null
    return setting.get(ValueLayout.JAVA_BYTE, POWER_SETTING_DATA_OFFSET)
}
