package app.fresence.desktop

import app.fresence.ui.feedback.ReportConsent
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import io.sentry.protocol.Mechanism
import io.sentry.protocol.SentryException
import io.sentry.protocol.SentryStackFrame
import io.sentry.protocol.SentryStackTrace
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.Date

private const val FLUSH_TIMEOUT_MS = 10_000L
private const val APP_PACKAGE = "app.fresence."
private const val KEPT_SENT_LOGS = 5
private const val SENT_SUFFIX = ".sent"

private val crashTypeLine = Regex("""^#\s+(\w+(?: \w+)*) \((?:0x[0-9a-fA-F]+\) at pc=|[\w.]+:\d+\))""")
private val nativeFrame = Regex("""^[CV]\s+\[([^\]]+?)(\+0x[0-9a-fA-F]+)?](?:\s+([^+\s]+))?""")
private val javaFrame = Regex("""^[jJ]\s""")
private val interpretedFrame = Regex("""^j\s+([\w$.<>]+)\(""")
private val compiledFrame = Regex("""^J\s+\d+%?\s+(?:\S+\s+)*?([\w$.<>]+)\(""")
private val stubFrame = Regex("""^v\s+(\S+)""")

// The configured dir sits beside the app-image, which a system package keeps read-only in /opt.
internal fun writableCrashDir(configured: File, env: (String) -> String?, home: String): File {
    if (configured.mkdirs() || configured.isDirectory && configured.canWrite()) return configured
    val state = env("XDG_STATE_HOME")?.takeIf { it.isNotBlank() } ?: "$home/.local/state"
    return File(state, "fresence/crashes")
}

internal fun reportConsent(training: Boolean, file: Path): ReportConsent = if (training) {
    ReportConsent().apply { set(false) }
} else {
    storedReportConsent(file)
}

internal fun storedReportConsent(file: Path): ReportConsent = ReportConsent(
    since = file.takeIf(Files::exists)?.let { Files.readString(it).trim().toLongOrNull() } ?: 0,
    save = {
        Files.createDirectories(file.parent)
        Files.writeString(file, it.toString())
    },
)

internal fun reportJvmCrashes(dir: File) {
    dir.mkdirs()
    val logs = dir.listFiles { f -> f.name.startsWith("hs_err_pid") && f.name.endsWith(".log") }.orEmpty()
    if (logs.isEmpty()) return
    logs.forEach { log -> jvmCrashEvent(log.readText(), Date(log.lastModified()))?.let(Sentry::captureEvent) }
    Sentry.flush(FLUSH_TIMEOUT_MS)
    logs.forEach { it.renameTo(File(dir, it.name + SENT_SUFFIX)) }
    dir.listFiles { f -> f.name.endsWith(SENT_SUFFIX) }.orEmpty()
        .sortedByDescending(File::lastModified)
        .drop(KEPT_SENT_LOGS)
        .forEach(File::delete)
}

internal fun jvmCrashEvent(log: String, crashedAt: Date = Date()): SentryEvent? {
    val lines = log.lines()
    val crashType = lines.firstNotNullOfOrNull { crashTypeLine.find(it)?.groupValues?.get(1) } ?: return null
    val native = stackBlock(lines, "Native frames:").orEmpty()
    val frames = if (native.any(javaFrame::containsMatchIn)) native else native + stackBlock(lines, "Java frames:").orEmpty()
    return SentryEvent().apply {
        level = SentryLevel.FATAL
        timestamp = crashedAt
        exceptions = listOf(
            SentryException().apply {
                type = crashType
                mechanism = Mechanism().apply {
                    type = "jvm_crash"
                    isHandled = false
                }
                stacktrace = SentryStackTrace(frames.mapNotNull(::stackFrame).reversed())
            },
        )
    }
}

private fun stackBlock(lines: List<String>, header: String): List<String>? {
    val start = lines.indexOfFirst { it.startsWith(header) }
    if (start < 0) return null
    return lines.drop(start + 1).takeWhile { it.isNotBlank() }
}

private fun stackFrame(line: String): SentryStackFrame? {
    nativeFrame.find(line)?.let { m ->
        return SentryStackFrame().apply {
            `package` = m.groupValues[1]
            function = m.groupValues[3].ifEmpty { m.groupValues[2].ifEmpty { null } }
            isInApp = false
        }
    }
    val method = (interpretedFrame.find(line) ?: compiledFrame.find(line))?.groupValues?.get(1)
    if (method != null) {
        return SentryStackFrame().apply {
            module = method.substringBeforeLast('.')
            function = method.substringAfterLast('.')
            isInApp = method.startsWith(APP_PACKAGE)
        }
    }
    return stubFrame.find(line)?.let { m ->
        SentryStackFrame().apply {
            function = m.groupValues[1]
            isInApp = false
        }
    }
}
