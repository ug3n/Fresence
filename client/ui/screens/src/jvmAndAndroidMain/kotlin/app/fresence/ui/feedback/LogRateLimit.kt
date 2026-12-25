package app.fresence.ui.feedback

import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

internal const val RATE_BURST = 30
private val RATE_INTERVAL = 1.minutes

/**
 * journald's RateLimitBurst per level and event: of one interval [RATE_BURST] lines pass, the rest are counted and told in
 * one record. `error` lines always pass. Not thread safe.
 */
internal class LogRateLimit {
    private class Window(val startedAt: Instant) {
        var passed = 0
        var suppressed = 0
    }

    private val windows = HashMap<Pair<LogLevel, String>, Window>()

    fun admit(at: Instant, level: LogLevel, event: String): Boolean {
        if (level == LogLevel.ERROR) return true
        val window = windows.getOrPut(level to event) { Window(at) }
        if (window.passed == RATE_BURST) {
            window.suppressed++
            return false
        }
        window.passed++
        return true
    }

    /** The records owed by the intervals that are over at [at], or by every interval with [unfinished]. */
    fun suppressedLines(at: Instant, unfinished: Boolean = false): List<String> {
        val lines = mutableListOf<String>()
        val entries = windows.entries.iterator()
        while (entries.hasNext()) {
            val (key, window) = entries.next()
            val over = (at - window.startedAt).absoluteValue >= RATE_INTERVAL
            if (!over && !unfinished) continue
            val (level, event) = key
            if (window.suppressed > 0) {
                lines += logLine(at, level, "log_suppressed", arrayOf("suppressed_event" to event, "suppressed" to window.suppressed))
                window.suppressed = 0
            }
            if (over) entries.remove()
        }
        return lines
    }
}
