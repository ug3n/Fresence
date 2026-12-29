package app.fresence.media.strip

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val Cell = IntSize(103, 168)

private class Decoder(override val stripDecodesOn: TestDispatcher) : ClipStripDecoder {
    val opened = mutableListOf<String>()
    val decoded = mutableListOf<Pair<String, Duration>>()
    var open = 0
    var mostOpen = 0
    var onDecode: (Int) -> Unit = {}
    var broken: Duration? = null

    override fun openStrip(file: String): ClipStripReader? {
        opened += file
        if (file == "unreadable") return null
        mostOpen = maxOf(mostOpen, ++open)
        return object : ClipStripReader {
            override val length = 30.seconds

            override fun frameAt(at: Duration, cell: IntSize): ImageBitmap? {
                decoded += file to at
                onDecode(decoded.size)
                return if (at == broken) null else ImageBitmap(1, 1)
            }

            override fun close() {
                open--
            }
        }
    }
}

class FilmStripsTest {
    private val strips = FilmStrips()

    private fun TestScope.decoder() = Decoder(StandardTestDispatcher(testScheduler))

    private fun TestScope.collect(decoder: Decoder, file: String): Job = launch { strips.frames(decoder, file, Cell).collect {} }

    @Test
    fun framesAreTakenFromTheMiddleOfEachFifthOfTheClip() {
        assertEquals(listOf(3, 9, 15, 21, 27).map { it.seconds }, filmStripTimes(30.seconds))
    }

    @Test
    fun aFrameIsJustLargeEnoughToFillItsCellAndNeverUpscaled() {
        assertEquals(184, stripBoxSide(720, 1280, 0, Cell))
        assertEquals(184, stripBoxSide(1280, 720, 90, Cell))
        assertEquals(299, stripBoxSide(1280, 720, 0, Cell))
        assertEquals(96, stripBoxSide(54, 96, 0, Cell))
    }

    @Test
    fun slotsFillAsFramesAreDecodedAndTheFinishedStripIsDecodedOnce() = runTest {
        val decoder = decoder()

        val first = strips.frames(decoder, "a", Cell).toList()
        val again = strips.frames(decoder, "a", Cell).toList()

        assertEquals(listOf(1, 2, 3, 4, 5), first.map { slots -> slots.count { it != null } })
        assertEquals(listOf(first.last()), again)
        assertEquals(listOf("a"), decoder.opened)
        assertEquals(first.last(), strips.kept("a", Cell))
    }

    @Test
    fun aPostSwipedPastIsNeverOpened() = runTest {
        val decoder = decoder()
        val job = collect(decoder, "a")

        advanceTimeBy(FilmStripSettle - 1.milliseconds)
        job.cancel()
        advanceUntilIdle()

        assertEquals(emptyList(), decoder.opened)
    }

    @Test
    fun aPostThatLeavesStopsDecodingAfterTheFrameInHand() = runTest {
        val decoder = decoder()
        lateinit var job: Job
        decoder.onDecode = { if (it == 2) job.cancel() }

        job = collect(decoder, "a")
        advanceUntilIdle()

        assertEquals(2, decoder.decoded.size)
        assertEquals(0, decoder.open)
        assertNull(strips.kept("a", Cell))
    }

    @Test
    fun clipsAreDecodedOneAtATimeAndTheSameClipOnlyOnce() = runTest {
        val decoder = decoder()

        listOf("a", "b", "a").forEach { collect(decoder, it) }
        advanceUntilIdle()

        assertEquals(1, decoder.mostOpen)
        assertEquals(listOf("a", "b"), decoder.opened)
    }

    @Test
    fun aStripWithAMissingFrameIsDecodedAnew() = runTest {
        val decoder = decoder()
        decoder.broken = 15.seconds

        val partial = strips.frames(decoder, "a", Cell).toList().last()
        decoder.broken = null
        val whole = strips.frames(decoder, "a", Cell).toList().last()

        assertEquals(listOf(true, true, false, true, true), partial.map { it != null })
        whole.forEach { assertNotNull(it) }
    }

    @Test
    fun anUnreadableClipGivesNoFramesAndHoldsNoTurn() = runTest {
        val decoder = decoder()

        assertEquals(emptyList(), strips.frames(decoder, "unreadable", Cell).toList())
        assertEquals(5, strips.frames(decoder, "a", Cell).toList().size)
    }
}
