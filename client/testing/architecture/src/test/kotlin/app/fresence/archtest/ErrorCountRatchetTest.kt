package app.fresence.archtest

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ErrorCountRatchetTest {
    @Test
    fun errorLevelCallsDoNotGrow() {
        val counts = logFiles().associate { it.path to errorCalls(it.readText()) }.filterValues { it > 0 }
        val total = counts.values.sum()

        assertTrue(
            total <= ERROR_CALLS,
            "error level calls: $total, ceiling $ERROR_CALLS; error is for bugs and data loss, anything else is warn: $counts",
        )
    }

    @Test
    fun everyWayToTheErrorLevelIsCounted() {
        val lines = listOf(
            """log.error("x_failed", cause = e)""",
            """env.log?.error("x_failed")""",
            """ProcessLog.error("x_failed")""",
            """platform.logError("x_failed", "code" to code)""",
            """runner.runQuietly(KEY, "x_failed", logError) { mark() }""",
            """runQuietly(KEY, "x_failed", platform::logError) { mark() }""",
            """LocalLogError.current.clipPlaybackFailed(file, e)""",
        )

        lines.forEach { assertEquals(1, errorCalls(it), it) }
    }

    @Test
    fun aDeclarationAPreconditionAndAWarnAreNotCounted() {
        val lines = listOf(
            """error("x_failed")""",
            """kotlin.error("x_failed")""",
            """log.warn("x_failed")""",
            """override fun logError(event: String, cause: Throwable?) = Unit""",
            """internal fun <T> Runner.runQuietly(key: String, log: LogError) = Unit""",
            """runner.runQuietly(KEY, "x_failed", platform::logWarn) { save() }""",
            """fun LogError.clipPlaybackFailed(file: String, error: Throwable) = Unit""",
            """logWarn.clipPlaybackFailed(file, e)""",
        )

        lines.forEach { assertEquals(0, errorCalls(it), it) }
    }
}

private const val ERROR_CALLS = 64

private val DIRECT_ERROR = Regex("""\b\w*[lL]og\w*\??\s*\.error\(|(?<!\bfun )\blogError\(""")
private val QUIET_RUN = Regex("""(?<!\bRunner\.)\brunQuietly\(""")
private val CLIP_FAILURE_PAST_WARN = Regex("""(?<!\blogWarn)(?<!\bfun LogError)\.clipPlaybackFailed\(""")
private val WARN_SINK = Regex("""\b(?:logWarn|LocalLogWarn)\b""")

private fun errorCalls(text: String): Int = DIRECT_ERROR.findAll(text).count() +
    QUIET_RUN.findAll(text).count { !WARN_SINK.containsMatchIn(argumentsAt(text, it.range.last + 1)) } +
    CLIP_FAILURE_PAST_WARN.findAll(text).count()
