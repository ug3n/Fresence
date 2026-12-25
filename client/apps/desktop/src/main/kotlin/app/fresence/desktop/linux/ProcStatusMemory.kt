package app.fresence.desktop.linux

import app.fresence.desktop.ProcessMemory
import app.fresence.desktop.ProcessMemoryProbe
import java.io.File

private const val KB_PER_MB = 1L shl 10

internal object ProcStatusMemory : ProcessMemoryProbe {
    override fun read(): ProcessMemory? {
        val status = File("/proc/self/status").readLines()
        fun megabytes(key: String) = status.firstOrNull { it.startsWith("$key:") }?.filter(Char::isDigit)?.toLongOrNull()?.div(KB_PER_MB)
        return ProcessMemory(megabytes("VmRSS") ?: return null, megabytes("RssAnon") ?: return null)
    }
}
