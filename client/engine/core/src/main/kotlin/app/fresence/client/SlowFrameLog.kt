package app.fresence.client

import app.fresence.client.runtime.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlin.math.ceil
import kotlin.time.Duration.Companion.minutes

const val SLOW_FRAME_MS = 64L
const val MAX_SLOW_FRAME_EVENTS_PER_MINUTE = 5
const val MISSED_ONE_VSYNC_MS = 16L
const val MISSED_TWO_VSYNCS_MS = 33L
private const val P95 = 0.95
private const val MAX_BUCKET_MS = 1_000
private val WINDOW_MS = 1.minutes.inWholeMilliseconds

const val SLOW_FRAME_EVENT = "ui_frame_slow"
const val SLOW_FRAME_SUMMARY_EVENT = "ui_frame_slow_summary"

class SlowFrameLog(private val log: Logger, private val nowMs: () -> Long, private val accessibilityOn: () -> Boolean, private val markerKeys: List<String>) {
    private class Window(
        val startMs: Long? = null,
        val logged: Int = 0,
        val buckets: Map<Int, Int> = emptyMap(),
        val frames: Int = 0,
        val overOne: Int = 0,
        val overTwo: Int = 0,
        val slow: Int = 0,
        val maxMs: Long = 0,
        val summary: Window? = null,
        val emitFrame: Boolean = false,
    )

    private val window = MutableStateFlow(Window())

    fun onFrame(durationMs: Long, markers: Map<String, String>, longest: FramePhase? = null) {
        val now = nowMs()
        val settled = window.updateAndGet { previous ->
            val expired = previous.startMs?.let { now - it >= WINDOW_MS } == true
            val current = if (expired) Window() else previous
            val bucket = durationMs.coerceIn(0L, MAX_BUCKET_MS.toLong()).toInt()
            val emit = durationMs >= SLOW_FRAME_MS && current.logged < MAX_SLOW_FRAME_EVENTS_PER_MINUTE
            Window(
                startMs = current.startMs ?: now,
                logged = current.logged + if (emit) 1 else 0,
                buckets = current.buckets + (bucket to ((current.buckets[bucket] ?: 0) + 1)),
                frames = current.frames + 1,
                overOne = current.overOne + if (durationMs > MISSED_ONE_VSYNC_MS) 1 else 0,
                overTwo = current.overTwo + if (durationMs > MISSED_TWO_VSYNCS_MS) 1 else 0,
                slow = current.slow + if (durationMs >= SLOW_FRAME_MS) 1 else 0,
                maxMs = maxOf(current.maxMs, durationMs),
                summary = previous.takeIf { expired && it.overOne > 0 },
                emitFrame = emit,
            )
        }
        settled.summary?.let(::logSummary)
        if (settled.emitFrame) {
            log.info(
                "ui_frame_slow",
                "duration_ms" to durationMs,
                "accessibility" to accessibilityOn(),
                *longest?.let { arrayOf("phase" to it.name, "phase_ms" to it.ms) }.orEmpty(),
                *markerKeys.mapNotNull { key -> markers[key]?.let { key to it } }.toTypedArray(),
            )
        }
    }

    fun flushWindow() {
        window.updateAndGet { Window(summary = it.takeIf { current -> current.overOne > 0 }) }.summary?.let(::logSummary)
    }

    private fun logSummary(current: Window) {
        val rank = ceil(current.frames * P95).toInt()
        var seen = 0
        val percentile = current.buckets.toSortedMap().entries.first { (_, count) ->
            seen += count
            seen >= rank
        }.key
        log.info(
            "ui_frame_slow_summary",
            "frames" to current.frames,
            "over_16" to current.overOne,
            "over_33" to current.overTwo,
            "p95_ms" to percentile,
            "count" to current.slow,
            "max_ms" to current.maxMs,
            "accessibility" to accessibilityOn(),
        )
    }
}
