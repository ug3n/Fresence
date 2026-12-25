package app.fresence.archtest

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LogFieldsTest {
    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun everyLogFieldIsEitherReportedOrWithheld() {
        val fields = logFields()
        assertTrue(fields.containsAll(setOf("device_id", "private_mb", "camera", "away")), "the scan missed known fields: $fields")
        val unsorted = fields - reportedFields() - WITHHELD_FIELDS
        assertEquals(
            emptySet(),
            unsorted,
            "add each field to REPORTED_FIELDS in CrashReports.kt or, if it carries what the user shares, to WITHHELD_FIELDS in LogFieldsTest.kt",
        )
    }
}

private val WITHHELD_FIELDS = setOf("artist", "title", "user", "place", "command", "path", "dir", "socket", "app_id", "package", "id", "token", "tile")

private val crashReports = File(moduleDir("screens"), "src/jvmAndAndroidMain/kotlin/app/fresence/ui/feedback/CrashReports.kt")
private val LOG_FIELD = Regex(""""(\w+)" to """)
private val REPORTED_SET = Regex("""\bREPORTED_FIELDS = setOf\(""")
private val QUOTED = Regex(""""(\w+)"""")

private fun reportedFields(): Set<String> {
    val text = crashReports.readText()
    val start = (REPORTED_SET.find(text) ?: error("REPORTED_FIELDS not found in ${crashReports.absolutePath}")).range.last + 1
    return QUOTED.findAll(argumentsAt(text, start)).map { it.groupValues[1] }.toSet()
}

private fun logFields(): Set<String> = logFiles()
    .flatMap { logCalls(it.readText()) }
    .flatMap { call -> LOG_FIELD.findAll(call).map { it.groupValues[1] } }
    .toSet()
