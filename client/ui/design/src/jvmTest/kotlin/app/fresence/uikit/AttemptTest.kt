package app.fresence.uikit

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class AttemptTest {
    @Test
    fun aBrowserErrorFailsTheActionInsteadOfBreakingTheApp() = runTest {
        val thrownByJs = object : Throwable("Cannot read properties of undefined") {}

        assertSame(thrownByJs, attempt { throw thrownByJs }.exceptionOrNull())
    }

    @Test
    fun anErrorStillEscapes() = runTest {
        assertFailsWith<AssertionError> { attempt { throw AssertionError() } }
    }
}
