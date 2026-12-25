package app.fresence.desktop.linux

import app.fresence.client.RecordingLogger
import app.fresence.desktop.ForegroundWindow
import app.fresence.desktop.WindowSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

private val Editor = ForegroundWindow("~/notes", "Kitty")
private val Browser = ForegroundWindow("Docs", "Firefox")

private class Scripted(private val name: String, var reply: suspend () -> ForegroundWindow?) {
    private val connections = mutableListOf<CoroutineScope>()

    val opened get() = connections.size
    val live get() = connections.count { it.isActive }

    val compositor: Compositor = object : Compositor by UnknownCompositor {
        override val windows = WindowConnection { scope ->
            connections += scope
            object : WindowSource {
                override val label = name

                override suspend fun window() = reply()
            }
        }
    }
}

private fun TestScope.chosenFrom(vararg compositors: Scripted): WindowSource =
    checkNotNull(compositorWindows(compositors.map { it.compositor }, backgroundScope, RecordingLogger()))

class CompositorWindowsTest {
    @Test
    fun aCompositorThatDeliversNoDataIsPassedOver() = runTest {
        val silent = Scripted("Silent") { awaitCancellation() }
        val answering = Scripted("Answering") { Editor }
        val source = chosenFrom(silent, answering)

        assertEquals(Editor, source.window())
        assertEquals("Answering", source.label)
        assertEquals(0, silent.live)
        assertEquals(1, answering.live)
    }

    @Test
    fun dataThatArrivesAfterTheConnectionIsOpenedCounts() = runTest {
        val slow = Scripted("Slow") {
            delay(200.milliseconds)
            Editor
        }
        val next = Scripted("Next") { Browser }

        assertEquals(Editor, chosenFrom(slow, next).window())
        assertEquals(0, next.opened)
    }

    @Test
    fun noFocusedWindowIsDataAndKeepsTheChoice() = runTest {
        val empty = Scripted("Empty") { null }
        val next = Scripted("Next") { Browser }
        val source = chosenFrom(empty, next)

        assertNull(source.window())
        assertNull(source.window())
        assertEquals(1, empty.opened)
        assertEquals(0, next.opened)
    }

    @Test
    fun aFailedSourceRunsTheChoiceAgain() = runTest {
        val first = Scripted("First") { Editor }
        val second = Scripted("Second") { Browser }
        val source = chosenFrom(first, second)
        assertEquals(Editor, source.window())

        first.reply = { throw IOException("socket closed") }
        assertEquals(Browser, source.window())
        assertEquals("Second", source.label)
        assertEquals(0, first.live)

        first.reply = { Editor }
        second.reply = { throw IOException("socket closed") }
        assertEquals(Editor, source.window())
        assertEquals("First", source.label)
        assertEquals(0, second.live)
        assertEquals(1, first.live)
    }

    @Test
    fun aSourceThatStopsAnsweringRunsTheChoiceAgain() = runTest {
        val first = Scripted("First") { Editor }
        val second = Scripted("Second") { Browser }
        val source = chosenFrom(first, second)
        assertEquals(Editor, source.window())

        first.reply = { awaitCancellation() }
        assertEquals(Browser, source.window())
        assertEquals(0, first.live)
    }

    @Test
    fun aReadFailsWhileNoCompositorDeliversData() = runTest {
        val broken = Scripted("Broken") { throw IOException("no protocol") }
        val silent = Scripted("Silent") { awaitCancellation() }
        val source = chosenFrom(broken, silent)

        assertFailsWith<IOException> { source.window() }
        assertEquals("Broken", source.label)
        assertEquals(0, broken.live + silent.live)

        silent.reply = { Browser }
        assertEquals(Browser, source.window())
    }

    @Test
    fun aCompositorThatOffersNoWindowsIsAskedOnceAndDoesNotFail() = runTest {
        val without = Scripted("Without") { throw WindowsNotOffered("no protocol") }
        val source = chosenFrom(without)

        assertNull(source.window())
        assertNull(source.window())
        assertFalse(source.supported)
        assertNull(source.label)
        assertEquals(1, without.opened)
        assertEquals(0, without.live)
    }

    @Test
    fun aBrokenCompositorIsRetriedNextToOneThatOffersNoWindows() = runTest {
        val without = Scripted("Without") { throw WindowsNotOffered("no protocol") }
        val broken = Scripted("Broken") { throw IOException("socket closed") }
        val source = chosenFrom(without, broken)

        assertFailsWith<IOException> { source.window() }
        assertEquals("Broken", source.label)
        broken.reply = { Editor }
        assertEquals(Editor, source.window())
        assertTrue(source.supported)
        assertEquals(1, without.opened)
    }

    @Test
    fun aReadGivenUpDuringAProbeLeavesNoConnectionOpen() = runTest {
        val silent = Scripted("Silent") { awaitCancellation() }
        val source = chosenFrom(silent)

        assertNull(withTimeoutOrNull(100.milliseconds) { source.window() })
        assertEquals(1, silent.opened)
        assertEquals(0, silent.live)
    }

    @Test
    fun withoutACompositorThatReadsWindowsThereIsNoSource() = runTest {
        assertNull(compositorWindows(listOf(UnknownCompositor), backgroundScope, RecordingLogger()))
    }
}
