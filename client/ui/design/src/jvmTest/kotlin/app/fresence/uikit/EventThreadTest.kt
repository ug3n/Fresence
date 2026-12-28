package app.fresence.uikit

import java.awt.EventQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals

private const val POSTS = 1_000

class EventThreadTest {
    @Test
    fun aLayoutCallbackPostedDuringASceneRunsOnlyAfterItCloses() {
        val closed = AtomicBoolean()
        val ranInsideTheScene = AtomicBoolean()
        withEventThreadHeld {
            repeat(POSTS) { EventQueue.invokeLater { if (!closed.get()) ranInsideTheScene.set(true) } }
            closed.set(true)
        }
        EventQueue.invokeAndWait {}
        assertEquals(false, ranInsideTheScene.get())
    }
}
