package app.fresence.desktop.windows

import app.fresence.desktop.os.WindowDecoration
import java.awt.Window
import java.lang.foreign.Arena
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandle

private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
private const val DWMWA_SYSTEMBACKDROP_TYPE = 38
private const val DWMSBT_MAINWINDOW = 2

@Suppress("ktlint:standard:max-line-length")
private val setWindowAttribute: MethodHandle? by lazy {
    runCatching {
        Win32.function("dwmapi", "DwmSetWindowAttribute", Win32.DWORD, Win32.HANDLE, Win32.DWORD, Win32.POINTER, Win32.DWORD)
    }.getOrNull()
}

internal object WindowsDwm : WindowDecoration {
    override fun useBackdrop(window: Window) = window.useMicaBackdrop()

    override fun useDarkTitleBar(window: Window, dark: Boolean) = window.setDwmAttribute(DWMWA_USE_IMMERSIVE_DARK_MODE, if (dark) 1 else 0)
}

private fun Window.useMicaBackdrop() = setDwmAttribute(DWMWA_SYSTEMBACKDROP_TYPE, DWMSBT_MAINWINDOW)

private fun Window.setDwmAttribute(attribute: Int, value: Int) {
    val set = setWindowAttribute ?: return
    if (!isDisplayable) return
    val handle = Win32.windowHandle(this)
    if (handle == 0L) return
    Arena.ofConfined().use { arena ->
        val valueMemory = arena.allocate(ValueLayout.JAVA_INT)
        valueMemory.set(ValueLayout.JAVA_INT, 0, value)
        set.invoke(handle, attribute, valueMemory, Int.SIZE_BYTES)
    }
}
