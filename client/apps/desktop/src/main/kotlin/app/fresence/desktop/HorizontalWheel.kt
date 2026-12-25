package app.fresence.desktop

import java.awt.Component
import java.awt.Point
import java.awt.Window
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent

/** Turns sideways wheel input, which AWT loses or misreads, into shift + wheel, which Compose reads as horizontal scroll. */
internal fun interface WheelForwarding {
    fun forward(window: Window)
}

internal fun shiftWheel(target: Component, at: Point, screen: Point, notches: Double) = MouseWheelEvent(
    target, MouseEvent.MOUSE_WHEEL, System.currentTimeMillis(), InputEvent.SHIFT_DOWN_MASK,
    at.x, at.y, screen.x, screen.y, 0, false,
    MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, notches.toInt(), notches,
)
