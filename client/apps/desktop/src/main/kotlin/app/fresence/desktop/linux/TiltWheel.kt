package app.fresence.desktop.linux

import app.fresence.desktop.WheelForwarding
import app.fresence.desktop.shiftWheel
import java.awt.AWTEvent
import java.awt.EventQueue
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.MouseEvent

private const val X11_TOOLKIT = "sun.awt.X11.XToolkit"
private const val TILT_LEFT_BUTTON = 4
private const val TILT_RIGHT_BUTTON = 5

/** XToolkit turns the X11 tilt buttons 6 and 7 into presses of buttons 4 and 5, which Compose takes for back and forward. */
internal object TiltWheel : WheelForwarding {
    override fun forward(window: Window) {
        if (Toolkit.getDefaultToolkit().javaClass.name == X11_TOOLKIT) TiltButtonsAsWheel.install()
    }
}

private object TiltButtonsAsWheel : EventQueue() {
    private var installed = false

    fun install() {
        if (installed) return
        installed = true
        Toolkit.getDefaultToolkit().systemEventQueue.push(this)
    }

    override fun dispatchEvent(event: AWTEvent) {
        val notches = when ((event as? MouseEvent)?.button) {
            TILT_LEFT_BUTTON -> -1.0
            TILT_RIGHT_BUTTON -> 1.0
            else -> return super.dispatchEvent(event)
        }
        if (event.id == MouseEvent.MOUSE_PRESSED) super.dispatchEvent(shiftWheel(event.component, event.point, event.locationOnScreen, notches))
    }
}
