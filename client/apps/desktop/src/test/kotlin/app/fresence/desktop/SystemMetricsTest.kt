package app.fresence.desktop

import app.fresence.client.collect.toBattery
import app.fresence.client.readVectors
import fresence.content.v1.Battery
import fresence.content.v1.Load
import fresence.content.v1.Storage
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant

@Serializable
private class SampleVector(val idle: Long, val total: Long) {
    fun sample() = CpuSample(idle, total)
}

@Serializable
private class StatVector(val total: SampleVector, val cores: List<SampleVector> = emptyList()) {
    fun stat() = CpuStat(total.sample(), cores.map { it.sample() })
}

@Serializable
private class CpuVector(val name: String, val before: StatVector, val after: StatVector, val value: CommandValue? = null)

@Serializable
private class MemoryVector(
    val name: String,
    @SerialName("used_bytes") val usedBytes: Long,
    @SerialName("total_bytes") val totalBytes: Long,
    val value: CommandValue? = null,
)

@Serializable
private class DiskVector(
    val name: String,
    @SerialName("size_bytes") val sizeBytes: Long,
    @SerialName("free_bytes") val freeBytes: Long,
    @SerialName("avail_bytes") val availBytes: Long,
    val value: CommandValue? = null,
)

@Serializable
private class BatteryVector(val name: String, val percent: Int, val charging: Boolean, val value: CommandValue)

@Serializable
private class WindowsCpuVector(val name: String, val idle: Long, val kernel: Long, val user: Long, val sample: SampleVector)

@Serializable
private class PowerStatusVector(
    val name: String,
    @SerialName("battery_flag") val batteryFlag: Int,
    @SerialName("battery_life_percent") val batteryLifePercent: Int,
    @SerialName("has_battery") val hasBattery: Boolean,
    val battery: CommandValue? = null,
)

@Serializable
private class ValueVectors(
    val cpu: List<CpuVector>,
    val memory: List<MemoryVector>,
    val disk: List<DiskVector>,
    val battery: List<BatteryVector>,
    @SerialName("windows_cpu_sample") val windowsCpuSample: List<WindowsCpuVector>,
    @SerialName("power_status") val powerStatus: List<PowerStatusVector>,
)

@Serializable
private class CpuStatVector(val name: String, val text: String, val total: SampleVector, val cores: List<SampleVector> = emptyList())

@Serializable
private class MeminfoVector(val name: String, val text: String? = null, val value: CommandValue? = null)

@Serializable
private class BootVector(val name: String, val text: String? = null, val time: Instant? = null)

@Serializable
private class PowerSupplyVector(
    val name: String,
    val files: Map<String, String>? = null,
    val battery: CommandValue? = null,
    @SerialName("device_kind") val deviceKind: String,
)

@Serializable
private class LinuxVectors(
    @SerialName("cpu_stat") val cpuStat: List<CpuStatVector>,
    val meminfo: List<MeminfoVector>,
    val boot: List<BootVector>,
    @SerialName("power_supply") val powerSupply: List<PowerSupplyVector>,
)

class SystemMetricsTest {
    private val values = readVectors<ValueVectors>("collect_system")
    private val linux = readVectors<LinuxVectors>("collect_system_linux")

    private fun linuxWith(procFiles: Map<String, String> = emptyMap(), powerSupply: Path = tempDir().resolve("absent")): LinuxSystem {
        val proc = tempDir()
        procFiles.forEach { (name, text) -> proc.resolve(name).writeText(text) }
        return LinuxSystem(proc = proc, powerSupply = powerSupply, root = Path.of("/"))
    }

    private fun powerSupplyTree(files: Map<String, String>?): Path {
        val root = tempDir().resolve("power_supply")
        if (files == null) return root
        root.createDirectories()
        files.forEach { (name, text) -> root.resolve(name).also { it.parent.createDirectories() }.writeText(text) }
        return root
    }

    @Test
    fun `raw cpu load carries the numbers of the Go value`() {
        for (case in values.cpu) {
            val load = cpuLoad(case.before.stat(), case.after.stat())
            assertEquals(case.value?.fill?.toFloat(), load?.fraction, case.name)
            if (load != null) assertEquals(case.value?.parts.orEmpty().map { it.toFloat() }, load.per_core, case.name)
        }
    }

    @Test
    fun `raw memory and disk carry the byte counts of the Go value`() {
        for (case in values.memory) {
            val expected = case.value?.let { Storage(used_bytes = it.usedBytes ?: 0, total_bytes = it.totalBytes ?: 0) }
            assertEquals(expected, memoryReading(case.usedBytes, case.totalBytes)?.toStorage(), case.name)
        }
        for (case in values.disk) {
            val expected = case.value?.let { Storage(used_bytes = it.usedBytes ?: 0, total_bytes = it.totalBytes ?: 0) }
            assertEquals(expected, diskReading(case.sizeBytes, case.freeBytes, case.availBytes)?.toStorage(), case.name)
        }
    }

    @Test
    fun `raw battery is the percent and charging flag of the power status`() {
        for (case in values.powerStatus) {
            val reading = powerStatusReading(case.batteryFlag, case.batteryLifePercent)
            assertEquals(case.battery?.fill?.let { Math.round(it * 100).toInt() }, reading?.percent, case.name)
            assertEquals(case.battery?.subtext != null, reading?.charging ?: false, case.name)
        }
    }

    @Test
    fun `an element reading has the body of its id and no text`() = runTest {
        val system = linuxWith(mapOf("stat" to "cpu  30 0 0 70 0 0 0 0 0 0\nbtime 1700000000\n", "meminfo" to "MemTotal: 1000 kB\nMemAvailable: 250 kB\n"))

        assertEquals(750L * 1024, system.reading("memory")?.storage?.used_bytes)
        assertEquals(1_700_000_000L, system.reading("uptime")?.uptime?.since?.epochSecond)
        assertNull(system.reading("battery"))
        assertNull(system.reading("no_such_id"))
    }

    @Test
    fun `windows cpu counters match Go`() {
        val differing = values.windowsCpuSample.filter { cpuSample(it.idle, it.kernel, it.user) != it.sample.sample() }
        assertEquals(emptyList(), differing.map { it.name })
    }

    @Test
    fun `windows power status matches Go`() {
        val differing = values.powerStatus.filter {
            val expected = it.battery?.let { value -> Battery(level = value.fill!!.toFloat(), charging = value.subtext != null) }
            powerStatusHasBattery(it.batteryFlag) != it.hasBattery ||
                powerStatusReading(it.batteryFlag, it.batteryLifePercent)?.toBattery() != expected
        }
        assertEquals(emptyList(), differing.map { it.name })
    }

    @Test
    fun `proc stat parsing matches Go`() {
        val differing = linux.cpuStat.filter { parseCpuStat(it.text) != CpuStat(it.total.sample(), it.cores.map(SampleVector::sample)) }
        assertEquals(emptyList(), differing.map { it.name })
    }

    @Test
    fun `meminfo matches Go`() = runBlocking {
        val differing = linux.meminfo.filter { v ->
            val expected = v.value?.let { Storage(used_bytes = it.usedBytes!!, total_bytes = it.totalBytes!!) }
            linuxWith(listOfNotNull(v.text?.let { "meminfo" to it }).toMap()).reading("memory")?.storage != expected
        }
        assertEquals(emptyList(), differing.map { it.name })
    }

    @Test
    fun `boot time matches Go`() = runBlocking {
        val differing = linux.boot.filter { v ->
            linuxWith(listOfNotNull(v.text?.let { "stat" to it }).toMap()).reading("uptime")?.uptime?.since != v.time?.toJavaInstant()
        }
        assertEquals(emptyList(), differing.map { it.name })
    }

    @Test
    fun `power supply matches Go`() = runBlocking {
        val differing = linux.powerSupply.filter { v ->
            val system = linuxWith(powerSupply = powerSupplyTree(v.files))
            val expected = v.battery?.let { Battery(level = it.fill!!.toFloat(), charging = it.subtext != null) }
            system.reading("battery")?.battery != expected || system.deviceKind().name != "DEVICE_KIND_${v.deviceKind.uppercase()}"
        }
        assertEquals(emptyList(), differing.map { it.name })
    }

    @Test
    fun `only a discharging battery takes a computer off mains`() {
        val supply = tempDir()
        val system = linuxWith(powerSupply = supply)
        assertEquals(true, system.onMains())
        val status = supply.resolve("BAT0").createDirectories().resolve("status")
        val seen = listOf("Discharging", "Full", "Not charging", "Charging").map {
            status.writeText("$it\n")
            system.onMains()
        }
        assertEquals(listOf(false, true, true, true), seen)
    }

    @Test
    fun `cpu is the delta between two reads of proc stat`() = runBlocking {
        val proc = tempDir()
        val stat = proc.resolve("stat")
        stat.writeText("cpu  100 0 100 800 0 0 0 0 0 0\ncpu0 50 0 50 400 0 0 0 0 0 0\ncpu1 50 0 50 400 0 0 0 0 0 0\n")
        val system = LinuxSystem(proc = proc, powerSupply = proc.resolve("absent"), root = Path.of("/"))
        val reading = async { system.reading("cpu") }
        delay(30.milliseconds)
        stat.writeText("cpu  200 0 200 1000 0 0 0 0 0 0\ncpu0 100 0 100 500 0 0 0 0 0 0\ncpu1 100 0 100 500 0 0 0 0 0 0\n")
        assertEquals(Load(fraction = 0.5f, per_core = listOf(0.5f, 0.5f)), reading.await()?.load)
    }

    @Test
    fun `cpu without a second distinct read gives no value`() = runBlocking {
        val system = linuxWith(mapOf("stat" to "cpu  100 0 100 800 0 0 0 0 0 0\n"))
        assertNull(system.reading("cpu"))
    }

    @Test
    fun `unknown id gives no value`() = runBlocking {
        assertNull(linuxWith().reading("window"))
    }

    private fun read(system: SystemSource, id: String) = runBlocking { system.reading(id) }

    @Test
    fun `this machine reports plausible readings`() {
        val system = systemMetrics()
        val cpu = assertNotNull(read(system, "cpu")?.load)
        assertTrue(cpu.fraction in 0f..1f)
        val memory = assertNotNull(read(system, "memory")?.storage)
        assertTrue(memory.used_bytes < memory.total_bytes)
        val disk = assertNotNull(read(system, "disk")?.storage)
        assertTrue(disk.used_bytes <= disk.total_bytes)
        val boot = assertNotNull(read(system, "uptime")?.uptime?.since)
        assertTrue(boot < Clock.System.now().toJavaInstant())
        read(system, "battery")?.battery?.let { assertTrue(it.level in 0f..1f) }
    }
}
