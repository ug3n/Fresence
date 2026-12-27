package app.fresence.client

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class SlowFrameLogTest {
    private val log = RecordingLog("frames")
    private var nowMs = 1_000L
    private var accessibility = false
    private val frames = SlowFrameLog(log, { nowMs }, { accessibility }, listOf("screen", "expanded_cards", "tiles", "animated_tiles", "action"))

    private fun frames(count: Int, durationMs: Long) = repeat(count) { frames.onFrame(durationMs, emptyMap()) }

    private fun slowFrames(count: Int, durationMs: Long = SLOW_FRAME_MS) = frames(count, durationMs)

    private fun endMinute() {
        nowMs += 1.minutes.inWholeMilliseconds
        frames.onFrame(1, emptyMap())
    }

    @Test
    fun `the threshold is four missed vsyncs at 60 Hz`() {
        assertEquals(64L, SLOW_FRAME_MS)
    }

    @Test
    fun `frames below the threshold are not logged`() {
        frames.onFrame(SLOW_FRAME_MS - 1, emptyMap())
        assertFalse(log.has(SLOW_FRAME_EVENT))
    }

    @Test
    fun `a frame at the threshold is logged with its duration and markers`() {
        frames.onFrame(SLOW_FRAME_MS, mapOf("screen" to "room", "tiles" to "9", "action" to "scroll", "unrelated" to "x"))
        assertEquals(
            listOf(mapOf("duration_ms" to SLOW_FRAME_MS, "accessibility" to false, "screen" to "room", "tiles" to "9", "action" to "scroll")),
            log.fields(SLOW_FRAME_EVENT),
        )
    }

    @Test
    fun `markers that are not set are left out`() {
        frames.onFrame(350, mapOf("expanded_cards" to "0"))
        assertEquals(mapOf("duration_ms" to 350L, "accessibility" to false, "expanded_cards" to "0"), log.fields(SLOW_FRAME_EVENT).single())
    }

    @Test
    fun `a slow frame names the phase that took the most of it`() {
        val phases = FramePhases()
        phases.add(startNanos = 1_000_000_000, totalNanos = 90_000_000, mapOf("layout" to 12_000_000, "draw" to 61_000_000, "gpu" to 9_000_000))
        frames.onFrame(90, emptyMap(), phases.longestAt(1_000_000_000))
        assertEquals(mapOf("duration_ms" to 90L, "accessibility" to false, "phase" to "draw", "phase_ms" to 61L), log.fields(SLOW_FRAME_EVENT).single())
    }

    @Test
    fun `a frame held up by the one before it finds its own phases`() {
        val phases = FramePhases()
        phases.add(startNanos = 0, totalNanos = 100_000_000, mapOf("animation" to 80_000_000))
        phases.add(startNanos = 16_000_000, totalNanos = 170_000_000, mapOf("sync" to 70_000_000))
        assertEquals("sync", phases.longestAt(100_000_000)?.name)
    }

    @Test
    fun `a frame whose phases were dropped does not get those of another`() {
        val phases = FramePhases()
        phases.add(startNanos = 0, totalNanos = 100_000_000, mapOf("draw" to 80_000_000))
        assertEquals(null, phases.longestAt(500_000_000))
    }

    @Test
    fun `an enabled accessibility service is marked on events and the summary`() {
        accessibility = true
        slowFrames(1)
        frames.flushWindow()
        assertEquals(true, log.fields(SLOW_FRAME_EVENT).single()["accessibility"])
        assertEquals(true, log.fields(SLOW_FRAME_SUMMARY_EVENT).single()["accessibility"])
    }

    @Test
    fun `events beyond the limit in a minute are held back`() {
        slowFrames(MAX_SLOW_FRAME_EVENTS_PER_MINUTE)
        frames.onFrame(900, emptyMap())
        frames.onFrame(450, emptyMap())
        assertEquals(MAX_SLOW_FRAME_EVENTS_PER_MINUTE, log.count(SLOW_FRAME_EVENT))
        assertFalse(log.has(SLOW_FRAME_SUMMARY_EVENT))
    }

    @Test
    fun `the summary is written when the minute is over`() {
        frames(90, 8)
        frames(5, 20)
        frames(3, 40)
        frames.onFrame(900, emptyMap())
        frames.onFrame(450, emptyMap())
        endMinute()
        assertEquals(
            mapOf<String, Any?>("frames" to 100, "over_16" to 10, "over_33" to 5, "p95_ms" to 20, "count" to 2, "max_ms" to 900L, "accessibility" to false),
            log.fields(SLOW_FRAME_SUMMARY_EVENT).single(),
        )
    }

    @Test
    fun `the summary counts slow frames that were logged as events too`() {
        slowFrames(MAX_SLOW_FRAME_EVENTS_PER_MINUTE + 3, durationMs = 300)
        frames.flushWindow()
        val summary = log.fields(SLOW_FRAME_SUMMARY_EVENT).single()
        assertEquals(MAX_SLOW_FRAME_EVENTS_PER_MINUTE + 3, summary["count"])
        assertEquals(300L, summary["max_ms"])
    }

    @Test
    fun `the 95th percentile is taken over all frames of the minute`() {
        frames(94, 8)
        frames(6, 50)
        frames.flushWindow()
        assertEquals(50, log.fields(SLOW_FRAME_SUMMARY_EVENT).single()["p95_ms"])
    }

    @Test
    fun `a frame of exactly one vsync is not counted as missed`() {
        frames(10, MISSED_ONE_VSYNC_MS)
        frames.flushWindow()
        assertFalse(log.has(SLOW_FRAME_SUMMARY_EVENT))
    }

    @Test
    fun `a quiet minute writes no summary`() {
        frames(120, 10)
        endMinute()
        frames.flushWindow()
        assertFalse(log.has(SLOW_FRAME_SUMMARY_EVENT))
    }

    @Test
    fun `a minute with only short hitches gets a summary without events`() {
        frames(100, 8)
        frames(4, 25)
        frames.flushWindow()
        assertFalse(log.has(SLOW_FRAME_EVENT))
        assertEquals(
            mapOf<String, Any?>("frames" to 104, "over_16" to 4, "over_33" to 0, "p95_ms" to 8, "count" to 0, "max_ms" to 25L, "accessibility" to false),
            log.fields(SLOW_FRAME_SUMMARY_EVENT).single(),
        )
    }

    @Test
    fun `a new minute allows new events and starts the histogram over`() {
        slowFrames(MAX_SLOW_FRAME_EVENTS_PER_MINUTE)
        nowMs += 1.minutes.inWholeMilliseconds
        slowFrames(MAX_SLOW_FRAME_EVENTS_PER_MINUTE)
        frames.flushWindow()
        assertEquals(2 * MAX_SLOW_FRAME_EVENTS_PER_MINUTE, log.count(SLOW_FRAME_EVENT))
        assertEquals(listOf(MAX_SLOW_FRAME_EVENTS_PER_MINUTE, MAX_SLOW_FRAME_EVENTS_PER_MINUTE), log.fields(SLOW_FRAME_SUMMARY_EVENT).map { it["frames"] })
    }

    @Test
    fun `the window does not slide while it is still open`() {
        slowFrames(MAX_SLOW_FRAME_EVENTS_PER_MINUTE)
        nowMs += 59.seconds.inWholeMilliseconds
        slowFrames(1)
        assertEquals(MAX_SLOW_FRAME_EVENTS_PER_MINUTE, log.count(SLOW_FRAME_EVENT))
    }

    @Test
    fun `flush writes the pending summary once`() {
        slowFrames(3, durationMs = 300)
        frames.flushWindow()
        frames.flushWindow()
        assertEquals(1, log.count(SLOW_FRAME_SUMMARY_EVENT))
    }
}
