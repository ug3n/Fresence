package app.fresence.platform.perf

import app.fresence.ui.feedback.logBody
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private class Phone :
    EnergyDevice,
    EnergyStore,
    Clock {
    var time = Instant.parse("2026-12-29T00:00:00Z")
    var elapsed = 1_000L
    var total = EnergyCounters()
    var conditions = mapOf("unrestricted" to "true", "rooms" to "2")
    var stored: EnergyDay? = null
    var consentSince = Instant.DISTANT_PAST

    override val startedMs = 0L
    override val interactive = true

    override fun now() = time
    override fun elapsedMs() = elapsed
    override fun counters(elapsedMs: Long) = total.copy(elapsedMs = elapsedMs)
    override fun conditions() = conditions
    override fun load() = stored
    override fun save(day: EnergyDay) {
        stored = day
    }

    fun pass(duration: Duration, cpuMs: Long = 0, receivedBytes: Long = 0) {
        time += duration
        elapsed += duration.inWholeMilliseconds
        total = total.copy(cpuMs = total.cpuMs + cpuMs, receivedBytes = total.receivedBytes + receivedBytes)
    }
}

class EnergyMeterTest {
    private val phone = Phone()
    private val reports = mutableListOf<Array<Pair<String, Any?>>>()

    private fun meter(version: String = "1.0") = EnergyMeter(version, phone, phone, phone, { it >= phone.consentSince }, reports::add)

    private fun EnergyMeter.enter(phase: EnergyPhase) = enter(phase, phone.elapsed)

    private val report get() = reports.single().toMap()

    @Test
    fun `cost goes to the phase it was spent in`() {
        val meter = meter()
        meter.enter(EnergyPhase.OPEN)
        phone.pass(30.minutes, cpuMs = 9_000, receivedBytes = 4_096)
        meter.enter(EnergyPhase.SCREEN_OFF)
        phone.pass(24.hours, cpuMs = 700)
        meter.enter(EnergyPhase.SCREEN_ON)

        assertEquals(30L, report["open_min"])
        assertEquals(9_000L, report["open_cpu_ms"])
        assertEquals(4L, report["open_received_kb"])
        assertEquals(24L * 60, report["off_min"])
        assertEquals(700L, report["off_cpu_ms"])
        assertEquals(24L, report["hours"])
    }

    @Test
    fun `nothing is reported before a day has passed and the next day starts from zero`() {
        val meter = meter()
        meter.enter(EnergyPhase.SCREEN_OFF)
        phone.pass(23.hours, cpuMs = 100)
        meter.enter(EnergyPhase.SCREEN_ON)
        assertTrue(reports.isEmpty())

        phone.pass(2.hours)
        meter.enter(EnergyPhase.SCREEN_OFF)

        assertEquals(1, reports.size)
        assertEquals(emptyMap(), phone.stored?.phases)
    }

    @Test
    fun `a restarted process continues the day and is counted`() {
        val first = meter()
        first.enter(EnergyPhase.SCREEN_OFF)
        phone.pass(10.hours, cpuMs = 500)
        first.enter(EnergyPhase.SCREEN_OFF)

        phone.total = phone.total.copy(cpuMs = 40)
        val second = meter()
        second.enter(EnergyPhase.SCREEN_OFF)
        phone.pass(15.hours, cpuMs = 300)
        second.enter(EnergyPhase.SCREEN_OFF)

        assertEquals(2, report["starts"])
        assertEquals(800L, report["off_cpu_ms"])
        assertEquals(40L, report["on_cpu_ms"])
    }

    @Test
    fun `each source has its reads and CPU time`() {
        val meter = meter()
        repeat(3) { meter.spent("app", cpuNanos = 2_000_000) }
        meter.spent("media", cpuNanos = 1_000_000)
        phone.pass(25.hours)
        meter.enter(EnergyPhase.SCREEN_OFF)

        assertEquals("app:3 media:1", report["source_reads"])
        assertEquals("app:6 media:1", report["source_cpu_ms"])
    }

    @Test
    fun `a read an hour after the last save saves the day`() {
        val meter = meter()
        meter.enter(EnergyPhase.SCREEN_OFF)
        phone.pass(61.minutes, cpuMs = 70)
        meter.spent("steps", cpuNanos = 0)

        assertEquals(70L, phone.stored?.phases?.get(EnergyPhase.SCREEN_OFF)?.cpuMs)
    }

    @Test
    fun `settings changed during the day are named beside the current ones`() {
        val meter = meter()
        phone.conditions = mapOf("unrestricted" to "false", "rooms" to "2")
        phone.pass(24.hours)
        meter.enter(EnergyPhase.SCREEN_OFF)

        assertEquals("false", report["unrestricted"])
        assertEquals("unrestricted", report["conditions_changed"])
    }

    @Test
    fun `an update closes the day under the version that spent it`() {
        meter("1.0").enter(EnergyPhase.SCREEN_OFF)
        phone.pass(5.hours)
        meter("1.1").enter(EnergyPhase.SCREEN_OFF)

        assertEquals("1.0", report["version"])
        assertEquals("1.1", phone.stored?.version)
    }

    @Test
    fun `what was counted before reports were turned on is dropped`() {
        val meter = meter()
        meter.enter(EnergyPhase.SCREEN_OFF)
        phone.pass(20.hours, cpuMs = 900)
        phone.consentSince = phone.time
        phone.pass(5.hours)
        meter.enter(EnergyPhase.SCREEN_OFF)

        assertTrue(reports.isEmpty())
        assertEquals(emptyMap(), phone.stored?.phases)
    }

    @Test
    fun `every field of the report passes the reported field list`() {
        val conditions = listOf("unrestricted", "background_sharing", "power_save", "standby_bucket", "metered", "rooms", "widgets")
        val fields = EnergyDay("1.0", 0, emptyMap()).fields(24, conditions.associateWith { "1" })

        val sent = Regex("""(\w+)=""").findAll(logBody("energy_day", fields)).map { it.groupValues[1] }.toList()

        assertContentEquals(fields.map { it.first }, sent)
    }
}
