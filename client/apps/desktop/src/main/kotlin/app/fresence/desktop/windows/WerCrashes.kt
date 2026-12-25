package app.fresence.desktop.windows

import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import io.sentry.protocol.Mechanism
import io.sentry.protocol.SentryException
import io.sentry.protocol.SentryStackFrame
import io.sentry.protocol.SentryStackTrace
import java.io.File
import java.util.Date

private const val FLUSH_TIMEOUT_MS = 10_000L
private const val MAX_REPORTS_PER_START = 5
private const val SENT_REPORTS_FILE = "wer-sent.txt"
private const val REPORT_FILE = "Report.wer"
private const val CRASH_FOLDER_PREFIX = "AppCrash_Fresence.exe_"
private const val DESKTOP_APP_PATH_SUFFIX = "\\desktop\\Fresence.exe"
private const val FILETIME_TICKS_PER_MS = 10_000L
private const val FILETIME_EPOCH_OFFSET_MS = 11_644_473_600_000L

private val werFolders = listOf("ReportArchive", "ReportQueue")
private const val APP_CRASH = "APPCRASH"

// Sig[n].Name is localized by Windows, while the APPCRASH signature order is fixed.
private enum class AppCrashSig { APP_NAME, APP_VERSION, APP_TIMESTAMP, MODULE_NAME, MODULE_VERSION, MODULE_TIMESTAMP, EXCEPTION_CODE, EXCEPTION_OFFSET }

private val exceptionNames = mapOf(
    "c0000005" to "EXCEPTION_ACCESS_VIOLATION",
    "c0000374" to "STATUS_HEAP_CORRUPTION",
)

internal fun reportWerCrashes(crashDir: File, roots: List<File> = werRoots()) {
    val sentFile = File(crashDir, SENT_REPORTS_FILE)
    val sent = sentFile.takeIf(File::exists)?.readLines().orEmpty().toSet()

    @Suppress("ktlint:standard:max-line-length")
    val pending = roots
        .flatMap { root ->
            root.listFiles { f -> f.isDirectory && f.name.startsWith(CRASH_FOLDER_PREFIX, ignoreCase = true) && f.name !in sent }.orEmpty().toList()
        }
        .mapNotNull { folder -> readWerReport(folder)?.let { folder to it } }
        .sortedByDescending { (folder, _) -> folder.lastModified() }
        .take(MAX_REPORTS_PER_START)
    if (pending.isEmpty()) return
    pending.forEach { (_, event) -> Sentry.captureEvent(event) }
    Sentry.flush(FLUSH_TIMEOUT_MS)
    crashDir.mkdirs()
    sentFile.appendText(pending.joinToString("") { (folder, _) -> folder.name + "\n" })
}

private fun werRoots(): List<File> = listOfNotNull(System.getenv("LOCALAPPDATA"), System.getenv("ProgramData")).flatMap { base ->
    werFolders.map { File(base, "Microsoft/Windows/WER/$it") }
}

private fun readWerReport(folder: File): SentryEvent? = runCatching { werCrashEvent(decodeWerReport(File(folder, REPORT_FILE).readBytes())) }.getOrNull()

internal fun decodeWerReport(bytes: ByteArray): String {
    fun starts(vararg prefix: Int) = bytes.size >= prefix.size && prefix.indices.all { bytes[it] == prefix[it].toByte() }
    return when {
        starts(0xFF, 0xFE) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        starts(0xFE, 0xFF) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        starts(0xEF, 0xBB, 0xBF) -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        else -> String(bytes, Charsets.UTF_8)
    }
}

internal fun werCrashEvent(report: String): SentryEvent? {
    val fields = report.lineSequence()
        .map { it.trim().split('=', limit = 2) }
        .filter { it.size == 2 }
        .associate { (key, value) -> key to value }
    if (fields["EventType"] != APP_CRASH) return null
    if (fields["AppPath"]?.endsWith(DESKTOP_APP_PATH_SUFFIX, ignoreCase = true) != true) return null
    fun sig(field: AppCrashSig) = fields["Sig[${field.ordinal}].Value"]
    val code = sig(AppCrashSig.EXCEPTION_CODE)?.lowercase()?.takeIf(String::isNotEmpty) ?: return null
    val offset = sig(AppCrashSig.EXCEPTION_OFFSET)?.trimStart('0')?.lowercase().orEmpty()
    return SentryEvent().apply {
        level = SentryLevel.FATAL
        release = sig(AppCrashSig.APP_VERSION)?.let(::releaseOf)
        fields["EventTime"]?.toLongOrNull()?.let { timestamp = Date(it / FILETIME_TICKS_PER_MS - FILETIME_EPOCH_OFFSET_MS) }
        exceptions = listOf(
            SentryException().apply {
                type = exceptionNames[code]?.let { "$it (0x$code)" } ?: "0x$code"
                mechanism = Mechanism().apply {
                    type = "windows_error_report"
                    isHandled = false
                }
                stacktrace = SentryStackTrace(
                    listOf(
                        SentryStackFrame().apply {
                            `package` = sig(AppCrashSig.MODULE_NAME)
                            function = "+0x" + offset.ifEmpty { "0" }
                            isInApp = false
                        },
                    ),
                )
            },
        )
    }
}

private fun releaseOf(version: String): String = if (version.count { it == '.' } == 3) version.removeSuffix(".0") else version
