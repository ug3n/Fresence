package app.fresence.platform.haptic

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import app.fresence.client.runtime.Logger
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticClass
import app.fresence.uikit.HapticEngine
import app.fresence.uikit.HapticStep
import app.fresence.uikit.HapticToken
import java.util.concurrent.Executor
import java.util.concurrent.Executors

private fun hapticThread(task: Runnable) = Thread(task, "haptics").apply { isDaemon = true }

class RichHaptics(private val context: Context, private val log: Logger, private val executor: Executor = Executors.newSingleThreadExecutor(::hapticThread)) :
    HapticEngine {
    private val vibrator: Vibrator? = context.getSystemService(VibratorManager::class.java)?.defaultVibrator

    private val vendor = VendorHaptics(context)

    @Volatile
    private var profile: HapticProfile? = null

    init {
        executor.execute { profile() }
    }

    private fun profile(): HapticProfile = profile
        ?: readHapticProfile(vibrator, vendor.available).also {
            profile = it
            log.info("haptic_profile", *it.logFields())
        }

    override val deviceClass: HapticClass get() = profile?.deviceClass ?: HapticClass.RICH

    override fun play(haptic: Haptic): Boolean = play(haptic.token, haptic.vendor, haptic.rich)

    // Until the profile is read on the haptics thread nothing is declined: the token renders there without system constants.
    fun play(token: HapticToken, vendorId: Int? = null, rich: List<HapticStep>? = null): Boolean {
        val vibrator = vibrator ?: return false
        val known = profile
        if (known == null) {
            executor.execute { deliver(vibrator, render(profile(), token, vendorId, rich, systemConstants = false)) }
            return true
        }
        val rendering = render(known, token, vendorId, rich, systemConstants = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        if (rendering == HapticRendering.Declined) return false
        executor.execute { deliver(vibrator, rendering) }
        return true
    }

    override fun stop() {
        val vibrator = vibrator ?: return
        executor.execute { vibrator.cancel() }
    }

    private fun deliver(vibrator: Vibrator, rendering: HapticRendering) {
        if (rendering is HapticRendering.Vendor) {
            if (!vendor.play(rendering.id, rendering.strength)) deliver(vibrator, rendering.fallback)
            return
        }
        rendering.effect()?.let { vibrateAsTouch(vibrator, it) }
    }

    // performHapticFeedback skips the vibration when the user turned touch feedback off, a direct Vibrator call does not:
    // from Android 13 USAGE_TOUCH applies that setting, before it the app has to read it itself.
    private fun vibrateAsTouch(vibrator: Vibrator, effect: VibrationEffect) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            return
        }
        @Suppress("DEPRECATION")
        val enabled = Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
        if (!enabled) return
        val touch = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build()
        @Suppress("DEPRECATION")
        vibrator.vibrate(effect, touch)
    }
}
