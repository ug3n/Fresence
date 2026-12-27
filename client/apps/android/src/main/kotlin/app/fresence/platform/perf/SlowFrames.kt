package app.fresence.platform.perf

import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.os.Trace
import android.util.Log
import android.view.FrameMetrics
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.Window
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.metrics.performance.FrameData
import androidx.metrics.performance.FrameDataApi31
import androidx.metrics.performance.JankStats
import androidx.metrics.performance.PerformanceMetricsState
import app.fresence.BuildConfig
import app.fresence.DevReport
import app.fresence.client.FramePhases
import app.fresence.client.SLOW_FRAME_MS
import app.fresence.client.SlowFrameLog
import app.fresence.client.runtime.Logger
import app.fresence.uikit.FRAME_ACTION
import app.fresence.uikit.FRAME_MARK_KEYS
import app.fresence.uikit.FRAME_STATE
import app.fresence.uikit.FrameAction
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.MotionLog
import app.fresence.uikit.MotionSamples
import java.util.concurrent.Executors
import kotlin.math.hypot
import kotlin.time.Duration.Companion.nanoseconds

private const val MOTION_TAG = "FresenceMotion"
private const val MOTION_TRACE_PREFIX = "motion:"
private const val ACTION_SEPARATOR = "+"
private const val NANOS_PER_MS = 1_000_000.0
private const val NANOS_PER_UPTIME_MS = 1_000_000L
private val motionBuild = BuildConfig.BUILD_TYPE != "release"

class SlowFrames(activity: ComponentActivity, log: Logger) {
    private val accessibility = activity.getSystemService(AccessibilityManager::class.java)
    private val slow = SlowFrameLog(log, SystemClock::elapsedRealtime, accessibility::isEnabled, FRAME_MARK_KEYS)
    private val decor = activity.window.decorView

    // A window tells its listeners of a frame in the order they were added. Added above JankStats, this one has the phases
    // of a frame in its queue before the work JankStats posts there for the same frame.
    private val phases = PhaseListener().also { activity.window.addOnFrameMetricsAvailableListener(it, it.handler) }
    private val stats = JankStats.createAndTrack(activity.window) { frame ->
        val markers = frame.states.associate { it.key to it.value }
        val started = frame.frameStartNanos
        val ms = frame.durationNanos().nanoseconds.inWholeMilliseconds
        if (ms < SLOW_FRAME_MS) slow.onFrame(ms, markers) else phases.handler.post { slow.onFrame(ms, markers, phases.longestAt(started)) }
        DevReport.frame(started, frame.durationNanos() / NANOS_PER_MS, markers)
    }
    private val holder = PerformanceMetricsState.getHolderForHierarchy(decor)
    private val logsMotion = motionBuild && Log.isLoggable(MOTION_TAG, Log.DEBUG)
    private var traced = emptyList<String>()

    init {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) = slow.flushWindow()

            override fun onDestroy(owner: LifecycleOwner) {
                stats.isTrackingEnabled = false
                activity.window.removeOnFrameMetricsAvailableListener(phases)
                phases.close()
            }
        })
        if (logsMotion) {
            FrameMarks.motionLog = ProgressLog()
            activity.window.callback = TouchLog(activity.window.callback, ViewConfiguration.get(activity).scaledTouchSlop)
        }
    }

    fun mark(key: String, value: String?) {
        if (key == FRAME_ACTION) {
            if (logsMotion) Log.d(MOTION_TAG, "action=${value.orEmpty()} at=${System.nanoTime()}")
            if (motionBuild) traceActions(value?.split(ACTION_SEPARATOR).orEmpty())
        }
        DevReport.mark(key, value)
        if (key == FRAME_STATE) return
        val state = holder.state ?: return
        if (value == null) state.removeState(key) else state.putState(key, value)
    }

    private fun traceActions(running: List<String>) {
        (traced - running.toSet()).forEach { Trace.endAsyncSection(MOTION_TRACE_PREFIX + it, it.hashCode()) }
        (running - traced.toSet()).forEach { Trace.beginAsyncSection(MOTION_TRACE_PREFIX + it, it.hashCode()) }
        traced = running
    }
}

private val PHASE_METRICS = mapOf(
    "delay" to FrameMetrics.UNKNOWN_DELAY_DURATION,
    "input" to FrameMetrics.INPUT_HANDLING_DURATION,
    "animation" to FrameMetrics.ANIMATION_DURATION,
    "layout" to FrameMetrics.LAYOUT_MEASURE_DURATION,
    "draw" to FrameMetrics.DRAW_DURATION,
    "sync" to FrameMetrics.SYNC_DURATION,
    "commands" to FrameMetrics.COMMAND_ISSUE_DURATION,
    "swap" to FrameMetrics.SWAP_BUFFERS_DURATION,
    "gpu" to FrameMetrics.GPU_DURATION,
)

private class PhaseListener :
    Window.OnFrameMetricsAvailableListener,
    AutoCloseable {
    private val thread = HandlerThread("frame-phases", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
    val handler = Handler(thread.looper)
    private val phases = FramePhases()

    override fun onFrameMetricsAvailable(window: Window, metrics: FrameMetrics, dropped: Int) {
        val total = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
        if (total.nanoseconds.inWholeMilliseconds < SLOW_FRAME_MS) return
        phases.add(metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP), total, PHASE_METRICS.mapValues { metrics.getMetric(it.value) })
    }

    fun longestAt(nanos: Long) = phases.longestAt(nanos)

    override fun close() {
        thread.quitSafely()
    }
}

private class ProgressLog : MotionLog {
    private val writer = Executors.newSingleThreadExecutor()

    override fun write(action: FrameAction, samples: MotionSamples) {
        val copy = samples.copy()
        writer.execute { copy.logLines(action).forEach { Log.d(MOTION_TAG, it) } }
    }
}

private class TouchLog(private val inner: Window.Callback, private val slop: Int) : Window.Callback by inner {
    private var downX = 0f
    private var downY = 0f
    private var slopped = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                slopped = false
                log("down", event)
            }
            MotionEvent.ACTION_MOVE -> if (!slopped && hypot(event.rawX - downX, event.rawY - downY) > slop) {
                slopped = true
                log("slop", event)
            }
            MotionEvent.ACTION_UP -> log("up", event)
        }
        return inner.dispatchTouchEvent(event)
    }

    private fun log(kind: String, event: MotionEvent) {
        val at = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) event.eventTimeNanos else event.eventTime * NANOS_PER_UPTIME_MS
        Log.d(MOTION_TAG, "touch=$kind at=$at")
    }
}

private fun FrameData.durationNanos(): Long = maxOf(frameDurationUiNanos, (this as? FrameDataApi31)?.frameDurationCpuNanos ?: 0L)
