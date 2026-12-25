package app.fresence.ui.splash

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import app.fresence.ui.platform.AppIcon
import java.io.File
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private val SplashIcon = Rect(138f, 800f, 942f, 1604f)
private val CardAvatar = Rect(90f, 260f, 200f, 370f)
private val IconFrame = SplashFrame(SplashIcon, Color.Black, Color.White)
private val Shape = listOf(Offset(10f, 0f), Offset(0f, 14f), Offset(-9f, -9f))

class SplashLandingTest {
    @Test
    fun onlyTheFirstLaunchWithTheDefaultIconAndAnimationsLands() {
        assertTrue(landsTheSplash(launchShown = false, AppIcon.RINGS, animates = true))
        assertFalse(landsTheSplash(launchShown = true, AppIcon.RINGS, animates = true), "a second launch")
        assertFalse(landsTheSplash(launchShown = false, AppIcon.GHOST, animates = true))
        assertFalse(landsTheSplash(launchShown = false, AppIcon.WREATH, animates = true))
        assertFalse(landsTheSplash(launchShown = false, icon = null, animates = true))
        assertFalse(landsTheSplash(launchShown = false, AppIcon.RINGS, animates = false), "reduced motion")
    }

    @Test
    fun theLetterFliesFromTheHeldFrameAndTheWavesLeaveAfterTheLanding() {
        val landing = SplashLanding()
        assertTrue(landing.covering)
        assertTrue(landing.hold(IconFrame) {})

        landing.on(LandingEvent.TakeOff(placed = true))
        assertIs<LandingPhase.Flying>(landing.phase)
        assertTrue(landing.covering, "the card's own letter shows during the flight")

        landing.on(LandingEvent.Finished)
        assertIs<LandingPhase.Waving>(landing.phase)
        assertFalse(landing.covering)

        landing.on(LandingEvent.Finished)
        assertEquals(LandingPhase.Gone, landing.phase)
    }

    @Test
    fun aCardWithoutAPlaceFadesTheFrameAsTheSplashDid() {
        val landing = SplashLanding()
        landing.hold(IconFrame) {}

        landing.takeOff()

        assertIs<LandingPhase.Fading>(landing.phase)
        assertFalse(landing.covering)
        landing.on(LandingEvent.Finished)
        assertEquals(LandingPhase.Gone, landing.phase)
    }

    @Test
    fun noCoverOutlivesItsWait() {
        assertIs<LandingPhase.Fading>(LandingPhase.Held(IconFrame).on(LandingEvent.Expired))
        assertEquals(LandingPhase.Gone, LandingPhase.UnderSplash.on(LandingEvent.Expired))
        val late = SplashLanding().apply { on(LandingEvent.Expired) }
        assertFalse(late.hold(IconFrame) {}, "a splash handed over too late still has to fade")
    }

    @Test
    fun aTouchGoesToTheEndOnceTheSplashIsHandedOver() {
        val phases = listOf(LandingPhase.Held(IconFrame), LandingPhase.Flying(IconFrame), LandingPhase.Fading(IconFrame))
        phases.forEach { assertEquals(LandingPhase.Gone, it.on(LandingEvent.Touch), "$it") }
        assertEquals(LandingPhase.UnderSplash, LandingPhase.UnderSplash.on(LandingEvent.Touch), "a tap on the system splash cancelled the flight")
        assertEquals(LandingPhase.Gone, LandingPhase.Gone.on(LandingEvent.TakeOff(placed = true)))
        assertEquals(LandingPhase.Gone, LandingPhase.Gone.on(LandingEvent.Splash(IconFrame)))
    }

    @Test
    fun theFlightStartsOnTheSplashsLastFrame() {
        assertEquals(SplashIcon.center, letterCenter(SplashIcon.center, CardAvatar.center, x = 0f, y = 0f))
        val outer = outerRing(x = 0f, gather = 0f, wave = 0f)
        val middle = middleRing(x = 0f, gather = 0f, wave = 0f)
        assertEquals(listOf(1f, 0f, 0.3f), listOf(outer.scale, outer.degrees + 0f, outer.alpha))
        assertEquals(listOf(1f, 0f, 0.6f), listOf(middle.scale, middle.degrees + 0f, middle.alpha))
        assertEquals(Shape.map { it * 7f }, letterBody(Shape, unit = 7f, radius = 55f, x = 0f))
    }

    @Test
    fun theFlightEndsExactlyOnTheAvatar() {
        assertEquals(CardAvatar.center, letterCenter(SplashIcon.center, CardAvatar.center, x = 1f, y = 1f))
        letterBody(Shape, unit = 7f, radius = CardAvatar.width / 2, x = 1f).forEach {
            assertEquals(CardAvatar.width / 2, hypot(it.x, it.y), 0.01f)
        }
    }

    @Test
    fun theHeldFrameDrawsTheFirstSplashIconsShapes() {
        val icon = File("../../apps/android/src/main/res/drawable/splash_icon_still.xml").readText()
        val paths = Regex("pathData=\"(M[^\"]+)\"").findAll(icon).map { it.groupValues[1] }.toList()

        assertEquals(listOf(SPLASH_OUTER_RING, SPLASH_MIDDLE_RING, SPLASH_CENTER), paths)
    }
}
