package app.fresence.desktop

import app.fresence.client.collect.BatteryReading
import app.fresence.client.collect.DevicePower
import app.fresence.client.collect.toBattery
import app.fresence.desktop.os.osCapabilities
import app.fresence.desktop.windows.Win32
import app.fresence.desktop.windows.Win32.offset
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.Load
import fresence.content.v1.Storage
import fresence.content.v1.Uptime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.lang.foreign.Arena
import java.lang.foreign.MemoryLayout
import java.lang.foreign.ValueLayout
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val CPU_SAMPLE_GAP = 100.milliseconds
private const val COUNTED_CPU_FIELDS = 8
private const val MIN_CPU_LINE_FIELDS = 6
private const val IDLE_FIELD = 3
private const val IOWAIT_FIELD = 4
private const val KIB = 1L shl 10
private const val BATTERY_DIR_PREFIX = "BAT"
private const val CHARGING_STATUS = "Charging"
private const val DISCHARGING_STATUS = "Discharging"
private const val AC_LINE_OFFLINE = 0
private val POWER_CHECK = 1.minutes

internal data class CpuSample(val idle: Long, val total: Long)

internal data class CpuStat(val total: CpuSample, val cores: List<CpuSample> = emptyList())

internal fun busyFraction(before: CpuSample, after: CpuSample): Double? {
    if (after.total <= before.total || after.idle < before.idle) return null
    val idle = (after.idle - before.idle).toDouble()
    val total = (after.total - before.total).toDouble()
    return Math.round((1 - idle / total) * 1000) / 1000.0
}

private fun coreFractions(before: List<CpuSample>, after: List<CpuSample>): List<Double>? {
    if (before.size != after.size) return null
    return before.zip(after) { b, a -> busyFraction(b, a) ?: return null }.ifEmpty { null }
}

internal fun cpuLoad(before: CpuStat, after: CpuStat): Load? {
    val busy = busyFraction(before.total, after.total) ?: return null
    return Load(fraction = busy.toFloat(), per_core = coreFractions(before.cores, after.cores).orEmpty().map { it.toFloat() })
}

internal data class MemoryReading(val usedBytes: Long, val totalBytes: Long)

internal data class DiskReading(val sizeBytes: Long, val freeBytes: Long, val availBytes: Long)

internal fun MemoryReading.toStorage() = Storage(used_bytes = usedBytes, total_bytes = totalBytes)

internal fun DiskReading.toStorage() = Storage(used_bytes = sizeBytes - freeBytes, total_bytes = sizeBytes)

internal fun memoryReading(usedBytes: Long, totalBytes: Long): MemoryReading? = if (totalBytes == 0L) null else MemoryReading(usedBytes, totalBytes)

private fun memoryAvailable(totalBytes: Long, availableBytes: Long): MemoryReading? =
    if (availableBytes > totalBytes) null else memoryReading(totalBytes - availableBytes, totalBytes)

internal fun diskReading(sizeBytes: Long, freeBytes: Long, availBytes: Long): DiskReading? =
    if (sizeBytes == 0L || freeBytes > sizeBytes) null else DiskReading(sizeBytes, freeBytes, availBytes)

private val WHITESPACE = Regex("\\s+")

private fun parseCpuLine(line: String): CpuSample {
    val fields = line.trim().split(WHITESPACE)
    if (fields.size < MIN_CPU_LINE_FIELDS) return CpuSample(0, 0)
    // guest and guest_nice are already inside user and nice, and a core blocked on iowait is not working.
    val times = fields.drop(1).take(COUNTED_CPU_FIELDS).map { it.toLongOrNull() ?: 0 }
    return CpuSample(idle = times[IDLE_FIELD] + times[IOWAIT_FIELD], total = times.sum())
}

internal fun parseCpuStat(text: String): CpuStat {
    var total = CpuSample(0, 0)
    val cores = mutableListOf<CpuSample>()
    for (line in text.lines()) {
        val name = line.substringBefore(' ')
        when {
            name == "cpu" -> total = parseCpuLine(line)
            name.startsWith("cpu") -> cores += parseCpuLine(line)
        }
    }
    return CpuStat(total, cores)
}

internal fun meminfoReading(text: String): MemoryReading? {
    val kib = text.lineSequence().mapNotNull { line ->
        val (key, rest) = line.split(':', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
        val number = rest.trim().split(WHITESPACE).firstOrNull()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        key.trim() to (number.toLongOrNull() ?: 0)
    }.toMap()
    val available = kib["MemAvailable"] ?: return null
    return memoryAvailable((kib["MemTotal"] ?: 0) * KIB, available * KIB)
}

internal fun bootTime(statText: String): Instant? {
    val seconds = statText.lineSequence().firstOrNull { it.startsWith("btime ") }?.removePrefix("btime ") ?: return null
    return seconds.trim().toLongOrNull()?.let(Instant::fromEpochSeconds)
}

internal fun cpuSample(idle: Long, kernel: Long, user: Long) = CpuSample(idle = idle, total = kernel + user)

private const val BATTERY_FLAG_CHARGING = 8
private const val BATTERY_FLAG_NO_BATTERY = 128
private const val BATTERY_FLAG_UNKNOWN = 255
private const val MAX_PERCENT = 100

internal fun powerStatusHasBattery(batteryFlag: Int) = batteryFlag != BATTERY_FLAG_UNKNOWN && batteryFlag and BATTERY_FLAG_NO_BATTERY == 0

internal fun powerStatusReading(batteryFlag: Int, lifePercent: Int): BatteryReading? {
    if (!powerStatusHasBattery(batteryFlag) || lifePercent > MAX_PERCENT) return null
    return BatteryReading(lifePercent, charging = batteryFlag and BATTERY_FLAG_CHARGING != 0)
}

internal abstract class SystemMetrics : SystemSource {
    protected abstract fun cpuStat(): CpuStat?
    protected abstract fun memory(): MemoryReading?
    protected abstract fun disk(): DiskReading?
    protected abstract fun battery(): BatteryReading?
    protected abstract fun bootInstant(): Instant?
    abstract fun hasBattery(): Boolean
    abstract fun onMains(): Boolean

    fun power(): Flow<DevicePower> = flow {
        while (true) {
            emit(DevicePower(powered = onMains()))
            delay(POWER_CHECK)
        }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    override suspend fun reading(id: String): Element? = when (id) {
        "cpu" -> sampledCpu()?.let { (before, after) -> cpuLoad(before, after) }?.let { Element(id = id, load = it) }
        "memory" -> memory()?.let { Element(id = id, storage = it.toStorage()) }
        "disk" -> disk()?.let { Element(id = id, storage = it.toStorage()) }
        "battery" -> battery()?.let { Element(id = id, battery = it.toBattery()) }
        "uptime" -> bootInstant()?.let { Element(id = id, uptime = Uptime(since = wireInstant(it))) }
        else -> null
    }

    fun deviceKind() = if (hasBattery()) DeviceKind.DEVICE_KIND_LAPTOP else DeviceKind.DEVICE_KIND_DESKTOP

    private suspend fun sampledCpu(): Pair<CpuStat, CpuStat>? {
        val before = cpuStat() ?: return null
        delay(CPU_SAMPLE_GAP)
        return before to (cpuStat() ?: return null)
    }

    protected fun diskOf(root: Path): DiskReading? {
        val store = Files.getFileStore(root)
        return diskReading(store.totalSpace, store.unallocatedSpace, store.usableSpace)
    }
}

internal fun wireInstant(t: Instant): java.time.Instant = java.time.Instant.ofEpochSecond(t.epochSeconds, t.nanosecondsOfSecond.toLong())

internal class LinuxSystem(
    private val proc: Path = Path.of("/proc"),
    private val powerSupply: Path = Path.of("/sys/class/power_supply"),
    private val root: Path = Path.of("/"),
) : SystemMetrics() {
    override fun cpuStat(): CpuStat? = readOrNull(proc.resolve("stat"))?.let(::parseCpuStat)

    override fun memory(): MemoryReading? = readOrNull(proc.resolve("meminfo"))?.let(::meminfoReading)

    override fun disk(): DiskReading? = diskOf(root)

    override fun bootInstant(): Instant? = readOrNull(proc.resolve("stat"))?.let(::bootTime)

    override fun battery(): BatteryReading? = batteries().firstNotNullOfOrNull { dir ->
        val percent = readOrNull(dir.resolve("capacity"))?.trim()?.toIntOrNull() ?: return@firstNotNullOfOrNull null
        BatteryReading(percent, charging = readOrNull(dir.resolve("status"))?.trim() == CHARGING_STATUS)
    }

    override fun hasBattery() = batteries().isNotEmpty()

    // A full battery on mains reads "Full" or "Not charging".
    override fun onMains() = batteries().none { readOrNull(it.resolve("status"))?.trim() == DISCHARGING_STATUS }

    private fun batteries(): List<Path> = powerSupply.toFile().listFiles().orEmpty()
        .filter { it.name.startsWith(BATTERY_DIR_PREFIX) }
        .sortedBy { it.name }
        .map(File::toPath)

    private fun readOrNull(path: Path): String? = runCatching { path.toFile().readText() }.getOrNull()
}

private const val SYSTEM_PROCESSOR_PERFORMANCE_INFORMATION = 8
private const val PROCESSOR_TIMES_SIZE = 48L
private const val PROCESSOR_GROUP_MAX_CORES = 64L

private object Kernel32Metrics {
    val tickCount = Win32.function("kernel32", "GetTickCount64", ValueLayout.JAVA_LONG)
    val systemTimes = Win32.function("kernel32", "GetSystemTimes", Win32.BOOL, Win32.POINTER, Win32.POINTER, Win32.POINTER)
    val memoryStatus = Win32.function("kernel32", "GlobalMemoryStatusEx", Win32.BOOL, Win32.POINTER)
    val powerStatus = Win32.function("kernel32", "GetSystemPowerStatus", Win32.BOOL, Win32.POINTER)
}

private object Ntdll {
    val querySystemInformation = Win32.function(
        "ntdll",
        "NtQuerySystemInformation",
        ValueLayout.JAVA_INT,
        ValueLayout.JAVA_INT,
        Win32.POINTER,
        ValueLayout.JAVA_INT,
        Win32.POINTER,
    )
}

private val MEMORY_STATUS = MemoryLayout.structLayout(
    ValueLayout.JAVA_INT.withName("dwLength"),
    ValueLayout.JAVA_INT.withName("dwMemoryLoad"),
    ValueLayout.JAVA_LONG.withName("ullTotalPhys"),
    ValueLayout.JAVA_LONG.withName("ullAvailPhys"),
    ValueLayout.JAVA_LONG.withName("ullTotalPageFile"),
    ValueLayout.JAVA_LONG.withName("ullAvailPageFile"),
    ValueLayout.JAVA_LONG.withName("ullTotalVirtual"),
    ValueLayout.JAVA_LONG.withName("ullAvailVirtual"),
    ValueLayout.JAVA_LONG.withName("ullAvailExtendedVirtual"),
)

private val SYSTEM_POWER_STATUS = MemoryLayout.structLayout(
    ValueLayout.JAVA_BYTE.withName("ACLineStatus"),
    ValueLayout.JAVA_BYTE.withName("BatteryFlag"),
    ValueLayout.JAVA_BYTE.withName("BatteryLifePercent"),
    ValueLayout.JAVA_BYTE.withName("SystemStatusFlag"),
    ValueLayout.JAVA_INT.withName("BatteryLifeTime"),
    ValueLayout.JAVA_INT.withName("BatteryFullLifeTime"),
)

internal class WindowsSystem : SystemMetrics() {
    private val boot: Instant by lazy { Clock.System.now() - (Kernel32Metrics.tickCount.invoke() as Long).milliseconds }

    override fun cpuStat(): CpuStat? = Arena.ofConfined().use { arena ->
        val times = arena.allocate(3L * Long.SIZE_BYTES)
        val ok = Kernel32Metrics.systemTimes.invoke(times.asSlice(0, 8), times.asSlice(8, 8), times.asSlice(16, 8)) as Int
        if (ok == 0) return null
        val idle = times.get(ValueLayout.JAVA_LONG, 0)
        val kernel = times.get(ValueLayout.JAVA_LONG, 8)
        val user = times.get(ValueLayout.JAVA_LONG, 16)
        CpuStat(cpuSample(idle, kernel, user), coreSamples(arena))
    }

    // Only the processor group of the calling thread is reported.
    private fun coreSamples(arena: Arena): List<CpuSample> {
        val size = PROCESSOR_TIMES_SIZE * PROCESSOR_GROUP_MAX_CORES
        val buffer = arena.allocate(size)
        val returned = arena.allocate(ValueLayout.JAVA_INT)
        val status = Ntdll.querySystemInformation.invoke(SYSTEM_PROCESSOR_PERFORMANCE_INFORMATION, buffer, size.toInt(), returned) as Int
        if (status < 0) return emptyList()
        return List((returned.get(ValueLayout.JAVA_INT, 0) / PROCESSOR_TIMES_SIZE).toInt()) { core ->
            val offset = core * PROCESSOR_TIMES_SIZE
            cpuSample(
                idle = buffer.get(ValueLayout.JAVA_LONG, offset),
                kernel = buffer.get(ValueLayout.JAVA_LONG, offset + Long.SIZE_BYTES),
                user = buffer.get(ValueLayout.JAVA_LONG, offset + 2 * Long.SIZE_BYTES),
            )
        }
    }

    override fun memory(): MemoryReading? = Arena.ofConfined().use { arena ->
        val status = arena.allocate(MEMORY_STATUS)
        status.set(ValueLayout.JAVA_INT, MEMORY_STATUS.offset("dwLength"), MEMORY_STATUS.byteSize().toInt())
        if (Kernel32Metrics.memoryStatus.invoke(status) as Int == 0) return null
        memoryAvailable(
            status.get(ValueLayout.JAVA_LONG, MEMORY_STATUS.offset("ullTotalPhys")),
            status.get(ValueLayout.JAVA_LONG, MEMORY_STATUS.offset("ullAvailPhys")),
        )
    }

    override fun disk(): DiskReading? = diskOf(Path.of(System.getenv("SystemRoot") ?: return null).root ?: return null)

    override fun battery(): BatteryReading? = powerStatus()?.let { powerStatusReading(it.batteryFlag, it.lifePercent) }

    override fun hasBattery() = powerStatus()?.let { powerStatusHasBattery(it.batteryFlag) } == true

    override fun onMains() = powerStatus()?.acLine != AC_LINE_OFFLINE

    override fun bootInstant(): Instant = boot

    private class PowerStatus(val acLine: Int, val batteryFlag: Int, val lifePercent: Int)

    private fun powerStatus(): PowerStatus? = Arena.ofConfined().use { arena ->
        val status = arena.allocate(SYSTEM_POWER_STATUS)
        if (Kernel32Metrics.powerStatus.invoke(status) as Int == 0) return null
        PowerStatus(
            acLine = status.get(ValueLayout.JAVA_BYTE, SYSTEM_POWER_STATUS.offset("ACLineStatus")).toInt() and 0xFF,
            batteryFlag = status.get(ValueLayout.JAVA_BYTE, SYSTEM_POWER_STATUS.offset("BatteryFlag")).toInt() and 0xFF,
            lifePercent = status.get(ValueLayout.JAVA_BYTE, SYSTEM_POWER_STATUS.offset("BatteryLifePercent")).toInt() and 0xFF,
        )
    }
}

internal fun systemMetrics(): SystemMetrics = osCapabilities.metrics()
