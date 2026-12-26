package app.fresence.platform.haptic

import android.app.Application
import android.content.Context
import android.os.VibrationEffect.Composition
import android.os.Vibrator
import android.os.VibratorManager
import app.fresence.client.RecordingLogger
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticClass
import app.fresence.uikit.HapticPrimitive
import app.fresence.uikit.HapticToken
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.Executor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class RichHapticsTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val vibrator: Vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
    private val queue = ArrayDeque<Runnable>()
    private val executor = Executor { queue.addLast(it) }
    private val log = RecordingLogger()

    private fun runQueued() {
        while (queue.isNotEmpty()) queue.removeFirst().run()
    }

    private fun started(): RichHaptics = RichHaptics(context, log, executor).also { runQueued() }

    private fun richMotor() {
        shadowOf(vibrator).setHasAmplitudeControl(true)
        shadowOf(vibrator).setSupportedPrimitives(listOf(Composition.PRIMITIVE_CLICK, Composition.PRIMITIVE_TICK))
    }

    @Test
    fun aCheapMotorIsOnOff() {
        assertEquals(HapticClass.ON_OFF, started().deviceClass)
    }

    @Test
    fun amplitudeControlWithoutPrimitivesIsAmplitude() {
        shadowOf(vibrator).setHasAmplitudeControl(true)
        assertEquals(HapticClass.AMPLITUDE, started().deviceClass)
    }

    @Test
    fun clickAndTickPrimitivesAreRich() {
        richMotor()
        assertEquals(HapticClass.RICH, started().deviceClass)
    }

    @Test
    fun noVibratorIsNoneAndNothingPlays() {
        shadowOf(vibrator).setHasVibrator(false)
        val haptics = started()
        assertEquals(HapticClass.NONE, haptics.deviceClass)
        haptics.play(Haptic.SENT)
        runQueued()
        assertFalse(shadowOf(vibrator).isVibrating)
    }

    @Test
    fun oneplusWithPrimitivesIsVendor() {
        val primitives = setOf(HapticPrimitive.CLICK, HapticPrimitive.TICK)
        assertEquals(HapticClass.VENDOR, HapticProfile(hasVibrator = true, primitives = primitives, vendor = true).deviceClass)
    }

    @Test
    fun aHalWithPrimitivesAnsweringUnknownPlaysSystemEffects() {
        val primitives = setOf(HapticPrimitive.CLICK, HapticPrimitive.TICK)
        val profile = HapticProfile(hasVibrator = true, primitives = primitives, click = EffectSupport.UNKNOWN)
        assertEquals(HapticClass.RICH, profile.deviceClass)
        assertTrue(profile.systemEffects)
        assertFalse(profile.copy(primitives = emptySet()).systemEffects)
    }

    @Test
    fun theProfileIsLoggedOncePerProcess() {
        richMotor()
        val haptics = started()
        haptics.play(Haptic.CLIP_STARTED)
        haptics.play(Haptic.HOLD_DONE)
        runQueued()
        val lines = log.fields("info:haptic_profile")
        assertEquals(1, lines.size)
        assertEquals("rich", lines.single()["class"])
        assertEquals("click,tick", lines.single()["primitives"])
        assertEquals(35, lines.single()["api"])
        assertEquals(true, lines.single()["amplitude_control"])
    }

    @Test
    fun aHoldPulseDoesNotCallTheVibratorOnTheCallingThread() {
        val haptics = started()
        assertTrue(haptics.play(HapticToken.RISE))
        assertFalse(shadowOf(vibrator).isVibrating)
        runQueued()
        assertTrue(shadowOf(vibrator).isVibrating)
    }

    @Test
    fun aStopDoesNotCallTheVibratorOnTheCallingThread() {
        val haptics = started()
        haptics.play(HapticToken.RISE)
        runQueued()
        haptics.stop()
        assertFalse(shadowOf(vibrator).isCancelled)
        runQueued()
        assertTrue(shadowOf(vibrator).isCancelled)
    }

    @Test
    fun pulsesAndAStopBetweenThemAreQueuedInCallOrder() {
        val haptics = started()
        haptics.play(HapticToken.CLICK)
        haptics.stop()
        haptics.play(HapticToken.HEAVY)
        assertEquals(3, queue.size)
        runQueued()
        assertTrue(shadowOf(vibrator).isVibrating)
    }

    @Test
    fun aTokenWithASystemConstantOnARichPhoneIsDeclinedAtOnce() {
        richMotor()
        val haptics = started()
        assertFalse(haptics.play(HapticToken.THRESHOLD_OFF))
        assertTrue(queue.isEmpty())
    }

    @Test
    fun beforeTheProfileIsReadATokenPlaysOnTheHapticsThread() {
        richMotor()
        val haptics = RichHaptics(context, log, executor)
        assertTrue(haptics.play(HapticToken.CONFIRM))
        runQueued()
        assertTrue(shadowOf(vibrator).isVibrating)
    }
}
