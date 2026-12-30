package app.fresence.client

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreSlotTest {
    private class Fake(val generation: Int) {
        var closed = false
    }

    private class Slots(first: ((Int) -> Fake)? = ::Fake) {
        val built = mutableListOf<Fake>()
        var erased = 0
        var gate: CompletableDeferred<Unit>? = null
        val slot = CoreSlot<Fake>(
            close = {
                yield()
                gate?.await()
                it.closed = true
            },
            erase = { erased++ },
            first = first?.let { make -> { generation -> make(generation).also(built::add) } },
        )

        fun build(generation: Int): Fake = Fake(generation).also(built::add)

        fun running() = built.filter { !it.closed }
    }

    @Test
    fun `aFailedBuildCanBeOpenedAgain`() = runTest {
        val slot = CoreSlot<Fake>(close = {}, erase = {})
        assertFailsWith<IllegalStateException> { slot.open { error("broken build") } }

        assertEquals(1, slot.open(::Fake)?.generation)
    }

    @Test
    fun `aFailedEraseLeavesTheSlotToBeOpenedAgain`() = runTest {
        val slot = CoreSlot<Fake>(close = {}, erase = { error("broken erase") })
        val first = checkNotNull(slot.open(::Fake))
        assertFailsWith<IllegalStateException> { slot.startOver(first.generation, ::Fake) }

        assertNull(slot.current)
        assertEquals(2, slot.open(::Fake)?.generation)
    }

    @Test
    fun `aSynchronousReadWaitsForTheFirstBuildOnAnotherThread`() = runTest {
        val builder = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val gate = CountDownLatch(1)
        val slot = CoreSlot<Fake>(close = {}, erase = {}, builds = builder)
        val opening = CoroutineScope(builder).async { slot.open { Fake(it).also { gate.await() } } }
        assertNull(slot.current)

        gate.countDown()

        assertEquals(1, slot.currentBlocking().generation)
        opening.await()
        builder.close()
    }

    @Test
    fun `doubleStartOverLeavesOneRunningCore`() = runTest {
        val slots = Slots()
        val first = checkNotNull(slots.slot.current)

        val one = async { slots.slot.startOver(first.generation, slots::build) }
        val two = async { slots.slot.startOver(first.generation, slots::build) }

        assertEquals(listOf(true, false), listOf(one.await(), two.await()))
        assertEquals(1, slots.erased)
        assertEquals(listOf(slots.slot.current), slots.running())
    }

    @Test
    fun `startOverAfterStopDoesNothing`() = runTest {
        val slots = Slots()
        val first = checkNotNull(slots.slot.current)

        slots.slot.stop()

        assertFalse(slots.slot.startOver(first.generation, slots::build))
        assertEquals(0, slots.erased)
        assertEquals(1, slots.built.size)
        assertTrue(first.closed)
    }

    @Test
    fun `stopDuringStartOverBuildsNoNewCore`() = runTest {
        val slots = Slots()
        val first = checkNotNull(slots.slot.current)

        slots.gate = CompletableDeferred()

        val over = async { slots.slot.startOver(first.generation, slots::build) }
        runCurrent()
        val stopped = async { slots.slot.stop() }
        runCurrent()
        slots.gate?.complete(Unit)

        stopped.await()
        assertFalse(over.await())
        assertEquals(1, slots.built.size)
        assertTrue(first.closed)
        assertFalse(slots.slot.startOver(first.generation, slots::build))
    }

    @Test
    fun `a start over asked by a replaced core is stale`() = runTest {
        val slots = Slots()
        val first = checkNotNull(slots.slot.current)
        assertTrue(slots.slot.startOver(first.generation, slots::build))
        val second = checkNotNull(slots.slot.current)

        assertFalse(slots.slot.startOver(first.generation, slots::build))
        assertEquals(second, slots.slot.current)
        assertEquals(listOf(second), slots.running())
    }

    @Test
    fun `changes carry the core a start over built`() = runTest {
        val slots = Slots()
        val first = checkNotNull(slots.slot.current)
        assertEquals(first, slots.slot.changes.first())

        slots.slot.startOver(first.generation, slots::build)

        assertEquals(2, slots.slot.changes.first().generation)
    }

    @Test
    fun `open builds once and nothing after stop`() = runTest {
        val closed = mutableListOf<Fake>()
        val slot = CoreSlot<Fake>(close = { closed += it }, erase = {})
        assertNull(slot.current)

        val opened = checkNotNull(slot.open(::Fake))
        assertEquals(opened, slot.current)
        assertNull(slot.open(::Fake))

        slot.stop()
        assertEquals(listOf(opened), closed)
        assertNull(slot.open(::Fake))
    }

    @Test
    fun `the first build and a start over run off the calling thread`() = runTest {
        val builder = Executors.newSingleThreadExecutor { Thread(it, "slot-builder") }
        try {
            val threads = mutableListOf<String>()
            val slot = CoreSlot<Fake>(close = {}, erase = {}, builds = builder.asCoroutineDispatcher())
            val build = { generation: Int -> Fake(generation).also { threads += Thread.currentThread().name.substringBefore(" @") } }

            val opened = checkNotNull(slot.open(build))
            slot.startOver(opened.generation, build)

            assertEquals(listOf("slot-builder", "slot-builder"), threads)
        } finally {
            builder.shutdown()
        }
    }

    @Test
    fun `a start over the first core asks for while it is still built is not lost`() = runTest {
        val slots = Slots(first = null)
        val asked = mutableListOf<Deferred<Boolean>>()

        slots.slot.open { generation ->
            slots.build(generation).also {
                asked += async(start = CoroutineStart.UNDISPATCHED) { slots.slot.startOver(generation, slots::build) }
            }
        }

        assertTrue(asked.single().await(), "the account the device left stays, and nothing asks to drop it again")
        assertEquals(1, slots.erased)
        assertEquals(2, slots.slot.current?.generation)
    }

    @Test
    fun `a start over the next core asks for while it is still built is not lost`() = runTest {
        val slots = Slots()
        val asked = mutableListOf<Deferred<Boolean>>()

        slots.slot.startOver(1) { generation ->
            slots.build(generation).also {
                asked += async(start = CoroutineStart.UNDISPATCHED) { slots.slot.startOver(generation, slots::build) }
            }
        }

        assertTrue(asked.single().await())
        assertEquals(3, slots.slot.current?.generation)
        assertEquals(listOf(slots.slot.current), slots.running())
    }

    @Test
    fun `await returns the core opened after the caller started waiting`() = runTest {
        val slot = CoreSlot<Fake>(close = {}, erase = {})
        val waiting = async { slot.await() }
        runCurrent()
        assertFalse(waiting.isCompleted)

        val opened = checkNotNull(slot.open(::Fake))

        assertEquals(opened, waiting.await())
    }
}
