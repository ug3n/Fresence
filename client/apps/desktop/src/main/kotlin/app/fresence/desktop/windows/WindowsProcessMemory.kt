package app.fresence.desktop.windows

import app.fresence.desktop.ProcessMemory
import app.fresence.desktop.ProcessMemoryProbe
import app.fresence.desktop.windows.Win32.offset
import java.lang.foreign.Arena
import java.lang.foreign.MemoryLayout
import java.lang.foreign.ValueLayout

private const val BYTES_PER_MB = 1L shl 20

private object Kernel32Self {
    val processMemoryInfo = Win32.function("kernel32", "K32GetProcessMemoryInfo", Win32.BOOL, Win32.HANDLE, Win32.POINTER, Win32.DWORD)
    val currentProcess = Win32.function("kernel32", "GetCurrentProcess", Win32.HANDLE)
}

private val PROCESS_MEMORY_COUNTERS = MemoryLayout.structLayout(
    ValueLayout.JAVA_INT.withName("cb"),
    ValueLayout.JAVA_INT.withName("PageFaultCount"),
    ValueLayout.JAVA_LONG.withName("PeakWorkingSetSize"),
    ValueLayout.JAVA_LONG.withName("WorkingSetSize"),
    ValueLayout.JAVA_LONG.withName("QuotaPeakPagedPoolUsage"),
    ValueLayout.JAVA_LONG.withName("QuotaPagedPoolUsage"),
    ValueLayout.JAVA_LONG.withName("QuotaPeakNonPagedPoolUsage"),
    ValueLayout.JAVA_LONG.withName("QuotaNonPagedPoolUsage"),
    ValueLayout.JAVA_LONG.withName("PagefileUsage"),
    ValueLayout.JAVA_LONG.withName("PeakPagefileUsage"),
)

internal object WindowsProcessMemory : ProcessMemoryProbe {
    // The working set also counts shared pages of loaded DLLs and drivers; PagefileUsage is the process's own commit.
    override fun read(): ProcessMemory? = Arena.ofConfined().use { arena ->
        val counters = arena.allocate(PROCESS_MEMORY_COUNTERS)
        val size = PROCESS_MEMORY_COUNTERS.byteSize().toInt()
        counters.set(ValueLayout.JAVA_INT, PROCESS_MEMORY_COUNTERS.offset("cb"), size)
        val ok = Kernel32Self.processMemoryInfo.invoke(Kernel32Self.currentProcess.invoke() as Long, counters, size) as Int
        if (ok == 0) return null
        val workingSet = counters.get(ValueLayout.JAVA_LONG, PROCESS_MEMORY_COUNTERS.offset("WorkingSetSize"))
        val pagefile = counters.get(ValueLayout.JAVA_LONG, PROCESS_MEMORY_COUNTERS.offset("PagefileUsage"))
        ProcessMemory(workingSet / BYTES_PER_MB, pagefile / BYTES_PER_MB)
    }
}
