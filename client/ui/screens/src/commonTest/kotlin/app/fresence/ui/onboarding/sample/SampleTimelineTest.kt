package app.fresence.ui.onboarding.sample

import app.fresence.ui.onboarding.SampleTimeline
import app.fresence.ui.onboarding.SampleTimeline.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val Sweep = 90.minutes
private val Step = 1.seconds

private fun SampleTimeline.Companion.at(seconds: Int) = SampleTimeline(seconds.seconds)

private fun seconds(until: Duration = Sweep) = (0..until.inWholeSeconds.toInt())

class SampleTimelineTest {
    @Test
    fun somethingChangesInEveryMinuteForAsLongAsTheSamplesShow() {
        seconds().forEach { t ->
            val now = SampleTimeline.at(t).changes
            val later = SampleTimeline.at(t + 60).changes
            assertTrue(later > now, "nothing changed between ${t}s and ${t + 60}s")
        }
    }

    @Test
    fun noTwoChangesFallWithinTwentySeconds() {
        seconds().forEach { t ->
            val burst = SampleTimeline.at(t + 19).changes - SampleTimeline.at(t).changes
            assertTrue(burst <= 1, "$burst changes within 19 s from ${t}s")
        }
    }

    @Test
    fun theGapsBetweenChangesStayBetweenTwentyAndSixtySecondsAcrossLaps() {
        val times = seconds().filter { SampleTimeline.at(it).changes > SampleTimeline.at(it - 1).changes }
        assertTrue(times.size > 100)
        times.zipWithNext { a, b -> assertTrue(b - a in 20..60, "gap of ${b - a} s before ${b}s") }
        assertTrue(times.first() <= 60)
    }

    @Test
    fun aLapEndsWhereTheNextBeginsWithNoJumpInTheRunningValues() {
        val lap = SampleTimeline.LAP.inWholeSeconds.toInt()
        listOf(lap, 2 * lap, 3 * lap).forEach { wrap ->
            val before = SampleTimeline.at(wrap - 1)
            val after = SampleTimeline.at(wrap)
            if (before.matching && after.matching) assertEquals(before.matchTime + Step, after.matchTime)
            if (!before.matching && !after.matching) assertEquals(before.musicTime + Step, after.musicTime)
            assertEquals(before.mayaPosition + Step, after.mayaPosition)
            assertEquals(before.laptop, after.laptop)
            assertEquals(before.flightStep, after.flightStep)
            assertEquals(before.ilyaPosts.map { it.seed }, after.ilyaPosts.map { it.seed })
            assertEquals(before.away, after.away)
        }
    }

    @Test
    fun theRunningValuesAdvanceOneSecondPerSecondBetweenChanges() {
        seconds().forEach { t ->
            val before = SampleTimeline.at(t)
            val after = SampleTimeline.at(t + 1)
            if (after.changes != before.changes) return@forEach
            if (before.matching) assertEquals(before.matchTime + Step, after.matchTime)
            if (!before.matching) assertEquals(before.musicTime + Step, after.musicTime)
            assertEquals(before.mayaPosition + Step, after.mayaPosition)
        }
    }

    @Test
    fun theOpeningStateIsTheStaticFirstHome() {
        val start = SampleTimeline.Still
        assertTrue(start.matching)
        assertEquals(67.minutes, start.matchTime)
        assertEquals(SampleTimeline.Charge(0.34f, charging = true), start.laptop)
        assertEquals(1, start.ilyaPosts.size)
        assertFalse(start.ilyaPosts.single().clip)
        assertEquals(0, start.flightStep)
        assertFalse(start.mayaSecondTrack)
        assertFalse(start.airIsClean)
        assertFalse(start.away)
        assertEquals(0L, start.changes)
    }

    @Test
    fun theMatchEndsAndStartsAgainSoTheGameSlotIsNeverBare() {
        val lap = SampleTimeline.LAP.inWholeSeconds.toInt()
        val flips = seconds((3 * lap).seconds).map { SampleTimeline.at(it).matching }.zipWithNext().count { (a, b) -> a != b }
        assertEquals(6, flips)
    }

    @Test
    fun aSampleGoesIncognitoAndComesBackEveryLap() {
        val lap = SampleTimeline.LAP.inWholeSeconds.toInt()
        repeat(4) { n ->
            val inside = (0 until lap).map { SampleTimeline.at(n * lap + it) }
            assertTrue(inside.any { it.away }, "lap $n never goes incognito")
            assertFalse(inside.first().away, "lap $n starts away")
            assertFalse(SampleTimeline.at((n + 1) * lap).away, "lap $n ends away")
        }
        assertEquals(1L, SampleTimeline.at(lap).count(Kind.MayaBack))
    }

    @Test
    fun theBatteryDrainsOnePercentAtATimeAndChargesBackWithoutAJump() {
        var last = SampleTimeline.at(0)
        seconds().forEach { t ->
            val now = SampleTimeline.at(t)
            assertTrue(kotlin.math.abs(now.laptop.level - last.laptop.level) < 0.0101f)
            last = now
        }
    }

    @Test
    fun theFlightLandsAndTheNextOneTakesOffAfterTheLastStep() {
        val runs = seconds().map { SampleTimeline.at(it).flightStep }.zipWithNext().filter { (a, b) -> a != b }.map { it.second }
        assertEquals((1 until SampleTimeline.FLIGHT_STEPS).toList() + 0, runs.take(SampleTimeline.FLIGHT_STEPS))
    }

    @Test
    fun ilyaPostsOnePhotoOrClipAtEachPostBeatAndEveryThirdIsAClip() {
        val lap = SampleTimeline.LAP.inWholeSeconds.toInt()
        val seen = mutableListOf<SampleTimeline.Post>()
        seconds((6 * lap).seconds).forEach { t ->
            val posts = SampleTimeline.at(t).ilyaPosts
            val newest = posts.first()
            if (seen.none { it.seed == newest.seed }) seen += newest
        }
        assertEquals(1 + 6, seen.size)
        assertEquals(listOf(false, false, true, false, false, true, false), seen.map { it.clip })
    }

    @Test
    fun ilyaShowsTheThreeNewestPostsNewestFirstAndNoTwoShareAnId() {
        seconds().forEach { t ->
            val posts = SampleTimeline.at(t).ilyaPosts
            assertTrue(posts.size <= SampleTimeline.POSTS_SHOWN)
            assertEquals(posts.map { it.seed }.distinct().size, posts.size, "two posts share a seed at ${t}s")
            assertEquals(posts.sortedBy { it.ago }.map { it.seed }, posts.map { it.seed }, "posts out of order at ${t}s")
            assertTrue(posts.all { it.ago < SampleTimeline.POST_LIFE }, "an expired post shows at ${t}s")
        }
    }

    @Test
    fun aNewPostIsMinutesOldWhenItArrivesAndAgesWithTheTimeline() {
        val beat = 225
        val before = SampleTimeline.at(beat - 1).ilyaPosts
        val arrived = SampleTimeline.at(beat).ilyaPosts
        val later = SampleTimeline.at(beat + 60).ilyaPosts
        assertEquals(before.size + 1, arrived.size)
        assertEquals(0.seconds, arrived.first().ago)
        assertEquals(60.seconds, later.first { it.seed == arrived.first().seed }.ago)
    }
}
