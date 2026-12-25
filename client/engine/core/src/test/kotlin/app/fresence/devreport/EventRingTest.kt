package app.fresence.devreport

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private fun ms(value: Long) = value.milliseconds.inWholeNanoseconds

private fun s(value: Long) = value.seconds.inWholeNanoseconds

class EventRingTest {
    private val ring = EventRing()

    private fun touch(atMs: Long, phase: TouchPhase, pointer: Int = 0) = ReportEvent.Touch(ms(atMs), phase, pointer, 10f, 20f)

    @Test
    fun `events older than 20 seconds before the report are dropped`() {
        ring.record(ReportEvent.Route(s(1), "old"))
        ring.record(ReportEvent.Route(s(10), "kept"))
        ring.record(ReportEvent.Route(s(30), "newest"))
        assertEquals(listOf("kept", "newest"), ring.snapshot(s(30)).map { (it as ReportEvent.Route).route })
    }

    @Test
    fun `the buffer does not grow past the window while events keep coming`() {
        for (second in 0L..100L) ring.record(ReportEvent.Route(s(second), "r$second"))
        assertTrue(ring.snapshot(s(100)).size <= 21)
        assertEquals("r80", (ring.snapshot(s(100)).first() as ReportEvent.Route).route)
    }

    @Test
    fun `events that left the window are let go, not only hidden from the report`() {
        for (second in 0L..100L) ring.record(ReportEvent.Route(s(second), "r$second"))
        assertEquals(emptyList(), ring.snapshot(s(10)))
    }

    @Test
    fun `the report carries the last keyframe from before the window so replay can restore the start screen`() {
        ring.record(ReportEvent.Keyframe(s(1), mapOf("room" to "old")))
        ring.record(ReportEvent.Keyframe(s(5), mapOf("room" to "nora")))
        ring.record(ReportEvent.Route(s(40), "home"))
        ring.record(ReportEvent.Keyframe(s(50), mapOf("room" to "weekend")))
        val kept = ring.snapshot(s(50)).filterIsInstance<ReportEvent.Keyframe>()
        assertEquals(listOf("nora", "weekend"), kept.map { it.state.getValue("room") })
    }

    @Test
    fun `the keyframe before the window survives trimming while events keep coming`() {
        ring.record(ReportEvent.Keyframe(s(0), mapOf("room" to "nora", "viewer" to "a/b")))
        for (second in 1L..100L) ring.record(ReportEvent.Route(s(second), "r$second"))
        val first = ring.snapshot(s(100)).first() as ReportEvent.Keyframe
        assertEquals("a/b", first.state["viewer"])
    }

    @Test
    fun `state parts round trip through the mark text`() {
        val parts = mapOf("room" to "ab12", "scroll" to "1450", "viewer" to "own/post")
        assertEquals(parts, ReportState.parse(ReportState.encode(parts)))
        assertEquals("own" to "post", ReportState.viewerOf(parts))
        assertEquals(emptyMap(), ReportState.parse(null))
    }

    @Test
    fun `a 30 ms frame is kept with its markers`() {
        ring.record(ReportEvent.Frame(ms(1000), 30.0, mapOf("screen" to "room", "action" to "scroll")))
        val frame = ring.snapshot(ms(2000)).single() as ReportEvent.Frame
        assertEquals(30.0, frame.durMs)
        assertEquals(mapOf("screen" to "room", "action" to "scroll"), frame.marks)
    }

    @Test
    fun `kinds are ordered by time although frames arrive after the touches they follow`() {
        ring.record(touch(100, TouchPhase.DOWN))
        ring.record(ReportEvent.Focus(ms(120), app = false))
        ring.record(touch(300, TouchPhase.UP))
        ring.record(ReportEvent.Frame(ms(110), 31.2, emptyMap()))
        ring.record(ReportEvent.Log(ms(200), "line"))
        ring.record(ReportEvent.Action(ms(105), "scroll"))
        assertEquals(listOf(100L, 105L, 110L, 120L, 200L, 300L), ring.snapshot(ms(400)).map { it.tNs / ms(1) })
    }

    @Test
    fun `moves are kept at most every 16 ms per pointer`() {
        ring.record(touch(0, TouchPhase.DOWN))
        for (at in 1L..100L) ring.record(touch(at, TouchPhase.MOVE))
        val kept = ring.snapshot(ms(200)).filterIsInstance<ReportEvent.Touch>().filter { it.phase == TouchPhase.MOVE }
        assertEquals(listOf(1L, 17L, 33L, 49L, 65L, 81L, 97L), kept.map { it.tNs / ms(1) })
    }

    @Test
    fun `a second pointer is throttled on its own clock`() {
        ring.record(touch(0, TouchPhase.MOVE, pointer = 0))
        ring.record(touch(5, TouchPhase.MOVE, pointer = 1))
        ring.record(touch(8, TouchPhase.MOVE, pointer = 0))
        ring.record(touch(9, TouchPhase.MOVE, pointer = 1))
        assertEquals(listOf(0 to 0L, 1 to 5L), ring.snapshot(ms(100)).map { (it as ReportEvent.Touch).pointer to it.tNs / ms(1) })
    }

    @Test
    fun `down up and cancel are never throttled`() {
        ring.record(touch(0, TouchPhase.DOWN))
        ring.record(touch(1, TouchPhase.UP))
        ring.record(touch(2, TouchPhase.DOWN))
        ring.record(touch(3, TouchPhase.CANCEL))
        assertEquals(4, ring.snapshot(ms(10)).size)
    }

    @Test
    fun `a finger that goes down again gets its first move`() {
        ring.record(touch(0, TouchPhase.MOVE))
        ring.record(touch(2, TouchPhase.DOWN))
        ring.record(touch(4, TouchPhase.MOVE))
        assertEquals(3, ring.snapshot(ms(10)).size)
    }

    @Test
    fun `a log line written 3 seconds before the report lands 3 seconds before it on the monotonic clock`() {
        val log = "fresence 0.1.0 android 16 Google Pixel\n" +
            "2026-11-14T10:14:59.000Z info ui_frame_slow_summary frames=100\n" +
            "2026-11-14T10:13:00.000Z info too_old\n" +
            "not a line\n"
        val wall = java.time.Instant.parse("2026-11-14T10:15:02.000Z").toEpochMilli()
        val mono = s(81_000)
        val events = logEvents(log, wall, mono)
        assertEquals(listOf(mono - s(3)), events.map { it.tNs })
        assertEquals("2026-11-14T10:14:59.000Z info ui_frame_slow_summary frames=100", events.single().line)
    }

    @Test
    fun `a record with a stack is one log event`() {
        val record = "2026-11-14T10:14:59.000Z warn net_failed cause=java.io.IOException\n\tat app.fresence.Net.run(Net.kt:1)\n\tat lib.Io.read(Io.kt:2)"
        val wall = java.time.Instant.parse("2026-11-14T10:15:02.000Z").toEpochMilli()

        assertEquals(listOf(record), logEvents("$record\nnot a line\n", wall, s(81_000)).map { it.line })
    }

    @Test
    fun `events are written one json object per line with the contract keys`() {
        val lines = eventsJsonl(
            listOf(
                ReportEvent.Touch(1, TouchPhase.DOWN, 0, 512f, 1880.5f),
                ReportEvent.Route(2, "room"),
                ReportEvent.Action(3, "room_switch+scroll"),
                ReportEvent.Frame(4, 31.2, mapOf("screen" to "room", "action" to "scroll")),
                ReportEvent.Focus(5, app = false),
                ReportEvent.Log(6, "x"),
            ),
        ).trimEnd('\n').split('\n').map { Json.parseToJsonElement(it).jsonObject }
        assertEquals(
            listOf(
                """{"t_ns":1,"type":"touch","phase":"down","pointer":0,"x":512.0,"y":1880.5}""",
                """{"t_ns":2,"type":"route","route":"room"}""",
                """{"t_ns":3,"type":"action","action":"room_switch+scroll"}""",
                """{"t_ns":4,"type":"frame","dur_ms":31.2,"marks":{"screen":"room","action":"scroll"}}""",
                """{"t_ns":5,"type":"focus","app":false}""",
                """{"t_ns":6,"type":"log","line":"x"}""",
            ),
            lines.map { it.toString() },
        )
        assertEquals("room", lines[1]["route"]!!.jsonPrimitive.content)
    }
}
