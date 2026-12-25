package app.fresence.uikit

import android.os.Looper
import android.view.animation.AnimationUtils

// Choreographer locks this clock to its frame time, in milliseconds, while a frame runs; outside a frame it is now.
actual fun frameTimeNanos(): Long? {
    if (Looper.myLooper() != Looper.getMainLooper()) return null
    return AnimationUtils.currentAnimationTimeMillis() * NANOS_PER_MILLI
}

private const val NANOS_PER_MILLI = 1_000_000L
