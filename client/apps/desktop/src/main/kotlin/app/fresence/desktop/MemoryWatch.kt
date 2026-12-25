package app.fresence.desktop

import androidx.compose.ui.awt.ComposeWindow
import app.fresence.card.tile.heldAnimatedImages
import app.fresence.desktop.ffmpeg.FfmpegClipDecoder
import app.fresence.desktop.os.HostOs
import app.fresence.desktop.os.osCapabilities
import app.fresence.ui.feedback.LogReports
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.sun.management.OperatingSystemMXBean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.Frame
import java.awt.Window
import java.lang.management.BufferPoolMXBean
import java.lang.management.ManagementFactory
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

private const val BYTES_PER_MB = 1L shl 20
private const val HIGH_RESIDENT_MB = 1024L
private const val MEMORY_HIGH_EVENT = "desktop_memory_high"
private val MemoryCheck = 10.minutes

internal class ProcessMemory(val residentMb: Long, val privateMb: Long)

internal fun interface ProcessMemoryProbe {
    fun read(): ProcessMemory?
}

internal suspend fun watchMemory(reports: LogReports, deviceId: () -> String?) {
    val started = TimeSource.Monotonic.markNow()
    var firstPrivateMb: Long? = null
    var peakPrivateMb = 0L
    while (true) {
        delay(MemoryCheck)
        val memory = withContext(Dispatchers.IO) { runCatching { processMemory() }.getOrNull() } ?: continue
        if (firstPrivateMb == null) firstPrivateMb = memory.privateMb
        peakPrivateMb = maxOf(peakPrivateMb, memory.privateMb)
        if (memory.residentMb < HIGH_RESIDENT_MB) continue
        val window = withContext(Dispatchers.Main) { mainWindow() }
        val animated = heldAnimatedImages()
        val fields = arrayOf(
            "rss_mb" to memory.residentMb,
            "private_mb" to memory.privateMb,
            "private_first_mb" to firstPrivateMb,
            "private_peak_mb" to peakPrivateMb,
            *jvmMemory(),
            "threads" to Thread.getAllStackTraces().size,
            "uptime_min" to started.elapsedNow().inWholeMinutes,
            "render_api" to window?.renderApi,
            "window" to window?.state?.name?.lowercase(),
            "image_cache_mb" to SingletonImageLoader.get(PlatformContext.INSTANCE).memoryCache?.size?.div(BYTES_PER_MB),
            "animated_images" to animated.count,
            "animated_mb" to animated.bytes / BYTES_PER_MB,
            "clips" to FfmpegClipDecoder.playing,
            "device_id" to deviceId(),
            "os" to HostOs.reportedName,
            "ram_mb" to (ManagementFactory.getOperatingSystemMXBean() as? OperatingSystemMXBean)?.totalMemorySize?.div(BYTES_PER_MB),
        )
        ProcessLog.info(MEMORY_HIGH_EVENT, *fields)
        reports.report(MEMORY_HIGH_EVENT, fields)
    }
}

private fun jvmMemory(): Array<Pair<String, Long>> {
    val runtime = Runtime.getRuntime()
    return arrayOf(
        "heap_mb" to (runtime.totalMemory() - runtime.freeMemory()) / BYTES_PER_MB,
        "heap_committed_mb" to runtime.totalMemory() / BYTES_PER_MB,
        "nonheap_mb" to ManagementFactory.getMemoryMXBean().nonHeapMemoryUsage.committed / BYTES_PER_MB,
        "direct_mb" to ManagementFactory.getPlatformMXBeans(BufferPoolMXBean::class.java).sumOf { it.memoryUsed } / BYTES_PER_MB,
    )
}

private enum class MainWindowState { SHOWN, MINIMIZED, HIDDEN }

private class MainWindow(val renderApi: String, val state: MainWindowState)

private fun mainWindow(): MainWindow? {
    val window = Window.getWindows().filterIsInstance<ComposeWindow>().firstOrNull { it.isDisplayable } ?: return null
    val state = when {
        !window.isShowing -> MainWindowState.HIDDEN
        window.extendedState and Frame.ICONIFIED != 0 -> MainWindowState.MINIMIZED
        else -> MainWindowState.SHOWN
    }
    return MainWindow(window.renderApi.name, state)
}

internal fun processMemory(): ProcessMemory? = osCapabilities.processMemory.read()
