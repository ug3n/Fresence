package app.fresence.platform.haptic

import android.os.Build
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition
import android.os.Vibrator
import app.fresence.uikit.HapticClass
import app.fresence.uikit.HapticPrimitive
import app.fresence.uikit.HapticStep

enum class EffectSupport { YES, NO, UNKNOWN }

data class EnvelopeLimits(val maxSize: Int, val maxDurationMs: Long, val minPointMs: Long, val maxPointMs: Long)

data class HapticProfile(
    val hasVibrator: Boolean,
    val amplitudeControl: Boolean = false,
    val primitives: Set<HapticPrimitive> = emptySet(),
    val click: EffectSupport = EffectSupport.UNKNOWN,
    val envelopes: EnvelopeLimits? = null,
    val resonantHz: Float = Float.NaN,
    val vendor: Boolean = false,
    val manufacturer: String = "",
    val model: String = "",
    val api: Int = 0,
) {
    // A motor with primitives or amplitude control has a real HAL that may answer "unknown" for effects it plays fine.
    val systemEffects: Boolean
        get() = click == EffectSupport.YES || click == EffectSupport.UNKNOWN && (amplitudeControl || HapticPrimitive.CLICK in primitives)

    val deviceClass: HapticClass
        get() = when {
            !hasVibrator -> HapticClass.NONE
            vendor -> HapticClass.VENDOR
            HapticPrimitive.CLICK in primitives && HapticPrimitive.TICK in primitives -> HapticClass.RICH
            amplitudeControl -> HapticClass.AMPLITUDE
            else -> HapticClass.ON_OFF
        }

    fun supports(steps: List<HapticStep>): Boolean = steps.all { it.primitive in primitives }

    fun logFields(): Array<Pair<String, Any?>> = arrayOf(
        "class" to deviceClass.name.lowercase(),
        "manufacturer" to manufacturer,
        "model" to model,
        "api" to api,
        "amplitude_control" to amplitudeControl,
        "primitives" to primitives.joinToString(",") { it.name.lowercase() },
        "click_support" to click.name.lowercase(),
        "envelopes" to (envelopes != null),
        "resonant_hz" to resonantHz,
    )
}

internal val HapticPrimitive.code: Int
    get() = when (this) {
        HapticPrimitive.CLICK -> Composition.PRIMITIVE_CLICK
        HapticPrimitive.TICK -> Composition.PRIMITIVE_TICK
        HapticPrimitive.LOW_TICK -> Composition.PRIMITIVE_LOW_TICK
        HapticPrimitive.THUD -> Composition.PRIMITIVE_THUD
        HapticPrimitive.SPIN -> Composition.PRIMITIVE_SPIN
        HapticPrimitive.QUICK_RISE -> Composition.PRIMITIVE_QUICK_RISE
        HapticPrimitive.SLOW_RISE -> Composition.PRIMITIVE_SLOW_RISE
        HapticPrimitive.QUICK_FALL -> Composition.PRIMITIVE_QUICK_FALL
    }

fun readHapticProfile(vibrator: Vibrator?, vendor: Boolean): HapticProfile {
    val device = HapticProfile(hasVibrator = false, manufacturer = Build.MANUFACTURER, model = Build.MODEL, api = Build.VERSION.SDK_INT)
    if (vibrator == null || !vibrator.hasVibrator()) return device
    return device.copy(
        hasVibrator = true,
        amplitudeControl = vibrator.hasAmplitudeControl(),
        primitives = HapticPrimitive.entries.filter { vibrator.areAllPrimitivesSupported(it.code) }.toSet(),
        click = when (vibrator.areEffectsSupported(VibrationEffect.EFFECT_CLICK).single()) {
            Vibrator.VIBRATION_EFFECT_SUPPORT_YES -> EffectSupport.YES
            Vibrator.VIBRATION_EFFECT_SUPPORT_NO -> EffectSupport.NO
            else -> EffectSupport.UNKNOWN
        },
        envelopes = envelopeLimits(vibrator),
        resonantHz = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) vibrator.resonantFrequency else Float.NaN,
        vendor = vendor,
    )
}

private fun envelopeLimits(vibrator: Vibrator): EnvelopeLimits? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA || !vibrator.areEnvelopeEffectsSupported()) return null
    val info = vibrator.envelopeEffectInfo
    return EnvelopeLimits(info.maxSize, info.maxDurationMillis, info.minControlPointDurationMillis, info.maxControlPointDurationMillis)
}
