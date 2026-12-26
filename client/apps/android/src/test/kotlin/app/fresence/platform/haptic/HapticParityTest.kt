package app.fresence.platform.haptic

import android.os.VibrationEffect
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticClass
import app.fresence.uikit.HapticPrimitive
import app.fresence.uikit.HapticToken
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

private const val ON_OFF_PULSE_MS = 20L
private const val AMPLITUDE_PULSE_MS = 20L
private const val HEAVY_PULSE_MS = 40L

private val ClickAndTick = setOf(HapticPrimitive.CLICK, HapticPrimitive.TICK)

class HapticParityTest {
    private val profiles = mapOf(
        "on-off" to HapticProfile(hasVibrator = true, click = EffectSupport.UNKNOWN),
        "amplitude" to HapticProfile(hasVibrator = true, amplitudeControl = true, click = EffectSupport.NO),
        "vendor" to HapticProfile(hasVibrator = true, amplitudeControl = true, primitives = HapticPrimitive.entries.toSet(), vendor = true),
        "rich" to HapticProfile(hasVibrator = true, amplitudeControl = true, primitives = HapticPrimitive.entries.toSet(), click = EffectSupport.YES),
        "rich without system effects" to HapticProfile(hasVibrator = true, amplitudeControl = true, primitives = ClickAndTick, click = EffectSupport.NO),
        "rich without amplitude" to HapticProfile(hasVibrator = true, primitives = ClickAndTick, click = EffectSupport.NO),
    )

    @Test
    fun everyEventPlaysWithinItsClassLimitsOnEveryClass() {
        for ((name, profile) in profiles) {
            for (systemConstants in listOf(false, true)) {
                for (haptic in Haptic.entries) {
                    val rendering = render(profile, haptic.token, haptic.vendor, haptic.rich, systemConstants)
                    check(profile, haptic, rendering, systemConstants, "$haptic on $name, system constants $systemConstants")
                }
            }
        }
    }

    private fun check(profile: HapticProfile, haptic: Haptic, rendering: HapticRendering, systemConstants: Boolean, case: String) {
        when (rendering) {
            HapticRendering.Silent -> fail("$case plays nothing")
            HapticRendering.Declined -> {
                assertTrue(systemConstants && haptic.token.hasSystemConstant, "$case declined without a system constant")
                assertTrue(profile.deviceClass == HapticClass.RICH || profile.deviceClass == HapticClass.VENDOR, "$case declined outside rich")
                assertTrue(haptic.token.compose != null, "$case declined with no Compose type")
            }
            is HapticRendering.Vendor -> {
                assertEquals(HapticClass.VENDOR, profile.deviceClass, case)
                check(profile, haptic, rendering.fallback, false, "$case vendor fallback")
            }
            is HapticRendering.Predefined -> assertTrue(profile.systemEffects, "$case predefined without system effects")
            is HapticRendering.Composed -> assertTrue(profile.supports(rendering.steps), "$case composes unsupported primitives ${rendering.steps}")
            is HapticRendering.Pulses -> {
                assertEquals(0L, rendering.timings.first(), case)
                val pulses = rendering.timings.filterIndexed { i, _ -> i % 2 == 1 }
                assertTrue(pulses.all { it in 1..ON_OFF_PULSE_MS }, "$case on-off pulses $pulses")
            }
            is HapticRendering.Waveform -> {
                assertTrue(profile.amplitudeControl, "$case waveform without amplitude control")
                if (haptic.token != HapticToken.RISE) {
                    val limit = if (haptic.token == HapticToken.HEAVY || haptic.token == HapticToken.LAND) HEAVY_PULSE_MS else AMPLITUDE_PULSE_MS
                    val pulses = runs(rendering.segments)
                    assertTrue(pulses.all { it <= limit }, "$case amplitude pulses $pulses")
                }
            }
            is HapticRendering.Envelope -> assertEquals(HapticToken.RISE, haptic.token, case)
        }
    }

    private fun runs(segments: List<Segment>): List<Long> = buildList {
        var run = 0L
        for (segment in segments) {
            if (segment.amplitude > 0) {
                run += segment.ms
            } else if (run > 0) {
                add(run)
                run = 0
            }
        }
        if (run > 0) add(run)
    }

    @Test
    fun menuHoverOnACheapPhoneIsNotASystemDefault() {
        val rendering = render(profiles.getValue("on-off"), Haptic.MENU_HOVERED.token, null, null, systemConstants = true)
        assertEquals(HapticRendering.Pulses(listOf(0, 20)), rendering)
    }

    @Test
    fun rejectOnAnOnOffPhoneIsTwoShortPulsesWithAGap() {
        val rendering = render(profiles.getValue("on-off"), HapticToken.REJECT, null, null, systemConstants = true)
        val timings = assertIs<HapticRendering.Pulses>(rendering).timings
        assertEquals(4, timings.size)
        assertTrue(timings[1] <= ON_OFF_PULSE_MS && timings[3] <= ON_OFF_PULSE_MS && timings[2] > 0)
    }

    @Test
    fun missingLowTickFallsToAmplitude() {
        val rendering = render(profiles.getValue("rich without system effects"), HapticToken.LAND, null, null, systemConstants = true)
        assertIs<HapticRendering.Waveform>(rendering)
    }

    @Test
    fun aRichOverrideWithAMissingPrimitiveFallsToTheLowerClass() {
        val peel = Haptic.STICKER_PEEL_TICK
        val rendering = render(profiles.getValue("rich without amplitude"), peel.token, null, peel.rich, systemConstants = true)
        assertIs<HapticRendering.Pulses>(rendering)
    }

    @Test
    fun aOnePlusPlaysTheEffectsPickedByHand() {
        val onePlus = HapticProfile(hasVibrator = true, amplitudeControl = true, click = EffectSupport.YES, vendor = true)
        val events = listOf(
            Haptic.CHOICE_PICKED, Haptic.SCRUB_STEP, Haptic.SWITCH_ON, Haptic.SWITCH_OFF, Haptic.SENT, Haptic.CLIP_SENT,
            Haptic.HOLD_CHARGING, Haptic.HOLD_DONE, Haptic.DROPPED, Haptic.STICKER_LANDED, Haptic.MENU_PICKED, Haptic.SWIPE_ARMED,
            Haptic.STICKER_TORN,
        )
        val played = events.map {
            when (val rendering = render(onePlus, it.token, it.vendor, it.rich, systemConstants = true)) {
                is HapticRendering.Vendor -> listOfNotNull("oplus ${rendering.id}", rendering.strength).joinToString(" at ")
                is HapticRendering.Predefined -> "system ${rendering.id}"
                else -> "$rendering"
            }
        }
        val tick = "system ${VibrationEffect.EFFECT_TICK}"
        val heavy = "system ${VibrationEffect.EFFECT_HEAVY_CLICK}"
        val sends = listOf("oplus 73", "oplus 73")
        val drops = listOf("oplus 13", "oplus 13")
        assertEquals(
            listOf("oplus 0", tick, "oplus 0", "oplus 0") + sends + "oplus 527 at 2400" + heavy + drops + "oplus 1" + "oplus 154" + "oplus 53",
            played,
        )
    }

    @Test
    fun aPixelPlaysTheEffectsPickedByHand() {
        val pixel = profiles.getValue("rich")
        val events = listOf(
            Haptic.CHOICE_PICKED, Haptic.SENT, Haptic.SEND_FAILED, Haptic.SWIPE_ARMED, Haptic.SWITCH_ON, Haptic.SWITCH_OFF,
            Haptic.STICKER_TORN, Haptic.HOLD_CHARGING, Haptic.MENU_PICKED, Haptic.SCRUB_STEP, Haptic.DROPPED,
        )
        val played = events.map {
            when (val rendering = render(pixel, it.token, it.vendor, it.rich, systemConstants = true)) {
                is HapticRendering.Composed -> rendering.steps.joinToString("+") { s -> "${s.primitive.name.lowercase()}@${s.scale}/${s.delayMs}" }
                is HapticRendering.Predefined -> "system ${rendering.id}"
                else -> "$rendering"
            }
        }
        assertEquals(
            listOf(
                "system ${VibrationEffect.EFFECT_TICK}",
                "tick@0.5/0+click@1.0/50",
                "click@1.0/0+click@0.8/60+click@0.6/60",
                "system ${VibrationEffect.EFFECT_CLICK}",
                "click@0.7/0",
                "click@0.4/0+tick@0.4/40",
                "tick@0.5/0+tick@0.7/30+click@1.0/30",
                "quick_rise@0.5/0+quick_rise@1.0/0",
                "system ${VibrationEffect.EFFECT_CLICK}",
                "low_tick@0.5/0",
                "system ${VibrationEffect.EFFECT_HEAVY_CLICK}",
            ),
            played,
        )
    }

    @Test
    fun sameTokenSameFeel() {
        val profile = profiles.getValue("rich")
        assertEquals(
            render(profile, Haptic.SCRUB_STEP.token, Haptic.SCRUB_STEP.vendor, Haptic.SCRUB_STEP.rich, false),
            render(profile, Haptic.ZOOM_STEP.token, Haptic.ZOOM_STEP.vendor, Haptic.ZOOM_STEP.rich, false),
        )
    }
}
