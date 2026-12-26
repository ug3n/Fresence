package app.fresence.platform.haptic

import android.os.Build
import android.os.VibrationEffect
import app.fresence.uikit.HapticClass
import app.fresence.uikit.HapticPrimitive
import app.fresence.uikit.HapticStep
import app.fresence.uikit.HapticToken
import app.fresence.uikit.pulses
import kotlin.math.ceil
import kotlin.math.roundToInt

private const val TICK_MS = 10L
private const val CLICK_MS = 20L
private const val THUD_MS = 40L
private const val SPIN_MS = 150L
private const val QUICK_FALL_MS = 100L
private const val QUICK_RISE_MS = 150L
private const val RISE_MS = 400L
private const val RAMP_STEP_MS = 20L
private const val RISE_RAMP_MS = 300L
private const val RISE_STEP_MS = 60L
private const val RISE_FALL_MS = 60L
private const val RISE_RELEASE_MS = 30L
private const val LOW_TICK_AMPLITUDE = 60
private const val MAX_AMPLITUDE = 255
private const val NO_REPEAT = -1
private const val RISE_SHARPNESS = 0.2f

data class Segment(val ms: Long, val amplitude: Int)

data class EnvelopePoint(val intensity: Float, val ms: Long)

sealed interface HapticRendering {
    data object Declined : HapticRendering
    data object Silent : HapticRendering
    data class Predefined(val id: Int) : HapticRendering
    data class Composed(val steps: List<HapticStep>) : HapticRendering
    data class Waveform(val segments: List<Segment>) : HapticRendering
    data class Pulses(val timings: List<Long>) : HapticRendering
    data class Envelope(val sharpness: Float, val points: List<EnvelopePoint>) : HapticRendering
    data class Vendor(val id: Int, val fallback: HapticRendering, val strength: Int? = null) : HapticRendering
}

private fun step(primitive: HapticPrimitive, scale: Float, delayMs: Int = 0) = HapticStep(primitive, scale, delayMs)

private val HapticToken.steps: List<HapticStep>
    get() = when (this) {
        HapticToken.TICK -> listOf(step(HapticPrimitive.TICK, 0.6f))
        HapticToken.FREQUENT_TICK, HapticToken.THRESHOLD_OFF -> listOf(step(HapticPrimitive.TICK, 0.3f))
        HapticToken.CLICK -> listOf(step(HapticPrimitive.CLICK, 0.7f))
        HapticToken.HEAVY -> listOf(step(HapticPrimitive.CLICK, 1f))
        HapticToken.CONFIRM -> listOf(step(HapticPrimitive.TICK, 0.5f), step(HapticPrimitive.CLICK, 0.8f, 60))
        HapticToken.REJECT -> listOf(step(HapticPrimitive.CLICK, 0.7f), step(HapticPrimitive.CLICK, 0.7f, 100))
        HapticToken.THRESHOLD_ON, HapticToken.TOGGLE_ON -> listOf(step(HapticPrimitive.CLICK, 0.6f))
        HapticToken.TOGGLE_OFF -> listOf(step(HapticPrimitive.TICK, 0.6f))
        HapticToken.LAND -> listOf(step(HapticPrimitive.CLICK, 0.8f), step(HapticPrimitive.LOW_TICK, 0.6f, 10))
        HapticToken.RISE -> listOf(step(HapticPrimitive.SLOW_RISE, 1f))
    }

private fun composed(vararg steps: HapticStep) = HapticRendering.Composed(steps.toList())

private val HapticToken.pickedByHand: HapticRendering?
    get() = when (this) {
        HapticToken.TICK -> HapticRendering.Predefined(VibrationEffect.EFFECT_TICK)
        HapticToken.FREQUENT_TICK -> composed(step(HapticPrimitive.LOW_TICK, 0.5f))
        HapticToken.CONFIRM -> composed(step(HapticPrimitive.TICK, 0.5f), step(HapticPrimitive.CLICK, 1f, 50))
        HapticToken.REJECT ->
            composed(step(HapticPrimitive.CLICK, 1f), step(HapticPrimitive.CLICK, 0.8f, 60), step(HapticPrimitive.CLICK, 0.6f, 60))
        HapticToken.THRESHOLD_ON -> HapticRendering.Predefined(VibrationEffect.EFFECT_CLICK)
        HapticToken.TOGGLE_ON -> composed(step(HapticPrimitive.CLICK, 0.7f))
        HapticToken.TOGGLE_OFF -> composed(step(HapticPrimitive.CLICK, 0.4f), step(HapticPrimitive.TICK, 0.4f, 40))
        HapticToken.LAND -> HapticRendering.Predefined(VibrationEffect.EFFECT_HEAVY_CLICK)
        HapticToken.RISE -> composed(step(HapticPrimitive.QUICK_RISE, 0.5f), step(HapticPrimitive.QUICK_RISE, 1f))
        HapticToken.THRESHOLD_OFF, HapticToken.CLICK, HapticToken.HEAVY -> null
    }

private val HapticToken.predefined: Int?
    get() = when (this) {
        HapticToken.TICK -> VibrationEffect.EFFECT_TICK
        HapticToken.CLICK -> VibrationEffect.EFFECT_CLICK
        HapticToken.HEAVY -> VibrationEffect.EFFECT_HEAVY_CLICK
        HapticToken.REJECT -> VibrationEffect.EFFECT_DOUBLE_CLICK
        else -> null
    }

// Tokens whose Compose type maps to an API 34 HapticFeedbackConstants value: only that path carries the OEM's tuning.
val HapticToken.hasSystemConstant: Boolean
    get() = when (this) {
        HapticToken.TICK, HapticToken.FREQUENT_TICK, HapticToken.CONFIRM, HapticToken.REJECT, HapticToken.THRESHOLD_ON,
        HapticToken.THRESHOLD_OFF, HapticToken.TOGGLE_ON, HapticToken.TOGGLE_OFF,
        -> true
        HapticToken.CLICK, HapticToken.HEAVY, HapticToken.LAND, HapticToken.RISE -> false
    }

private val HapticToken.onOff: List<Long> get() = listOf(0L) + pulses

fun render(profile: HapticProfile, token: HapticToken, vendorId: Int?, rich: List<HapticStep>?, systemConstants: Boolean): HapticRendering =
    when (profile.deviceClass) {
        HapticClass.NONE -> HapticRendering.Silent
        HapticClass.VENDOR -> vendor(profile, token, vendorId, rich, systemConstants)
        HapticClass.RICH -> envelope(profile, token) ?: picked(profile, token, rich) ?: rich(profile, token, rich, systemConstants)
        HapticClass.AMPLITUDE -> amplitude(profile, token)
        HapticClass.ON_OFF -> HapticRendering.Pulses(token.onOff)
    }

private fun envelope(profile: HapticProfile, token: HapticToken): HapticRendering? =
    profile.envelopes?.takeIf { token == HapticToken.RISE }?.let(::riseEnvelope)

private fun picked(profile: HapticProfile, token: HapticToken, override: List<HapticStep>?): HapticRendering? =
    token.pickedByHand?.takeIf { override == null && profile.plays(it) }

private fun HapticProfile.plays(rendering: HapticRendering): Boolean = when (rendering) {
    is HapticRendering.Composed -> supports(rendering.steps)
    is HapticRendering.Predefined -> systemEffects
    else -> false
}

private fun vendor(profile: HapticProfile, token: HapticToken, override: Int?, rich: List<HapticStep>?, systemConstants: Boolean): HapticRendering {
    if (override == null && profile.systemEffects) token.oplusSystem?.let { return HapticRendering.Predefined(it) }
    val id = override ?: token.oplus ?: return rich(profile, token, rich, systemConstants)
    return HapticRendering.Vendor(id, rich(profile, token, rich, systemConstants = false), token.oplusStrength.takeIf { override == null })
}

private fun rich(profile: HapticProfile, token: HapticToken, override: List<HapticStep>?, systemConstants: Boolean): HapticRendering {
    if (override != null) return if (profile.supports(override)) HapticRendering.Composed(override) else lower(profile, token)
    envelope(profile, token)?.let { return it }
    if (systemConstants && token.hasSystemConstant) return HapticRendering.Declined
    token.predefined?.takeIf { profile.systemEffects }?.let { return HapticRendering.Predefined(it) }
    return if (profile.supports(token.steps)) HapticRendering.Composed(token.steps) else lower(profile, token)
}

private fun lower(profile: HapticProfile, token: HapticToken): HapticRendering =
    if (profile.amplitudeControl) amplitude(profile, token) else HapticRendering.Pulses(token.onOff)

private fun amplitude(profile: HapticProfile, token: HapticToken): HapticRendering {
    envelope(profile, token)?.let { return it }
    return HapticRendering.Waveform(waveform(token.steps))
}

fun riseEnvelope(limits: EnvelopeLimits): HapticRendering.Envelope? {
    if (limits.maxSize < 2) return null
    val riseMs = RISE_MS.coerceAtMost(limits.maxDurationMs - limits.minPointMs)
    val rising = ceil(riseMs.toDouble() / limits.maxPointMs).toInt().coerceIn(1, limits.maxSize - 1)
    val pointMs = (riseMs / rising).coerceIn(limits.minPointMs, limits.maxPointMs)
    if (pointMs * rising + limits.minPointMs > limits.maxDurationMs) return null
    val points = List(rising) { EnvelopePoint((it + 1f) / rising, pointMs) } + EnvelopePoint(0f, limits.minPointMs)
    return HapticRendering.Envelope(RISE_SHARPNESS, points)
}

private fun waveform(steps: List<HapticStep>): List<Segment> = steps.flatMap { step ->
    val peak = (MAX_AMPLITUDE * step.scale).roundToInt().coerceIn(1, MAX_AMPLITUDE)
    (if (step.delayMs > 0) listOf(Segment(step.delayMs.toLong(), 0)) else emptyList()) + pulse(step.primitive, peak)
}

private fun pulse(primitive: HapticPrimitive, peak: Int): List<Segment> = when (primitive) {
    HapticPrimitive.CLICK -> listOf(Segment(CLICK_MS, peak))
    HapticPrimitive.TICK -> listOf(Segment(TICK_MS, peak))
    HapticPrimitive.LOW_TICK -> listOf(Segment(TICK_MS, (peak * LOW_TICK_AMPLITUDE / MAX_AMPLITUDE).coerceAtLeast(1)))
    HapticPrimitive.THUD -> listOf(Segment(THUD_MS, peak))
    HapticPrimitive.SPIN -> ramp(SPIN_MS / 2, peak, rising = true) + ramp(SPIN_MS / 2, peak, rising = false)
    HapticPrimitive.QUICK_RISE -> ramp(QUICK_RISE_MS, peak, rising = true)
    // The OnePlus PJZ110 plays amplitude segments under ~50 ms about twice as long (15 x 20 ms played 600 ms).
    HapticPrimitive.SLOW_RISE ->
        ramp(RISE_RAMP_MS, peak, rising = true, stepMs = RISE_STEP_MS) + Segment(RISE_FALL_MS, peak / 2) + Segment(RISE_RELEASE_MS, 0)
    HapticPrimitive.QUICK_FALL -> ramp(QUICK_FALL_MS, peak, rising = false)
}

private fun ramp(durationMs: Long, peak: Int, rising: Boolean, stepMs: Long = RAMP_STEP_MS): List<Segment> {
    val steps = (durationMs / stepMs).toInt().coerceAtLeast(1)
    return List(steps) { Segment(stepMs, (peak * (if (rising) it + 1 else steps - it) / steps).coerceAtLeast(1)) }
}

fun HapticRendering.effect(): VibrationEffect? = when (this) {
    HapticRendering.Declined, HapticRendering.Silent, is HapticRendering.Vendor -> null
    is HapticRendering.Predefined -> runCatching { VibrationEffect.createPredefined(id) }.getOrNull()
    is HapticRendering.Composed -> VibrationEffect.startComposition()
        .apply { steps.forEach { addPrimitive(it.primitive.code, it.scale, it.delayMs) } }
        .compose()
    is HapticRendering.Waveform -> VibrationEffect.createWaveform(
        segments.map { it.ms }.toLongArray(),
        segments.map { it.amplitude }.toIntArray(),
        NO_REPEAT,
    )
    is HapticRendering.Pulses -> VibrationEffect.createWaveform(timings.toLongArray(), NO_REPEAT)
    is HapticRendering.Envelope -> if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) {
        null
    } else {
        VibrationEffect.BasicEnvelopeBuilder().setInitialSharpness(sharpness)
            .apply { points.forEach { addControlPoint(it.intensity, sharpness, it.ms) } }
            .build()
    }
}
