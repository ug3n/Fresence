package app.fresence.desktop.windows

import app.fresence.desktop.ZoneSource
import app.fresence.desktop.windows.Win32.offset
import app.fresence.uikit.time.zoneAt
import kotlinx.datetime.TimeZone
import java.lang.foreign.Arena
import java.lang.foreign.MemoryLayout
import java.lang.foreign.ValueLayout

private const val SECONDS_PER_MINUTE = 60
private const val TIME_ZONE_ID_DAYLIGHT = 2

private val TIME_ZONE_INFORMATION = MemoryLayout.structLayout(
    ValueLayout.JAVA_INT.withName("Bias"),
    MemoryLayout.sequenceLayout(32, ValueLayout.JAVA_CHAR).withName("StandardName"),
    MemoryLayout.sequenceLayout(8, ValueLayout.JAVA_SHORT).withName("StandardDate"),
    ValueLayout.JAVA_INT.withName("StandardBias"),
    MemoryLayout.sequenceLayout(32, ValueLayout.JAVA_CHAR).withName("DaylightName"),
    MemoryLayout.sequenceLayout(8, ValueLayout.JAVA_SHORT).withName("DaylightDate"),
    ValueLayout.JAVA_INT.withName("DaylightBias"),
)

private object Kernel32Zone {
    val timeZoneInformation = Win32.function("kernel32", "GetTimeZoneInformation", Win32.DWORD, Win32.POINTER)
}

internal object WindowsZone : ZoneSource {
    // The JDK maps the Windows zone "Central Asia Standard Time" to Asia/Almaty, which has been UTC+5 since 2024.
    override fun current(): TimeZone = Arena.ofConfined().use { arena ->
        val info = arena.allocate(TIME_ZONE_INFORMATION)
        val id = Kernel32Zone.timeZoneInformation.invoke(info) as Int
        val bias = info.get(ValueLayout.JAVA_INT, TIME_ZONE_INFORMATION.offset("Bias"))
        val activeBias = info.get(ValueLayout.JAVA_INT, TIME_ZONE_INFORMATION.offset(if (id == TIME_ZONE_ID_DAYLIGHT) "DaylightBias" else "StandardBias"))
        zoneAt(windowsOffsetSeconds(bias, activeBias))
    }
}

internal fun windowsOffsetSeconds(biasMinutes: Int, activeBiasMinutes: Int): Int = -(biasMinutes + activeBiasMinutes) * SECONDS_PER_MINUTE
