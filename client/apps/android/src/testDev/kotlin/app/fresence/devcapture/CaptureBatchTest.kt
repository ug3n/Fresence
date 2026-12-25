package app.fresence.devcapture

import app.fresence.devreport.Delivery
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

private class Posted(val batch: String, val number: Int, val total: Int, val payload: String)

private class Wire(private val outcome: (String) -> Delivery = { Delivery.Delivered }) {
    val posted = mutableListOf<Posted>()

    suspend fun post(batch: String, capture: Capture<String>, total: Int): Delivery {
        posted += Posted(batch, capture.number, total, capture.payload)
        return outcome(capture.payload)
    }
}

class CaptureBatchTest {
    private var ids = 0
    private val batch = CaptureBatch<String> { "batch-${++ids}" }

    private fun fill(count: Int) = repeat(count) { batch.add("c${it + 1}") }

    @Test
    fun `three captures fit and the fourth is refused without replacing any`() {
        assertEquals(Added.Accepted(1), batch.add("c1"))
        assertEquals(Added.Accepted(2), batch.add("c2"))
        assertEquals(Added.Accepted(3), batch.add("c3"))
        assertEquals(Added.Full, batch.add("c4"))
        assertEquals(listOf("c1", "c2", "c3"), batch.state.value.pending.map { it.payload })
    }

    @Test
    fun `captures are numbered from one in the order they were taken`() {
        fill(3)
        assertEquals(listOf(1, 2, 3), batch.state.value.pending.map { it.number })
    }

    @Test
    fun `dropping hands back every pending capture and opens a fresh batch that takes three again`() {
        fill(3)
        val before = batch.state.value.id
        assertEquals(listOf("c1", "c2", "c3"), batch.drop())
        assertNotEquals(before, batch.state.value.id)
        assertEquals(emptyList(), batch.state.value.pending)
        fill(3)
        assertEquals(3, batch.state.value.pending.size)
    }

    @Test
    fun `sending posts each capture once with the batch id, its number and the batch size`() = runBlocking {
        fill(3)
        val id = batch.state.value.id
        val wire = Wire()
        assertEquals(Sent.Delivered, batch.send(wire::post))
        assertEquals(listOf("c1", "c2", "c3"), wire.posted.map { it.payload })
        assertEquals(listOf(1, 2, 3), wire.posted.map { it.number })
        assertEquals(listOf(3, 3, 3), wire.posted.map { it.total })
        assertEquals(setOf(id), wire.posted.map { it.batch }.toSet())
    }

    @Test
    fun `the batch size sent is the number of captures taken, not three`() = runBlocking {
        fill(2)
        val wire = Wire()
        batch.send(wire::post)
        assertEquals(listOf(2, 2), wire.posted.map { it.total })
    }

    @Test
    fun `a delivered batch is gone and the next shake starts a new one`() = runBlocking {
        fill(2)
        val before = batch.state.value.id
        batch.send(Wire()::post)
        assertEquals(emptyList(), batch.state.value.pending)
        assertNotEquals(before, batch.state.value.id)
        assertEquals(Added.Accepted(1), batch.add("next"))
    }

    @Test
    fun `an offline send keeps every capture and the retry posts the same batch, numbers and size`() = runBlocking {
        fill(3)
        val id = batch.state.value.id
        assertEquals(Sent.Offline, batch.send(Wire { Delivery.Waiting }::post))
        assertEquals(3, batch.state.value.pending.size)
        assertEquals(true, batch.state.value.failed)
        assertEquals(false, batch.state.value.sending)

        val retry = Wire()
        assertEquals(Sent.Delivered, batch.send(retry::post))
        assertEquals(listOf(1, 2, 3), retry.posted.map { it.number })
        assertEquals(setOf(id), retry.posted.map { it.batch }.toSet())
        assertEquals(setOf(3), retry.posted.map { it.total }.toSet())
    }

    @Test
    fun `a send that fails midway keeps only the undelivered captures with their original numbers`() = runBlocking {
        fill(3)
        assertEquals(Sent.Offline, batch.send(Wire { if (it == "c2") Delivery.Waiting else Delivery.Delivered }::post))
        assertEquals(listOf("c2", "c3"), batch.state.value.pending.map { it.payload })
        val retry = Wire()
        batch.send(retry::post)
        assertEquals(listOf(2, 3), retry.posted.map { it.number })
        assertEquals(listOf(3, 3), retry.posted.map { it.total })
    }

    @Test
    fun `after a send was tried the batch takes no more captures so the numbering stays valid`() = runBlocking {
        fill(2)
        batch.send(Wire { Delivery.Waiting }::post)
        assertEquals(Added.Full, batch.add("late"))
    }

    @Test
    fun `a rejected capture is dropped and the rest still go out`() = runBlocking {
        fill(3)
        val wire = Wire { if (it == "c2") Delivery.Rejected(400) else Delivery.Delivered }
        assertEquals(Sent.Rejected(1), batch.send(wire::post))
        assertEquals(listOf("c1", "c2", "c3"), wire.posted.map { it.payload })
        assertEquals(emptyList(), batch.state.value.pending)
    }

    @Test
    fun `a post that throws leaves the batch retryable instead of stuck sending`() = runBlocking {
        fill(2)
        val failure = runCatching { batch.send { _, _, _ -> error("disk full") } }.exceptionOrNull()
        assertIs<IllegalStateException>(failure)
        assertEquals(false, batch.state.value.sending)
        assertEquals(2, batch.state.value.pending.size)
        assertEquals(Sent.Delivered, batch.send(Wire()::post))
    }

    @Test
    fun `a shake or a drop while sending changes nothing`() = runBlocking {
        fill(2)
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val sending = launch {
            batch.send { _, _, _ ->
                started.complete(Unit)
                gate.await()
                Delivery.Delivered
            }
        }
        started.await()
        assertEquals(Added.Busy, batch.add("during"))
        assertNull(batch.drop())
        assertEquals(Sent.Nothing, batch.send(Wire()::post))
        gate.complete(Unit)
        sending.join()
        assertEquals(emptyList(), batch.state.value.pending)
    }

    @Test
    fun `sending an empty batch does nothing`() = runBlocking {
        assertEquals(Sent.Nothing, batch.send(Wire()::post))
    }
}
