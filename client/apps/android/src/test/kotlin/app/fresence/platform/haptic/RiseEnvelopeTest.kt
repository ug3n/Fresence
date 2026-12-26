package app.fresence.platform.haptic

import android.app.Application
import android.os.VibrationEffect
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticPrimitive
import app.fresence.uikit.HapticStep
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val PixelLimits = EnvelopeLimits(maxSize = 16, maxDurationMs = 1000, minPointMs = 20, maxPointMs = 1000)

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class RiseEnvelopeTest {
    private val rich = HapticProfile(hasVibrator = true, amplitudeControl = true, primitives = HapticPrimitive.entries.toSet(), click = EffectSupport.YES)

    private fun holdCharging(profile: HapticProfile) = render(profile, Haptic.HOLD_CHARGING.token, null, null, systemConstants = true)

    @Test
    fun holdChargingOnAPhoneWithEnvelopesPlaysOneRisingEnvelope() {
        val envelope = assertIs<HapticRendering.Envelope>(holdCharging(rich.copy(envelopes = PixelLimits)))
        val intensities = envelope.points.map { it.intensity }
        assertEquals(intensities.dropLast(1).sorted(), intensities.dropLast(1))
        assertEquals(1f, intensities[intensities.size - 2])
        assertEquals(0f, intensities.last())
        assertEquals(PixelLimits.minPointMs, envelope.points.last().ms)
        assertIs<VibrationEffect>(envelope.effect())
    }

    @Test
    fun holdingACardOnARichPhoneRisesInsteadOfClicking() {
        val rises = listOf(HapticStep(HapticPrimitive.QUICK_RISE, 0.5f), HapticStep(HapticPrimitive.QUICK_RISE))
        assertEquals(HapticRendering.Composed(rises), holdCharging(rich))
    }

    @Test
    fun theEnvelopeStaysWithinTheMotorsLimits() {
        val tight = EnvelopeLimits(maxSize = 4, maxDurationMs = 300, minPointMs = 30, maxPointMs = 100)
        val envelope = assertNotNull(riseEnvelope(tight))
        assertTrue(envelope.points.size <= tight.maxSize)
        assertTrue(envelope.points.all { it.ms in tight.minPointMs..tight.maxPointMs })
        assertTrue(envelope.points.sumOf { it.ms } <= tight.maxDurationMs)
        assertNull(riseEnvelope(tight.copy(maxSize = 1)))
    }

    @Test
    fun withoutEnvelopesARiseRampsInStepsTheMotorKeepsAndFallsBeforeItStops() {
        val amplitude = HapticProfile(hasVibrator = true, amplitudeControl = true)
        val segments = assertIs<HapticRendering.Waveform>(holdCharging(amplitude)).segments
        val ramp = segments.take(segments.indexOfFirst { it.amplitude == 255 } + 1)
        assertEquals(ramp.map { it.amplitude }.sorted(), ramp.map { it.amplitude })
        assertTrue(ramp.size > 1)
        assertTrue(ramp.all { it.ms >= 50 })
        assertTrue(ramp.sumOf { it.ms } <= 300)
        assertEquals(listOf(127, 0), segments.drop(ramp.size).map { it.amplitude })
    }

    @Test
    fun aRiseOnAnOppoMotorWithoutItsEffectFallsBackToAShortRamp() {
        val oneplus = HapticProfile(hasVibrator = true, amplitudeControl = true, click = EffectSupport.YES, vendor = true)
        val segments = assertIs<HapticRendering.Waveform>(assertIs<HapticRendering.Vendor>(holdCharging(oneplus)).fallback).segments
        assertTrue(segments.sumOf { it.ms } <= 400)
    }

    @Test
    fun anOnOffPhoneTicksOnceForARise() {
        assertEquals(HapticRendering.Pulses(listOf(0, 20)), holdCharging(HapticProfile(hasVibrator = true)))
    }
}
