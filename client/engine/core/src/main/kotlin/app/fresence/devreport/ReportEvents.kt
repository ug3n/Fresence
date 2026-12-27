package app.fresence.devreport

import fresence.content.v1.Element
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.format.DateTimeParseException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

val REPORT_WINDOW_NS = 20.seconds.inWholeNanoseconds
val REPORT_MOVE_GAP_NS = 16.milliseconds.inWholeNanoseconds
private const val NS_PER_MS = 1_000_000L
private val TRIM_EVERY_NS = 1.seconds.inWholeNanoseconds

enum class TouchPhase(val wire: String) { DOWN("down"), MOVE("move"), UP("up"), CANCEL("cancel") }

sealed interface ReportEvent {
    val tNs: Long

    data class Touch(override val tNs: Long, val phase: TouchPhase, val pointer: Int, val x: Float, val y: Float) : ReportEvent

    data class Route(override val tNs: Long, val route: String) : ReportEvent

    data class Action(override val tNs: Long, val action: String) : ReportEvent

    data class Frame(override val tNs: Long, val durMs: Double, val marks: Map<String, String>) : ReportEvent

    data class Focus(override val tNs: Long, val app: Boolean) : ReportEvent

    data class Log(override val tNs: Long, val line: String) : ReportEvent

    // Each one replaces the one before it with the same key: a report also carries the last from before its window.
    sealed interface Standing : ReportEvent {
        val key: String
    }

    data class Keyframe(override val tNs: Long, val state: Map<String, String>) : Standing {
        override val key get() = "keyframe"
    }

    data class Shown(override val tNs: Long, val shown: Boolean) : Standing {
        override val key get() = "shown"
    }

    data class Reading(override val tNs: Long, val wallMs: Long, val card: String, val element: String, val told: Map<String, Element>) : Standing {
        override val key get() = "reading $card $element"
    }
}

class EventRing(private val windowNs: Long = REPORT_WINDOW_NS, private val moveGapNs: Long = REPORT_MOVE_GAP_NS) {
    private val events = ArrayList<ReportEvent>()
    private val lastMove = HashMap<Int, Long>()
    private var newest = Long.MIN_VALUE
    private var trimmedAt: Long? = null

    fun record(event: ReportEvent) = synchronized(this) {
        if (event is ReportEvent.Touch && !keepTouch(event)) return@synchronized
        events += event
        newest = maxOf(newest, event.tNs)
        val last = trimmedAt
        if (last == null || newest - last >= TRIM_EVERY_NS) {
            val carried = standingAt(newest - windowNs)
            events.removeAll { event -> event.tNs < newest - windowNs && carried.none { it === event } }
            trimmedAt = newest
        }
    }

    fun snapshot(nowNs: Long): List<ReportEvent> = synchronized(this) {
        val from = nowNs - windowNs
        val inWindow = events.filter { it.tNs >= from && it.tNs <= nowNs }
        (standingAt(from) + inWindow).sortedBy { it.tNs }
    }

    private fun standingAt(ns: Long): List<ReportEvent.Standing> =
        events.filterIsInstance<ReportEvent.Standing>().filter { it.tNs < ns }.groupBy { it.key }.values.map { same -> same.maxBy { it.tNs } }

    private fun keepTouch(touch: ReportEvent.Touch): Boolean {
        if (touch.phase != TouchPhase.MOVE) {
            lastMove.remove(touch.pointer)
            return true
        }
        val last = lastMove[touch.pointer]
        if (last != null && touch.tNs - last < moveGapNs) return false
        lastMove[touch.pointer] = touch.tNs
        return true
    }
}

private fun logRecords(log: String): List<String> = buildList<StringBuilder> {
    log.lineSequence().forEach { line ->
        if (line.startsWith('\t') && isNotEmpty()) last().append('\n').append(line) else add(StringBuilder(line))
    }
}.map { it.toString() }

fun logEvents(log: String, wallMs: Long, monoNs: Long, windowNs: Long = REPORT_WINDOW_NS): List<ReportEvent.Log> = logRecords(log).mapNotNull { line ->
    val wrote = lineWallMs(line) ?: return@mapNotNull null
    val tNs = monoNs - (wallMs - wrote) * NS_PER_MS
    ReportEvent.Log(tNs, line).takeIf { tNs in (monoNs - windowNs)..monoNs }
}

private fun lineWallMs(line: String): Long? = try {
    Instant.parse(line.substringBefore(' ')).toEpochMilli()
} catch (_: DateTimeParseException) {
    null
}

fun ReportEvent.toJson(): JsonObject = buildJsonObject {
    put("t_ns", tNs)
    when (val event = this@toJson) {
        is ReportEvent.Touch -> {
            put("type", "touch")
            put("phase", event.phase.wire)
            put("pointer", event.pointer)
            put("x", event.x.toDouble())
            put("y", event.y.toDouble())
        }
        is ReportEvent.Route -> {
            put("type", "route")
            put("route", event.route)
        }
        is ReportEvent.Action -> {
            put("type", "action")
            put("action", event.action)
        }
        is ReportEvent.Frame -> {
            put("type", "frame")
            put("dur_ms", event.durMs)
            put("marks", JsonObject(event.marks.mapValues { JsonPrimitive(it.value) }))
        }
        is ReportEvent.Focus -> {
            put("type", "focus")
            put("app", event.app)
        }
        is ReportEvent.Log -> {
            put("type", "log")
            put("line", event.line)
        }
        is ReportEvent.Keyframe -> {
            put("type", "keyframe")
            put("state", JsonObject(event.state.mapValues { JsonPrimitive(it.value) }))
        }
        is ReportEvent.Shown -> {
            put("type", "shown")
            put("shown", event.shown)
        }
        is ReportEvent.Reading -> {
            put("type", "reading")
            put("wall_ms", event.wallMs)
            put("card", event.card)
            put("element", event.element)
            put("told", JsonObject(event.told.mapValues { JsonPrimitive(Element.ADAPTER.encodeByteString(it.value).base64()) }))
        }
    }
}

fun eventsJsonl(events: List<ReportEvent>): String = events.joinToString("") { Json.encodeToString(JsonObject.serializer(), it.toJson()) + "\n" }
