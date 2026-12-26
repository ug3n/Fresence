package app.fresence.lab

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import app.fresence.platform.haptic.EnvelopePoint
import app.fresence.platform.haptic.HapticRendering
import app.fresence.platform.haptic.VendorHaptics
import app.fresence.platform.haptic.effect
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticPrimitive
import app.fresence.uikit.HapticStep
import app.fresence.uikit.Haptics
import java.util.concurrent.Executors
import kotlin.math.roundToInt

private const val APP = "now"
private const val NONE = "none"
private const val SYSTEM = "system:"
private const val STEPS = "steps:"
private const val ENVELOPE = "envelope:"
private const val VENDOR = "oplus:"
private const val FALL_MS = 30L

private val StepCode = Regex("""(\w+)@([\d.]+)/(\d+)ms""")
private val EnvelopeCode = Regex("""([\d.]+)/(\d+)ms/([\d.]+)""")
private val VendorCode = Regex("""(\d+)@(\d+)""")

internal enum class SystemEffect(val id: Int) {
    TICK(VibrationEffect.EFFECT_TICK),
    CLICK(VibrationEffect.EFFECT_CLICK),
    HEAVY_CLICK(VibrationEffect.EFFECT_HEAVY_CLICK),
    DOUBLE_CLICK(VibrationEffect.EFFECT_DOUBLE_CLICK),
}

internal enum class Strength(val title: String, val level: Int) {
    SOFT("слабо", 800),
    MEDIUM("средне", 1600),
    STRONG("сильно", 2400),
}

/** What one event plays; [code] is the form that is saved and put in the report. */
internal sealed interface LabSound {
    val code: String

    data object App : LabSound {
        override val code = APP
    }

    data object None : LabSound {
        override val code = NONE
    }

    data class System(val effect: SystemEffect) : LabSound {
        override val code get() = SYSTEM + effect.name.lowercase()
    }

    data class Steps(val steps: List<HapticStep>) : LabSound {
        override val code get() = STEPS + steps.joinToString("+") { "${it.primitive.name.lowercase()}@${it.scale.hundredths()}/${it.delayMs}ms" }
    }

    data class Envelope(val sharpness: Float, val ms: Int, val peak: Float) : LabSound {
        override val code get() = "$ENVELOPE${sharpness.hundredths()}/${ms}ms/${peak.hundredths()}"
    }

    data class Vendor(val id: Int, val strength: Strength) : LabSound {
        override val code get() = "$VENDOR$id@${strength.level}"
    }

    companion object {
        fun parse(code: String): LabSound? = when {
            code == APP -> App
            code == NONE -> None
            code.startsWith(SYSTEM) -> SystemEffect.entries.find { SYSTEM + it.name.lowercase() == code }?.let(::System)
            code.startsWith(STEPS) -> steps(code.removePrefix(STEPS))
            code.startsWith(ENVELOPE) -> envelope(code.removePrefix(ENVELOPE))
            code.startsWith(VENDOR) -> vendor(code.removePrefix(VENDOR))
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

        private fun vendor(code: String): Vendor? {
            val (id, level) = VendorCode.matchEntire(code)?.destructured ?: return null
            val strength = Strength.entries.find { it.level == level.toIntOrNull() } ?: return null
            return Vendor(id.toIntOrNull() ?: return null, strength)
        }
    }
}

internal fun Float.hundredths(): Float = (this * 100).roundToInt() / 100f

internal class LabPlayer(context: Context, private val app: Haptics) {
    private val executor = Executors.newSingleThreadExecutor()
    private val vendor = VendorHaptics(context)
    private val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator

    /** [now] is what the app plays for the event today. */
    fun play(sound: LabSound, now: Haptic) {
        when (sound) {
            LabSound.App -> app.play(now)
            LabSound.None -> Unit
            is LabSound.System -> play(HapticRendering.Predefined(sound.effect.id))
            is LabSound.Steps -> play(HapticRendering.Composed(sound.steps))
            is LabSound.Envelope ->
                play(HapticRendering.Envelope(sound.sharpness, listOf(EnvelopePoint(sound.peak, sound.ms.toLong()), EnvelopePoint(0f, FALL_MS))))
            is LabSound.Vendor -> executor.execute { vendor.play(sound.id, sound.strength.level) }
        }
    }

    fun play(rendering: HapticRendering) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        executor.execute {
            rendering.effect()?.let { vibrator.vibrate(it, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)) }
        }
    }

    fun stop() = app.stop()

    fun close() = executor.shutdown()
}
