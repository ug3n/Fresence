package app.fresence.client.runtime

import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SerialTest {
    @Test
    fun `a section entered inside another one fails at once and names both groups`() = runTest {
        val serial = Serial()
        val error = assertFailsWith<IllegalStateException> {
            withTimeout(1000) { serial.run("aa") { serial.run("bb") { } } }
        }
        assertTrue("aa" in error.message.orEmpty() && "bb" in error.message.orEmpty())
    }

    @Test
    fun `sections of separate callers run one after another`() = runTest {
        val serial = Serial()
        val order = mutableListOf<Int>()
        serial.run("aa") { order += 1 }
        serial.run("bb") { order += 2 }
        assertEquals(listOf(1, 2), order)
    }
}
