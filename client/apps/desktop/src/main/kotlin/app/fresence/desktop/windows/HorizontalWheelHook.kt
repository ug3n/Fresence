package app.fresence.desktop.windows

import app.fresence.desktop.WheelForwarding
import app.fresence.desktop.shiftWheel
import app.fresence.desktop.windows.Win32.offset
import java.awt.EventQueue
import java.awt.MouseInfo
import java.awt.Window
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandles
import javax.swing.SwingUtilities

private const val WH_GETMESSAGE = 3
private const val PM_REMOVE = 1L
private const val WM_NULL = 0
private const val WM_MOUSEHWHEEL = 0x020E
private const val GA_ROOT = 2
private const val WHEEL_DELTA = 120.0

private val GET_MESSAGE_PROC = FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG)

/**
 * AWT on Windows drops WM_MOUSEHWHEEL (JDK-6440198), so tilt wheels, thumb wheels and touchpads never scroll sideways.
 * The AWT toolkit thread gets them rewritten into shift + wheel.
 */
internal object WindowsWheel : WheelForwarding {
    override fun forward(window: Window) {
        if (!window.isDisplayable) return
        val handle = Win32.windowHandle(window)
        if (handle == 0L) return
        val threadId = User32Wheel.windowThreadId.invoke(handle, MemorySegment.NULL) as Int
        if (threadId != 0) HorizontalWheelHook.install(threadId)
    }
}

private object User32Wheel {
    val setWindowsHook = Win32.function("user32", "SetWindowsHookExW", Win32.HANDLE, ValueLayout.JAVA_INT, Win32.POINTER, Win32.HANDLE, Win32.DWORD)
    val callNextHook = Win32.function(
        "user32",
        "CallNextHookEx",
        ValueLayout.JAVA_LONG,
        Win32.HANDLE,
        ValueLayout.JAVA_INT,
        ValueLayout.JAVA_LONG,
        ValueLayout.JAVA_LONG,
    )
    val windowThreadId = Win32.function("user32", "GetWindowThreadProcessId", Win32.DWORD, Win32.HANDLE, Win32.POINTER)
    val ancestor = Win32.function("user32", "GetAncestor", Win32.HANDLE, Win32.HANDLE, Win32.DWORD)
}

private object HorizontalWheelHook {
    @Volatile private var installed = false

    @Synchronized
    fun install(awtThreadId: Int) {
        if (installed) return
        val proc = Win32.upcall(MethodHandles.lookup(), this, "onMessage", GET_MESSAGE_PROC, Arena.global())
        installed = User32Wheel.setWindowsHook.invoke(WH_GETMESSAGE, proc, 0L, awtThreadId) as Long != 0L
    }

    fun onMessage(code: Int, wParam: Long, lParam: Long): Long {
        if (code >= 0 && wParam == PM_REMOVE) runCatching { takeHorizontalWheel(MemorySegment.ofAddress(lParam).reinterpret(Win32.MSG.byteSize())) }
        return User32Wheel.callNextHook.invoke(0L, code, wParam, lParam) as Long
    }

    private fun takeHorizontalWheel(msg: MemorySegment) {
        if (msg.get(ValueLayout.JAVA_INT, Win32.MSG.offset("message")) != WM_MOUSEHWHEEL) return
        val notches = (msg.get(ValueLayout.JAVA_LONG, Win32.MSG.offset("wParam")) shr 16).toShort() / WHEEL_DELTA
        val root = User32Wheel.ancestor.invoke(msg.get(ValueLayout.JAVA_LONG, Win32.MSG.offset("hwnd")), GA_ROOT) as Long
        msg.set(ValueLayout.JAVA_INT, Win32.MSG.offset("message"), WM_NULL)
        EventQueue.invokeLater { dispatchAsShiftWheel(root, notches) }
    }
}

private fun dispatchAsShiftWheel(root: Long, notches: Double) {
    val window = Window.getWindows().firstOrNull { it.isShowing && root != 0L && Win32.windowHandle(it) == root } ?: return
    val screen = MouseInfo.getPointerInfo()?.location ?: return
    val local = screen.location.also { SwingUtilities.convertPointFromScreen(it, window) }
    val target = SwingUtilities.getDeepestComponentAt(window, local.x, local.y) ?: window
    target.dispatchEvent(shiftWheel(target, SwingUtilities.convertPoint(window, local, target), screen, notches))
}
