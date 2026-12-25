package app.fresence.uikit

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HapticsTest {
    private var nowMs = 0L
    private val played = mutableListOf<Haptic>()
    private val composed = mutableListOf<HapticFeedbackType>()
    private val compose = object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            composed += hapticFeedbackType
        }
    }

    private fun engine(deviceClass: HapticClass, accepts: Boolean = true) = object : HapticEngine {
        override val deviceClass = deviceClass

        override fun play(haptic: Haptic): Boolean {
            played += haptic
            return accepts
        }

        override fun stop() = Unit
    }

    private fun haptics(deviceClass: HapticClass, accepts: Boolean = true) = Haptics(engine(deviceClass, accepts), compose) { nowMs }

    @Test
    fun noOnOffPulseIsTooShortForAMotorToBeFelt() {
        HapticToken.entries.forEach { token ->
            val vibrations = token.pulses.filterIndexed { index, _ -> index % 2 == 0 }
            assertTrue(vibrations.all { it >= 20 }, "$token ${token.pulses}")
        }
    }

    @Test
    fun fastScrubOnAnOnOffPhonePlaysAtMostThreeTicks() {
        val haptics = haptics(HapticClass.ON_OFF)
        repeat(10) {
            nowMs = it * 10L
            haptics.play(Haptic.SCRUB_STEP)
        }
        assertEquals(3, played.size)
    }

    @Test
    fun confirmRightAfterATickPlays() {
        val haptics = haptics(HapticClass.RICH)
        haptics.play(Haptic.SCRUB_STEP)
        nowMs = 5
        haptics.play(Haptic.SENT)
        assertEquals(listOf(Haptic.SCRUB_STEP, Haptic.SENT), played)
    }

    @Test
    fun aTickAndAFrequentTickShareTheInterval() {
        val haptics = haptics(HapticClass.AMPLITUDE)
        haptics.play(Haptic.MENU_HOVERED)
        nowMs = 20
        haptics.play(Haptic.ZOOM_STEP)
        nowMs = 25
        haptics.play(Haptic.ZOOM_STEP)
        assertEquals(listOf(Haptic.MENU_HOVERED, Haptic.ZOOM_STEP), played)
    }

    @Test
    fun aDeclinedEventPlaysItsTokensComposeType() {
        haptics(HapticClass.RICH, accepts = false).play(Haptic.SWIPE_ARMED)
        assertEquals(listOf(HapticFeedbackType.GestureThresholdActivate), composed)
    }

    @Test
    fun aPhoneWithoutAVibratorPlaysNothing() {
        haptics(HapticClass.NONE, accepts = false).play(Haptic.SENT)
        assertEquals(emptyList(), played)
        assertEquals(emptyList(), composed)
    }

    @Test
    fun withoutAnEngineEveryTickReachesCompose() {
        val haptics = Haptics(null, compose) { nowMs }
        repeat(5) { haptics.play(Haptic.SCRUB_STEP) }
        assertEquals(List(5) { HapticFeedbackType.SegmentFrequentTick }, composed)
    }
}
