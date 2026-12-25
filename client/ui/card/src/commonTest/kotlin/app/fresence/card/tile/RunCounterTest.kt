package app.fresence.card.tile

import app.fresence.card.motion.RunCounter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RunCounterTest {
    private val changes = mutableListOf<Boolean>()
    private val counter = RunCounter { changes += it }

    @Test
    fun startsWithTheFirstUser() {
        counter.acquire()
        assertEquals(listOf(true), changes)
    }

    @Test
    fun secondUserDoesNotRestart() {
        counter.acquire()
        counter.acquire()
        assertEquals(listOf(true), changes)
    }

    @Test
    fun stopsOnlyWhenTheLastUserLeaves() {
        counter.acquire()
        counter.acquire()
        counter.release()
        assertEquals(listOf(true), changes)
        counter.release()
        assertEquals(listOf(true, false), changes)
    }

    @Test
    fun startsAgainAfterEveryoneLeft() {
        counter.acquire()
        counter.release()
        counter.acquire()
        assertEquals(listOf(true, false, true), changes)
    }

    @Test
    fun releaseWithoutUserIsABug() {
        assertFailsWith<IllegalStateException> { counter.release() }
    }
}
