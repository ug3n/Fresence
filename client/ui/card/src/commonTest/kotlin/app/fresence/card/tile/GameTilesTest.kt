package app.fresence.card.tile

import app.fresence.model.toWire
import fresence.content.v1.GameArt
import fresence.content.v1.GameSession
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.asTimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class GameTilesTest {
    private val day = Instant.parse("2026-09-28T00:00:00Z")
    private val utc = TimeZone.UTC

    private fun session(from: Duration, to: Duration?) = GameSession(
        name = "Hades II",
        started_at = (day + from).toWire(),
        ended_at = to?.let { (day + it).toWire() },
    )

    private val twoSessions = listOf(session(19.hours + 10.minutes, 19.hours + 55.minutes), session(21.hours + 10.minutes, null))

    @Test
    fun eveningWindowStartsAtTheHourOfTheFirstSessionAndReachesTheNextHour() {
        val evening = evening(twoSessions, day + 22.hours + 34.minutes, utc)
        assertEquals(day + 19.hours, evening.from)
        assertEquals(day + 25.hours, evening.to)
    }

    @Test
    fun eveningWindowIsAtLeastSixHoursAndGrowsWithTheNow() {
        val short = evening(listOf(session(20.hours, null)), day + 20.hours + 30.minutes, utc)
        assertEquals(6.hours, short.to - short.from)
        val late = evening(listOf(session(14.hours, null)), day + 23.hours + 30.minutes, utc)
        assertEquals(day + 14.hours, late.from)
        assertEquals(day + 26.hours, late.to)
    }

    @Test
    fun eveningWindowFollowsTheLocalHour() {
        val plus530 = UtcOffset(hours = 5, minutes = 30).asTimeZone()
        val evening = evening(listOf(session(20.hours, null)), day + 20.hours + 10.minutes, plus530)
        assertEquals(day + 19.hours + 30.minutes, evening.from)
    }

    @Test
    fun labelsSitOnWholeStepsAndCoverTheWholeWindow() {
        val evening = evening(listOf(session(19.hours, null)), day + 21.hours, utc)
        assertEquals(listOf(19, 21, 23, 25).map { day + it.hours }, evening.labels)
        val long = evening(listOf(session(8.hours, null)), day + 20.hours, utc)
        assertTrue(long.labels.size <= 4)
        assertEquals(long.to, long.labels.last())
    }

    @Test
    fun segmentsAreShareOfTheWindowAndOnlyTheOpenSessionIsCurrent() {
        val evening = evening(listOf(session(19.hours, 20.hours), session(22.hours, null)), day + 22.hours + 30.minutes, utc)
        assertEquals(EveningSegment(0f, 1f / 6, current = false), evening.segments[0])
        assertEquals(EveningSegment(0.5f, 3.5f / 6, current = true), evening.segments[1])
    }

    @Test
    fun totalAddsEverySessionUpToNow() {
        val evening = evening(twoSessions, day + 22.hours + 34.minutes, utc)
        assertEquals(45.minutes + 1.hours + 24.minutes, evening.total)
    }

    @Test
    fun aSessionStartedDaysAgoKeepsTheWindowToTheLastThirtySixHours() {
        val now = day + 22.hours + 30.minutes
        val evening = evening(listOf(session(-48.hours, null)), now, utc)
        assertEquals(day + 23.hours - 36.hours, evening.from)
        assertEquals(day + 23.hours, evening.to)
        assertEquals(12.hours, evening.labelStep)
        assertEquals(EveningSegment(0f, 35.5f / 36, current = true), evening.segments.single())
        assertEquals(70.hours + 30.minutes, evening.total)
    }

    private val allArt = GameArt(cover = "capsule", header_ = "header", hero = "hero", logo = "logo")

    @Test
    fun aCoverTakesTheCapsuleThenTheHeaderAndNeverTheHero() {
        assertEquals(listOf("capsule", "header"), gamePictures(allArt, cover = true, wide = false))
        assertEquals(listOf("header"), gamePictures(GameArt(header_ = "header", hero = "hero"), cover = true, wide = false))
        assertEquals(emptyList(), gamePictures(GameArt(hero = "hero"), cover = true, wide = false))
    }

    @Test
    fun aWideTileTakesTheHeroOnlyWhenTheLogoCanSitOnIt() {
        assertEquals(listOf("hero", "header"), gamePictures(allArt, cover = false, wide = true))
        assertEquals(listOf("header", "hero"), gamePictures(allArt.copy(logo = ""), cover = false, wide = true))
        assertEquals(listOf("header", "hero"), gamePictures(allArt, cover = false, wide = false))
    }

    @Test
    fun aTileWithoutArtHasNoPictures() {
        assertEquals(emptyList(), gamePictures(null, cover = false, wide = true))
        assertEquals(emptyList(), gamePictures(GameArt(logo = "logo"), cover = false, wide = true))
    }
}
