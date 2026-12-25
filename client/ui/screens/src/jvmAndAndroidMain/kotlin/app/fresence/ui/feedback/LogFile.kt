package app.fresence.ui.feedback

import app.fresence.uikit.now
import java.io.File
import java.io.OutputStream
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

private const val CURRENT_NAME = "fresence.log"
private const val PREVIOUS_NAME = "fresence.log.1"
private const val ROTATE_AT_BYTES = 2L shl 20
private val SHARED_SPAN = 1.days

enum class LogLevel { DEBUG, INFO, WARN, ERROR }

/** What the first line of every log says about where it came from; [device] is a model, not an id. */
class LogSession(val version: String, val os: String, val device: String)

class LogFile(private val dir: File, private val session: LogSession, private val now: () -> Instant) {
    private val current = File(dir, CURRENT_NAME)
    private val previous = File(dir, PREVIOUS_NAME)
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "fresence-log").apply { isDaemon = true } }
    private var startedAt: Instant? = null
    private val limit = LogRateLimit()

    fun append(level: LogLevel, event: String, fields: Array<out Pair<String, Any?>>, cause: Throwable? = null) {
        if (level == LogLevel.DEBUG) return
        val at = now()
        val line = logLine(at, level, event, fields, cause)
        inBackground {
            limit.suppressedLines(at).forEach { write(at, it) }
            if (limit.admit(at, level, event)) write(at, line)
        }
    }

    fun export(to: OutputStream) {
        inBackground {
            val at = now()
            limit.suppressedLines(at, unfinished = true).forEach { write(at, it) }
        }
        writer.submit {
            val since = now() - SHARED_SPAN
            val out = to.bufferedWriter()
            val header = sessionLine(now())
            val sameSession = header.substringAfter(' ')
            out.appendLine(outbound(header))
            for (file in listOf(previous, current).filter { it.exists() }) {
                var shared = false
                file.forEachLine { line ->
                    if (!line.startsWith(CONTINUATION)) {
                        shared = lineTime(line)?.let { it >= since } == true && line.substringAfter(' ') != sameSession
                    }
                    if (shared) out.appendLine(outbound(line))
                }
            }
            out.flush()
        }.get()
    }

    private fun inBackground(block: () -> Unit) = writer.execute { runCatching(block) }

    private fun write(at: Instant, line: String) {
        val started = startedAt ?: current.takeIf { it.exists() }?.useLines { lines -> lines.firstOrNull()?.let(::lineTime) } ?: at
        if (at - started >= SHARED_SPAN || current.length() >= ROTATE_AT_BYTES) {
            previous.delete()
            current.renameTo(previous)
            startedAt = at
        } else {
            startedAt = started
        }
        dir.mkdirs()
        if (!current.exists()) current.appendText(sessionLine(at) + "\n")
        current.appendText(line + "\n")
    }

    private fun sessionLine(at: Instant): String =
        logLine(at, LogLevel.INFO, "session", arrayOf("version" to session.version, "os" to session.os, "device" to session.device))
}

private fun lineTime(line: String): Instant? = runCatching { Instant.parse(line.substringBefore(' ')) }.getOrNull()
