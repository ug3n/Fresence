package app.fresence.web

import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticClass
import app.fresence.uikit.HapticEngine
import app.fresence.uikit.pulses

private fun vibrationSupported(): Boolean = js("typeof navigator.vibrate === 'function'")

private fun vibrate(patternCsv: String): Boolean = js("navigator.vibrate(patternCsv.split(',').map(Number))")

/** Compose's own web haptics vibrate for a few milliseconds, which a phone motor does not turn into anything a hand feels. */
internal class WebHaptics private constructor() : HapticEngine {
    override val deviceClass = HapticClass.ON_OFF

    override fun play(haptic: Haptic): Boolean = vibrate(haptic.token.pulses.joinToString(","))

    override fun stop() {
        vibrate("0")
    }

    companion object {
        fun takeIfSupported(): WebHaptics? = if (vibrationSupported()) WebHaptics() else null
    }
}
