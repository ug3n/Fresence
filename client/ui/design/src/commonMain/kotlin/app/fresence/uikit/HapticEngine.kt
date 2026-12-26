package app.fresence.uikit

import androidx.compose.ui.hapticfeedback.HapticFeedbackType

enum class HapticPrimitive(val approxMs: Int) {
    CLICK(20),
    TICK(10),
    LOW_TICK(15),
    THUD(40),
    SPIN(150),
    QUICK_RISE(150),
    SLOW_RISE(500),
    QUICK_FALL(100),
}

data class HapticStep(val primitive: HapticPrimitive, val scale: Float = 1f, val delayMs: Int = 0)

enum class HapticClass(val tickIntervalMs: Long) {
    NONE(0),
    ON_OFF(40),
    AMPLITUDE(25),
    VENDOR(15),
    RICH(15),
}

// Compose has no type for HapticFeedbackConstants.GESTURE_THRESHOLD_DEACTIVATE, so THRESHOLD_OFF uses the frequent tick.
enum class HapticToken(val compose: HapticFeedbackType?, val frequent: Boolean = false) {
    TICK(HapticFeedbackType.SegmentTick, frequent = true),
    FREQUENT_TICK(HapticFeedbackType.SegmentFrequentTick, frequent = true),
    CLICK(HapticFeedbackType.ContextClick),
    HEAVY(HapticFeedbackType.LongPress),
    CONFIRM(HapticFeedbackType.Confirm),
    REJECT(HapticFeedbackType.Reject),
    THRESHOLD_ON(HapticFeedbackType.GestureThresholdActivate),
    THRESHOLD_OFF(HapticFeedbackType.SegmentFrequentTick),
    TOGGLE_ON(HapticFeedbackType.ToggleOn),
    TOGGLE_OFF(HapticFeedbackType.ToggleOff),
    LAND(HapticFeedbackType.GestureEnd),
    RISE(null),
}

/** Vibrate, pause, vibrate... in ms, for a motor that can only be switched on and off. */
// Motors without amplitude control run any positive amplitude at full power and need ~20 ms to spin up,
// so a longer pulse is a buzz: weight is carried by the count and rhythm of pulses, never by length or ramps.
val HapticToken.pulses: List<Long>
    get() = when (this) {
        HapticToken.TICK, HapticToken.FREQUENT_TICK, HapticToken.TOGGLE_OFF, HapticToken.THRESHOLD_OFF, HapticToken.RISE,
        HapticToken.CLICK, HapticToken.TOGGLE_ON, HapticToken.THRESHOLD_ON, HapticToken.LAND,
        -> listOf(20)
        HapticToken.HEAVY -> listOf(20, 40, 20)
        HapticToken.CONFIRM -> listOf(20, 60, 20)
        HapticToken.REJECT -> listOf(20, 100, 20)
    }

object OplusEffect {
    const val WEAKEST = 0
    const val WEAK = 1
    const val TRIPLE = 3
    const val SNIPER = 13
    const val TOUCH = 49
    const val SPREAD_OUT = 50
    const val JERK = 53
    const val LEVEL_END = 154
    const val WEAK_GRANULAR = 68
    const val STRONG_GRANULAR = 69
    const val ATTACH = 73
    const val BREATHE_SPREAD_OUT = 74
    const val FINGERPRINT = 407
    const val CIRCLE_TO_SEARCH = 527
}

interface HapticEngine {
    val deviceClass: HapticClass

    fun play(haptic: Haptic): Boolean

    fun stop()
}
