package app.fresence.client.collect

import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private val start = Instant.parse("2026-10-02T12:00:00Z")

private fun track(positionMs: Long, at: Instant, playing: Boolean = true, title: String = "Song") = Media(
    kind = MediaKind.MEDIA_KIND_MUSIC,
    playing = playing,
    title = title,
    player = "player",
    position = java.time.Duration.ofMillis(positionMs),
    position_at = at.toJavaInstant(),
)

class SteadyPositionTest {
    @Test
    fun `a report on the extrapolated position keeps the previous one`() {
        val steady = SteadyPosition()
        val first = steady.settle(track(10_000, start), speed = 1f)

        assertEquals(first, steady.settle(track(40_500, start + 30.seconds), speed = 1f))
    }

    @Test
    fun `small drift accumulates against the kept position until it passes the tolerance`() {
        val steady = SteadyPosition()
        val first = steady.settle(track(10_000, start), speed = 1f)
        assertEquals(first, steady.settle(track(21_500, start + 10.seconds), speed = 1f))

        val drifted = track(33_000, start + 20.seconds)
        assertEquals(drifted, steady.settle(drifted, speed = 1f))
    }

    @Test
    fun `a seek publishes the new position`() {
        val steady = SteadyPosition()
        steady.settle(track(10_000, start), speed = 1f)

        val seeked = track(90_000, start + 5.seconds)
        assertEquals(seeked, steady.settle(seeked, speed = 1f))
    }

    @Test
    fun `a paused track keeps its position only while it stays put`() {
        val steady = SteadyPosition()
        val paused = steady.settle(track(10_000, start, playing = false), speed = 1f)
        assertEquals(paused, steady.settle(track(10_000, start + 60.seconds, playing = false), speed = 1f))

        val moved = track(20_000, start + 70.seconds, playing = false)
        assertEquals(moved, steady.settle(moved, speed = 1f))
    }

    @Test
    fun `pausing publishes the new state`() {
        val steady = SteadyPosition()
        steady.settle(track(10_000, start), speed = 1f)

        val paused = track(15_000, start + 5.seconds, playing = false)
        assertEquals(paused, steady.settle(paused, speed = 1f))
    }

    @Test
    fun `a speed change publishes the new position`() {
        val steady = SteadyPosition()
        steady.settle(track(10_000, start), speed = 1f)

        val faster = track(15_000, start + 5.seconds)
        assertEquals(faster, steady.settle(faster, speed = 2f))
    }

    @Test
    fun `the position extrapolates at the playback speed`() {
        val steady = SteadyPosition()
        val first = steady.settle(track(10_000, start), speed = 2f)

        assertEquals(first, steady.settle(track(30_000, start + 10.seconds), speed = 2f))
    }

    @Test
    fun `another track publishes its own position`() {
        val steady = SteadyPosition()
        steady.settle(track(10_000, start), speed = 1f)

        val next = track(15_000, start + 5.seconds, title = "Next song")
        assertEquals(next, steady.settle(next, speed = 1f))
    }
}
