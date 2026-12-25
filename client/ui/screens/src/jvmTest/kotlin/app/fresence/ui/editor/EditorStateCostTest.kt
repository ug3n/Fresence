package app.fresence.ui.editor

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val DEADLINE_MS = 10_000L

private class WatchedSources(private val inner: List<String>) : List<String> by inner {
    val readers: MutableList<Thread> = CopyOnWriteArrayList()
    val read = CompletableDeferred<Unit>()

    override fun contains(element: String): Boolean {
        readers += Thread.currentThread()
        read.complete(Unit)
        return inner.contains(element)
    }
}

class EditorStateCostTest : MainClockTest() {
    @Test
    fun buildingTheEditorStateDoesNoPackWorkOnTheCallersThread() = runTestOnMain {
        val sources = WatchedSources(listOf("battery", "cpu"))
        closing(EditorState(SampleAgent(DemoClock()), sources, null))
        assertEquals(emptyList(), sources.readers.filter { it === Thread.currentThread() }, "the starter packs are evaluated while the page mounts")
        withContext(Dispatchers.Default) { withTimeout(DEADLINE_MS) { sources.read.await() } }
        assertTrue(sources.readers.isNotEmpty() && sources.readers.none { it === Thread.currentThread() })
    }
}
