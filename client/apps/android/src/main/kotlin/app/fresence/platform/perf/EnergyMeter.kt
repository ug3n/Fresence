package app.fresence.platform.perf

import kotlinx.serialization.Serializable
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private val REPORT_EVERY = 24.hours
private val SETTLE_EVERY = 1.hours
private const val BYTES_PER_KB = 1024
private const val NANOS_PER_MS = 1_000_000
private const val MS_PER_MINUTE = 60_000

internal enum class EnergyPhase(val field: String) { OPEN("open"), SCREEN_ON("on"), SCREEN_OFF("off") }

@Serializable
internal data class EnergyCounters(val elapsedMs: Long = 0, val cpuMs: Long = 0, val receivedBytes: Long = 0, val sentBytes: Long = 0, val packets: Long = 0) {
    operator fun plus(other: EnergyCounters) = EnergyCounters(
        elapsedMs + other.elapsedMs,
        cpuMs + other.cpuMs,
        receivedBytes + other.receivedBytes,
        sentBytes + other.sentBytes,
        packets + other.packets,
    )

    fun since(before: EnergyCounters) = EnergyCounters(
        (elapsedMs - before.elapsedMs).coerceAtLeast(0),
        (cpuMs - before.cpuMs).coerceAtLeast(0),
        (receivedBytes - before.receivedBytes).coerceAtLeast(0),
        (sentBytes - before.sentBytes).coerceAtLeast(0),
        (packets - before.packets).coerceAtLeast(0),
    )
}

@Serializable
internal data class SourceCost(val reads: Long = 0, val cpuNanos: Long = 0)

@Serializable
internal data class EnergyDay(
    val version: String,
    val startedAtMs: Long,
    val conditions: Map<String, String>,
    val starts: Int = 0,
    val phases: Map<EnergyPhase, EnergyCounters> = emptyMap(),
    val sources: Map<String, SourceCost> = emptyMap(),
) {
    val startedAt: Instant get() = Instant.fromEpochMilliseconds(startedAtMs)
}

internal interface EnergyDevice {
    val startedMs: Long
    val interactive: Boolean

    fun elapsedMs(): Long
    fun counters(elapsedMs: Long): EnergyCounters
    fun conditions(): Map<String, String>
}

internal interface EnergyStore {
    fun load(): EnergyDay?
    fun save(day: EnergyDay)
}

interface SourceMeter {
    fun cpuNanos(): Long
    fun spent(source: String, cpuNanos: Long)
}

// The CPU clock is the thread's own, so a read that resumed on another thread counts without its time.
internal inline fun <T> SourceMeter.measure(source: String, read: () -> T): T {
    val thread = Thread.currentThread()
    val before = cpuNanos()
    try {
        return read()
    } finally {
        spent(source, if (Thread.currentThread() === thread) cpuNanos() - before else 0)
    }
}

internal class EnergyMeter(
    private val version: String,
    private val device: EnergyDevice,
    private val store: EnergyStore,
    private val clock: Clock,
    private val mayReport: (since: Instant) -> Boolean,
    private val report: (Array<Pair<String, Any?>>) -> Unit,
) {
    private var phase = if (device.interactive) EnergyPhase.SCREEN_ON else EnergyPhase.SCREEN_OFF
    private var last = device.counters(device.startedMs).copy(cpuMs = 0)
    private var day = (store.load() ?: newDay()).let { it.copy(starts = it.starts + 1) }

    @Synchronized
    fun enter(next: EnergyPhase, elapsedMs: Long) {
        settle(elapsedMs)
        phase = next
    }

    @Synchronized
    fun spent(source: String, cpuNanos: Long) {
        val cost = day.sources[source] ?: SourceCost()
        day = day.copy(sources = day.sources + (source to SourceCost(cost.reads + 1, cost.cpuNanos + cpuNanos)))
        val elapsedMs = device.elapsedMs()
        if (elapsedMs - last.elapsedMs >= SETTLE_EVERY.inWholeMilliseconds) settle(elapsedMs)
    }

    private fun settle(elapsedMs: Long) {
        val counters = device.counters(elapsedMs)
        day = day.copy(phases = day.phases + (phase to (day.phases[phase] ?: EnergyCounters()) + counters.since(last)))
        last = counters
        val age = clock.now() - day.startedAt
        when {
            !mayReport(day.startedAt) || age.isNegative() -> day = newDay()
            age >= REPORT_EVERY || day.version != version -> {
                val next = newDay()
                report(day.fields(age.inWholeHours, next.conditions))
                day = next
            }
        }
        store.save(day)
    }

    private fun newDay() = EnergyDay(version, clock.now().toEpochMilliseconds(), device.conditions())
}

internal fun EnergyDay.fields(hours: Long, now: Map<String, String>): Array<Pair<String, Any?>> = buildList {
    add("version" to version)
    add("hours" to hours)
    add("starts" to starts)
    for (phase in EnergyPhase.entries) {
        val spent = phases[phase] ?: EnergyCounters()
        add("${phase.field}_min" to spent.elapsedMs / MS_PER_MINUTE)
        add("${phase.field}_cpu_ms" to spent.cpuMs)
        add("${phase.field}_received_kb" to spent.receivedBytes / BYTES_PER_KB)
        add("${phase.field}_sent_kb" to spent.sentBytes / BYTES_PER_KB)
        add("${phase.field}_packets" to spent.packets)
    }
    add("source_reads" to sources.entries.joinToString(" ") { (name, cost) -> "$name:${cost.reads}" })
    add("source_cpu_ms" to sources.entries.joinToString(" ") { (name, cost) -> "$name:${cost.cpuNanos / NANOS_PER_MS}" })
    addAll(now.toList())
    add("conditions_changed" to now.keys.filter { now[it] != conditions[it] }.joinToString(" "))
}.toTypedArray()
