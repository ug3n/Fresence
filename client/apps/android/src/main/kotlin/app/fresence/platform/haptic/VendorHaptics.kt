package app.fresence.platform.haptic

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import app.fresence.uikit.HapticToken
import app.fresence.uikit.OplusEffect
import java.lang.reflect.Method

private const val LINEAR_MOTOR_SERVICE = "linearmotor"
private const val NO_REPEAT = -1
private const val OPLUS_MAX_STRENGTH = 2400

val HapticToken.oplus: Int?
    get() = when (this) {
        HapticToken.TICK, HapticToken.FREQUENT_TICK, HapticToken.TOGGLE_ON, HapticToken.TOGGLE_OFF -> OplusEffect.WEAKEST
        HapticToken.CLICK -> OplusEffect.WEAK
        HapticToken.CONFIRM -> OplusEffect.ATTACH
        HapticToken.LAND -> OplusEffect.SNIPER
        HapticToken.RISE -> OplusEffect.CIRCLE_TO_SEARCH
        HapticToken.HEAVY -> OplusEffect.STRONG_GRANULAR
        HapticToken.REJECT -> OplusEffect.TRIPLE
        HapticToken.THRESHOLD_ON -> OplusEffect.LEVEL_END
        HapticToken.THRESHOLD_OFF -> null
    }

val HapticToken.oplusStrength: Int?
    get() = if (this == HapticToken.RISE) OPLUS_MAX_STRENGTH else null

val HapticToken.oplusSystem: Int?
    get() = when (this) {
        HapticToken.FREQUENT_TICK -> VibrationEffect.EFFECT_TICK
        HapticToken.HEAVY -> VibrationEffect.EFFECT_HEAVY_CLICK
        else -> null
    }

// OPPO, OnePlus and realme expose their tuned effects only through the undocumented com.oplus.os.LinearmotorVibrator,
// so it is reached by reflection and may disappear with any ColorOS update.
class VendorHaptics(context: Context) {
    private val motor: Any? = runCatching { context.getSystemService(LINEAR_MOTOR_SERVICE) }.getOrNull()
    private val create: Method? = motor?.let {
        runCatching { it.javaClass.getMethod("createWaveformEffect", Int::class.java, Int::class.java, Int::class.java) }.getOrNull()
    }
    private val vibrate: Method? = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        null
    } else {
        motor?.let {
            runCatching { it.javaClass.getMethod("vibrate", VibrationEffect::class.java, VibrationAttributes::class.java) }.getOrNull()
        }
    }
    private val systemStrength: Int = motor?.let { runCatching { it.javaClass.getField("VIBRATION_EFFECT_DEFAULT_STRENGTH").getInt(null) }.getOrNull() } ?: 0

    val available: Boolean get() = create != null && vibrate != null

    fun play(id: Int, strength: Int? = null): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val create = create ?: return false
        val vibrate = vibrate ?: return false
        return runCatching {
            val effect = create.invoke(motor, id, strength ?: systemStrength, NO_REPEAT)
            vibrate.invoke(motor, effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
        }.isSuccess
    }
}
