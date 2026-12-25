package app.fresence.desktop

import app.fresence.client.runtime.Logger
import app.fresence.desktop.os.HostOs
import app.fresence.desktop.os.osCapabilities
import app.fresence.ui.feedback.LogFile
import app.fresence.ui.feedback.LogLevel
import app.fresence.ui.feedback.LogReports
import app.fresence.ui.feedback.LogSession
import app.fresence.ui.feedback.levelledLine
import app.fresence.ui.feedback.scrub
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.PrintStream
import java.nio.file.Path
import java.time.Instant

private const val DESKTOP_LOG_ROTATE_BYTES = 5L shl 20
private const val LINE_BYTES_CAP = 1 shl 16

internal fun desktopLogPath(): Path = runtimeDir(APP_DIR).resolve("desktop.log")

internal fun desktopLogSession(): LogSession = LogSession(
    version = System.getProperty("fresence.release") ?: "dev",
    os = "${HostOs.current.label} ${System.getProperty("os.version")} ${System.getProperty("os.arch")}",
    device = osCapabilities.machine.model()?.trim().orEmpty().ifEmpty { "unknown" },
)

// The Windows launcher has no console: without a file, stderr and uncaught stack traces go nowhere.
// Forwarded helper output and raw traces have no fields, so the stream itself is scrubbed.
internal fun captureOutput(file: Path?, release: Boolean = !DEBUG_LINES, rotateAt: Long = DESKTOP_LOG_ROTATE_BYTES, now: () -> Instant = Instant::now) {
    val redact: (String) -> String = if (release) { line -> scrub(line) } else { line -> line }
    if (file == null) {
        val console = System.err
        System.setErr(printingLines { console.println(redact(it)) })
    } else {
        val log = RotatingLog(file.toFile(), rotateAt)
        val out = printingLines { log.append("${now()} ${redact(it)}") }
        System.setOut(out)
        System.setErr(out)
    }
}

private fun printingLines(line: (String) -> Unit) = PrintStream(LineStream(line), true, Charsets.UTF_8)

private class LineStream(private val line: (String) -> Unit) : OutputStream() {
    private val pending = ByteArrayOutputStream()

    override fun write(b: Int) {
        val ends = b == '\n'.code
        if (!ends) pending.write(b)
        if (ends || pending.size() >= LINE_BYTES_CAP) {
            line(pending.toString(Charsets.UTF_8).removeSuffix("\r"))
            pending.reset()
        }
    }
}

private class RotatingLog(private val file: File, private val rotateAt: Long) {
    private val previous = File(file.path + ".1")
    private var out = open()

    fun append(line: String) {
        if (file.length() >= rotateAt) rotate()
        out.write("$line\n".toByteArray())
    }

    private fun rotate() {
        out.close()
        previous.delete()
        file.renameTo(previous)
        out = open()
    }

    private fun open(): FileOutputStream {
        file.parentFile.mkdirs()
        return FileOutputStream(file, true)
    }
}

internal fun printForUser(stream: PrintStream, sentence: String) = stream.println(sentence)

internal object ProcessLog : Logger {
    private val stderr = StderrLog()

    @Volatile private var sink: Logger = stderr

    fun attach(logger: Logger?) {
        sink = logger ?: stderr
    }

    override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = sink.debug(event, *fields, cause = cause)

    override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = sink.info(event, *fields, cause = cause)

    override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = sink.warn(event, *fields, cause = cause)

    override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = sink.error(event, *fields, cause = cause)
}

internal class StderrLog(private val debugLines: Boolean = DEBUG_LINES) : Logger {
    override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
        if (debugLines) print(LogLevel.DEBUG, event, fields, cause)
    }

    override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = print(LogLevel.INFO, event, fields, cause)

    override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = print(LogLevel.WARN, event, fields, cause)

    override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = print(LogLevel.ERROR, event, fields, cause)

    private fun print(level: LogLevel, event: String, fields: Array<out Pair<String, Any?>>, cause: Throwable?) =
        System.err.println(levelledLine(level, event, fields, cause, dev = debugLines))
}

internal fun logUncaughtExceptions(log: Logger) {
    val next = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        log.error("desktop_uncaught_exception", "at" to appFrameOf(error), cause = error)
        next?.uncaughtException(thread, error)
    }
}

private fun appFrameOf(error: Throwable): String? {
    val frames = generateSequence(error) { it.cause }.last().stackTrace
    val frame = frames.firstOrNull { it.className.startsWith(APP_PACKAGE) } ?: frames.firstOrNull() ?: return null
    return "${frame.className}.${frame.methodName}:${frame.lineNumber}"
}

private const val APP_PACKAGE = "app.fresence."

internal class DesktopLogger(private val reports: LogReports, private val file: LogFile, private val debugLines: Boolean = DEBUG_LINES) : Logger {
    override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
        if (debugLines) log(LogLevel.DEBUG, event, fields, cause)
    }

    override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = log(LogLevel.INFO, event, fields, cause)

    override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = log(LogLevel.WARN, event, fields, cause)

    override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
        log(LogLevel.ERROR, event, fields, cause)
        reports.report(event, fields, cause)
    }

    private fun log(level: LogLevel, event: String, fields: Array<out Pair<String, Any?>>, cause: Throwable?) {
        System.err.println(levelledLine(level, event, fields, cause, dev = debugLines))
        file.append(level, event, fields, cause)
    }
}
