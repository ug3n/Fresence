package app.fresence.uikit

import java.awt.EventQueue
import java.util.concurrent.CountDownLatch

/**
 * Keeps the Swing event thread waiting while a test drives an ImageComposeScene on its own thread. Compose posts the layout callbacks it
 * still owes to the event thread after 16 ms without a frame (`postDelayed` of ui-desktop), and there they reorder the RectList a frame is
 * reading. Not for `runComposeUiTest`, which itself calls into the event thread and would wait forever.
 */
fun <R> withEventThreadHeld(scene: () -> R): R {
    if (EventQueue.isDispatchThread()) return scene()
    val closed = CountDownLatch(1)
    EventQueue.invokeLater(closed::await)
    try {
        return scene()
    } finally {
        closed.countDown()
    }
}
