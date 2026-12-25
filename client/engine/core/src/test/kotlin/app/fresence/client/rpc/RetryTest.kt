package app.fresence.client.rpc

import app.fresence.model.ClientError
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RetryTest {
    @Test
    fun `a conflict is retried with the attempt number until it goes through`() = runTest {
        val attempts = mutableListOf<Int>()

        val result = retryConflicts { attempt ->
            attempts += attempt
            if (attempt < 3) throw ClientError.Failed(REASON_CONFLICT)
            "stored"
        }

        assertEquals("stored", result)
        assertEquals(listOf(0, 1, 2, 3), attempts)
    }

    @Test
    fun `five conflicts in a row are a conflict`() = runTest {
        var calls = 0

        val error = assertFailsWith<ClientError.Failed> {
            retryConflicts<Unit> {
                calls++
                throw ClientError.Failed(REASON_CONFLICT)
            }
        }

        assertEquals(ClientError.Failed(REASON_CONFLICT), error)
        assertEquals(CONFLICT_TRIES, calls)
    }

    @Test
    fun `other errors are not retried`() = runTest {
        var calls = 0

        assertFailsWith<ClientError.NotAllowed> {
            retryConflicts<Unit> {
                calls++
                throw ClientError.NotAllowed("not_admin")
            }
        }
        assertFailsWith<ClientError.Failed> {
            retryConflicts<Unit> {
                calls++
                throw ClientError.Failed("internal")
            }
        }

        assertEquals(2, calls)
    }
}
