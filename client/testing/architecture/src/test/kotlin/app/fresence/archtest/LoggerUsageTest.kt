package app.fresence.archtest

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LoggerUsageTest {
    @Test
    fun everyLoggerCallFollowsTheRules() {
        val files = logFiles()
        assertTrue(files.sumOf { logCalls(it.readText()).size } > MIN_CALLS, "the scan missed the logger calls")

        val broken = files.flatMap { file -> violations(file.name, file.readText()).map { "${file.path}: $it" } }

        assertEquals(emptyList(), broken)
    }

    @Test
    fun eachRuleRejectsItsViolation() {
        val scratch = mapOf(
            """log.warn("x_failed", "error" to e)""" to "exception under \"error\", pass it as cause",
            """log?.debug("x_failed", "detail" to e.message)""" to "exception text or class as a field, pass the exception as cause",
            """platform.logError("x_failed", "kind" to e::class.simpleName)""" to "exception text or class as a field, pass the exception as cause",
            """this("x_failed", arrayOf("kind" to e.javaClass.name), null)""" to "exception text or class as a field, pass the exception as cause",
            """report("X failed", emptyArray(), null)""" to "event name \"X failed\" is not snake_case",
            """logWarn("x-failed")""" to "event name \"x-failed\" is not snake_case",
            """println("x_failed")""" to "writes past the logger",
            """import android.util.Log""" to "writes past the logger",
            """e.printStackTrace()""" to "writes past the logger",
            """reports.report("x_failed", emptyArray())""" to "reports past its level",
        )

        scratch.forEach { (line, rule) -> assertEquals(listOf(rule), violations("Scratch.kt", line), line) }
    }

    @Test
    fun aCauseAndAPlainFieldPass() {
        val line = """env.log.error("x_failed", "file" to file.name, "reason" to reason.name.lowercase(), cause = e)"""

        assertEquals(emptyList(), violations("Scratch.kt", line))
    }
}

private const val MIN_CALLS = 200

private val DEVICE_OUTPUT = setOf(
    "AndroidLogger.kt",
    "DesktopLog.kt",
    "DevReport.kt",
    "SlowFrames.kt",
)
private val REPORTERS = setOf("AndroidLogger.kt", "DesktopLog.kt", "MediaIntake.kt", "MemoryWatch.kt", "EnergyReports.kt")

private val ERROR_KEY = Regex(""""error" to """)
private val EXCEPTION_VALUE = Regex(""""\w+" to [^,\n]*?(?:\.message\b|\bsimpleName\b|\bqualifiedName\b|\bjavaClass\b|::class\b)""")
private val EVENT_LITERAL = Regex("""^\s*"([^"]*)"""")
private val EVENT_NAME = Regex("[a-z][a-z0-9_]*")
private val PAST_THE_LOGGER = Regex("""\bprintln\(|\bandroid\.util\.Log\b|\bprintStackTrace\(""")
private val EXPLICIT_REPORT = Regex("""\breports\??\.report\(""")

private fun violations(file: String, text: String): List<String> {
    val calls = logCalls(text)
    val names = calls.mapNotNull { EVENT_LITERAL.find(it)?.groupValues?.get(1) }.filterNot(EVENT_NAME::matches)
    return listOfNotNull(
        "exception under \"error\", pass it as cause".takeIf { ERROR_KEY.containsMatchIn(text) },
        "exception text or class as a field, pass the exception as cause".takeIf { calls.any(EXCEPTION_VALUE::containsMatchIn) },
        "writes past the logger".takeIf { file !in DEVICE_OUTPUT && PAST_THE_LOGGER.containsMatchIn(text) },
        "reports past its level".takeIf { file !in REPORTERS && EXPLICIT_REPORT.containsMatchIn(text) },
    ) + names.map { "event name \"$it\" is not snake_case" }
}
