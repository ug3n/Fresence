package app.fresence

import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import java.util.Locale

// tools/run/android back-log sets one of the tags: FresenceBackRaw logs what the platform sends,
// FresenceBack what a navigationevent handler receives. Both pass the completed back on.
private const val TAG = "FresenceBack"
private const val RAW_TAG = "FresenceBackRaw"

internal fun logBackGestures(activity: ComponentActivity) {
    when {
        Log.isLoggable(RAW_TAG, Log.DEBUG) && Build.VERSION.SDK_INT >= 34 -> RawBackLog(activity)
        Log.isLoggable(TAG, Log.DEBUG) -> HandlerBackLog(activity)
    }
}

private fun line(source: String, phase: String, progress: Float?, edge: Int?, touchX: Float?, frameMs: Long?) {
    val fields = buildList {
        add("source=$source")
        progress?.let { add("progress=" + String.format(Locale.ROOT, "%.4f", it)) }
        edge?.let { add("edge=" + edgeName(it)) }
        touchX?.let { add("touch_x=" + String.format(Locale.ROOT, "%.1f", it)) }
        frameMs?.let { add("frame_ms=$it") }
        add("t_ms=${SystemClock.uptimeMillis()}")
    }
    Log.d(TAG, "back_gesture_$phase " + fields.joinToString(" "))
}

private fun edgeName(edge: Int) = when (edge) {
    BackEvent.EDGE_LEFT -> "left"
    BackEvent.EDGE_RIGHT -> "right"
    else -> "none"
}

@RequiresApi(34)
private class RawBackLog(private val activity: ComponentActivity) : OnBackAnimationCallback {
    private val dispatcher = activity.onBackInvokedDispatcher

    init {
        dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, this)
    }

    override fun onBackStarted(backEvent: BackEvent) = event("started", backEvent)

    override fun onBackProgressed(backEvent: BackEvent) = event("progressed", backEvent)

    override fun onBackCancelled() = line("raw", "cancelled", null, null, null, null)

    override fun onBackInvoked() {
        line("raw", "completed", null, null, null, null)
        // Unregistered inside onBackInvoked, the callback gets a spurious onBackCancelled (HyperOS 2, Android 15).
        activity.window.decorView.post {
            dispatcher.unregisterOnBackInvokedCallback(this)
            activity.onBackPressedDispatcher.onBackPressed()
            dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, this)
        }
    }

    private fun event(phase: String, e: BackEvent) {
        val frameMs = if (Build.VERSION.SDK_INT >= 36) e.frameTimeMillis else null
        line("raw", phase, e.progress, e.swipeEdge, e.touchX, frameMs)
    }
}

private class HandlerBackLog(private val activity: ComponentActivity) : NavigationEventHandler<NavigationEventInfo>(NavigationEventInfo.None, true) {
    init {
        activity.navigationEventDispatcher.addHandler(this, NavigationEventDispatcher.PRIORITY_OVERLAY)
    }

    override fun onBackStarted(event: NavigationEvent) = event("started", event)

    override fun onBackProgressed(event: NavigationEvent) = event("progressed", event)

    override fun onBackCancelled() = line("handler", "cancelled", null, null, null, null)

    override fun onBackCompleted() {
        line("handler", "completed", null, null, null, null)
        isBackEnabled = false
        activity.onBackPressedDispatcher.onBackPressed()
        isBackEnabled = true
    }

    private fun event(phase: String, e: NavigationEvent) = line("handler", phase, e.progress, e.swipeEdge, e.touchX, e.frameTimeMillis)
}
