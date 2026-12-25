package app.fresence.lab

import android.os.VibrationEffect
import app.fresence.platform.haptic.EnvelopePoint
import app.fresence.platform.haptic.HapticRendering
import app.fresence.uikit.HapticPrimitive
import app.fresence.uikit.HapticStep
import kotlin.math.roundToInt

private const val APP = "now"
private const val NONE = "none"
private const val SYSTEM = "system:"
private const val STEPS = "steps:"
private const val ENVELOPE = "envelope:"

private val StepCode = Regex("""(\w+)@([\d.]+)/(\d+)ms""")
private val EnvelopeCode = Regex("""([\d.]+)/(\d+)ms/([\d.]+)""")

internal enum class SystemEffect(val id: Int) {
    TICK(VibrationEffect.EFFECT_TICK),
    CLICK(VibrationEffect.EFFECT_CLICK),
    HEAVY_CLICK(VibrationEffect.EFFECT_HEAVY_CLICK),
    DOUBLE_CLICK(VibrationEffect.EFFECT_DOUBLE_CLICK),
}

/** What one event plays; [code] is the form that is saved and put in the report. */
internal sealed interface PixelSound {
    val code: String

    data object App : PixelSound {
        override val code = APP
    }

    data object None : PixelSound {
        override val code = NONE
    }

    data class System(val effect: SystemEffect) : PixelSound {
        override val code get() = SYSTEM + effect.name.lowercase()
    }

    data class Steps(val steps: List<HapticStep>) : PixelSound {
        override val code get() = STEPS + steps.joinToString("+") { "${it.primitive.name.lowercase()}@${it.scale.hundredths()}/${it.delayMs}ms" }
    }

    data class Envelope(val sharpness: Float, val ms: Int, val peak: Float) : PixelSound {
        override val code get() = "$ENVELOPE${sharpness.hundredths()}/${ms}ms/${peak.hundredths()}"
    }

    companion object {
        fun parse(code: String): PixelSound? = when {
            code == APP -> App
            code == NONE -> None
            code.startsWith(SYSTEM) -> SystemEffect.entries.find { SYSTEM + it.name.lowercase() == code }?.let(::System)
            code.startsWith(STEPS) -> steps(code.removePrefix(STEPS))
            code.startsWith(ENVELOPE) -> envelope(code.removePrefix(ENVELOPE))
            else -> null
        }

        private fun steps(code: String): Steps? {
            val parts = code.split("+")
            val steps = parts.mapNotNull(::step)
            return if (steps.size == parts.size) Steps(steps) else null
        }

        private fun step(code: String): HapticStep? {
            val (name, scale, delay) = StepCode.matchEntire(code)?.destructured ?: return null
            val primitive = HapticPrimitive.entries.find { it.name.lowercase() == name } ?: return null
            return HapticStep(primitive, scale.toFloatOrNull() ?: return null, delay.toIntOrNull() ?: return null)
        }

        private fun envelope(code: String): Envelope? {
            val (sharpness, ms, peak) = EnvelopeCode.matchEntire(code)?.destructured ?: return null
            return Envelope(sharpness.toFloatOrNull() ?: return null, ms.toIntOrNull() ?: return null, peak.toFloatOrNull() ?: return null)
        }
    }
}

internal fun Float.hundredths(): Float = (this * 100).roundToInt() / 100f

internal fun PixelSound.Envelope.rendering(fallMs: Long): HapticRendering =
    HapticRendering.Envelope(sharpness, listOf(EnvelopePoint(peak, ms.toLong()), EnvelopePoint(0f, fallMs)))
