package app.fresence.desktop.linux

import app.fresence.desktop.WheelForwarding
import app.fresence.desktop.shiftWheel
import java.awt.AWTEvent
import java.awt.EventQueue
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent

private const val X11_TOOLKIT = "sun.awt.X11.XToolkit"
private const val TILT_LEFT_BUTTON = 4
private const val TILT_RIGHT_BUTTON = 5

/** XToolkit reports the X11 side buttons 8 and 9 as 6 and 7; Compose reads back and forward from 4 and 5. */
private val SIDE_BUTTONS = mapOf(6 to 4, 7 to 5)

internal data class AwtButtons(val button: Int, val modifiers: Int)

internal fun composeButtons(button: Int, modifiers: Int) = AwtButtons(
    button = SIDE_BUTTONS[button] ?: button,
    modifiers = SIDE_BUTTONS.entries.fold(modifiers) { mask, (from, to) ->
        val held = InputEvent.getMaskForButton(from)
        if (mask and held == 0) mask else mask and held.inv() or InputEvent.getMaskForButton(to)
    },
)

/**
 * XToolkit turns the X11 tilt buttons 6 and 7 into presses of buttons 4 and 5, which Compose takes for back and forward,
 * and moves the real side buttons out of Compose's reach.
 */
internal object TiltWheel : WheelForwarding {
    override fun forward(window: Window) {
        if (Toolkit.getDefaultToolkit().javaClass.name == X11_TOOLKIT) XToolkitButtons.install()
    }
}

private object XToolkitButtons : EventQueue() {
    private var installed = false

    fun install() {
        if (installed) return
        installed = true
        Toolkit.getDefaultToolkit().systemEventQueue.push(this)
    }

    override fun dispatchEvent(event: AWTEvent) {
        if (event !is MouseEvent || event is MouseWheelEvent) return super.dispatchEvent(event)
        val notches = when (event.button) {
            TILT_LEFT_BUTTON -> -1.0
            TILT_RIGHT_BUTTON -> 1.0
            else -> return super.dispatchEvent(event.withComposeButtons())
        }
        if (event.id == MouseEvent.MOUSE_PRESSED) super.dispatchEvent(shiftWheel(event.component, event.point, event.locationOnScreen, notches))
    }

    private fun MouseEvent.withComposeButtons(): MouseEvent {
        val buttons = composeButtons(button, modifiersEx)
        if (buttons == AwtButtons(button, modifiersEx)) return this
        return MouseEvent(component, id, `when`, buttons.modifiers, x, y, xOnScreen, yOnScreen, clickCount, isPopupTrigger, buttons.button)
    }
}
