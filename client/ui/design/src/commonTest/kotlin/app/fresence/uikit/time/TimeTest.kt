package app.fresence.uikit.time

import app.fresence.model.toWire
import app.fresence.uikit.minuteOf
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.TimeMode
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class TimeTest {
    private val now = Instant.parse("2026-09-27T12:00:00Z")

    @Test
    fun aFreshSevenDayInviteReadsSevenDaysNotSix() {
        assertEquals(Span(SpanUnit.DAYS, 7), leftSpan(7.days - 3.seconds))
        assertEquals(Span(SpanUnit.DAYS, 7), leftSpan(7.days))
        assertEquals(Span(SpanUnit.DAYS, 6), leftSpan(7.days - 2.minutes))
        assertEquals(Span(SpanUnit.NOW, 0), leftSpan(Duration.ZERO))
    }

    @Test
    fun agoRoundsDownToTheLargestWholeUnit() {
        assertEquals(Span(SpanUnit.NOW, 0), ago(now - 59.seconds, now))
        assertEquals(Span(SpanUnit.MINUTES, 1), ago(now - 1.minutes, now))
        assertEquals(Span(SpanUnit.MINUTES, 59), ago(now - 59.minutes - 59.seconds, now))
        assertEquals(Span(SpanUnit.HOURS, 3), ago(now - 3.hours - 40.minutes, now))
        assertEquals(Span(SpanUnit.DAYS, 2), ago(now - 2.days - 23.hours, now))
    }

    @Test
    fun clockAtShiftsByTheOwnerOffset() {
        assertEquals(LocalTime(12, 0), clockAt(now, 0))
        assertEquals(LocalTime(17, 30), clockAt(now, 5 * 3600 + 30 * 60))
        assertEquals(LocalTime(2, 0), clockAt(now, -10 * 3600))
    }

    @Test
    fun anOffsetPastEighteenHoursStopsAtTheEdgeInsteadOfFailing() {
        assertEquals(LocalTime(6, 0), clockAt(now, 100_000))
        assertEquals(LocalTime(18, 0), clockAt(now, Int.MIN_VALUE))
    }

    @Test
    fun agoOfAMomentAheadOfTheViewerClockIsNow() {
        assertEquals(Span(SpanUnit.NOW, 0), ago(now + 5.minutes, now))
    }

    @Test
    fun stopwatchShowsMinutesUnderAnHourAndHoursUnderADay() {
        assertEquals("0:07", clock(7.seconds).text())
        assertEquals("25:13", clock(25.minutes + 13.seconds).text())
        assertEquals("1:05:03", clock(1.hours + 5.minutes + 3.seconds).text())
        assertEquals(Stopwatch.Days(3, 4), stopwatch(3.days + 4.hours + 59.minutes))
        assertEquals(clock(23.hours), stopwatch(23.hours))
    }

    @Test
    fun minuteClockHoldsWithinAMinuteAndMovesOnItsBoundary() {
        assertEquals(now, minuteOf(now + 59.seconds))
        assertEquals(now + 1.minutes, minuteOf(now + 60.seconds))
        assertEquals(now - 1.minutes, minuteOf(now - 1.seconds))
    }

    @Test
    fun untilModeExpiresOnceTheMomentPasses() {
        assertEquals(Direction.UNTIL, direction(TimeMode.TIME_MODE_UNTIL, now + 1.seconds, now))
        assertNull(direction(TimeMode.TIME_MODE_UNTIL, now, now))
    }

    @Test
    fun sinceModeWaitsForTheMoment() {
        assertEquals(Direction.SINCE, direction(TimeMode.TIME_MODE_SINCE, now - 1.hours, now))
        assertNull(direction(TimeMode.TIME_MODE_SINCE, now + 1.hours, now))
    }

    @Test
    fun autoModeCountsDownThenUp() {
        assertEquals(Direction.UNTIL, direction(TimeMode.TIME_MODE_AUTO, now + 1.minutes, now))
        assertEquals(Direction.SINCE, direction(TimeMode.TIME_MODE_AUTO, now - 1.minutes, now))
        assertEquals(Direction.SINCE, direction(TimeMode.TIME_MODE_UNSPECIFIED, now - 1.minutes, now))
    }

    private val track = Media(
        kind = MediaKind.MEDIA_KIND_MUSIC,
        playing = true,
        title = "Song",
        length = 200.seconds.toWire(),
        position = 60.seconds.toWire(),
        position_at = (now - 10.seconds).toWire(),
    )

    @Test
    fun playingMediaTicksFromItsReportedPosition() {
        assertEquals(70.seconds, mediaPosition(track, now))
        assertEquals(0.35f, mediaProgress(track, now))
    }

    @Test
    fun playingMediaStopsAtItsLength() {
        assertEquals(200.seconds, mediaPosition(track, now + 10.minutes))
    }

    @Test
    fun pausedMediaStaysWhereItWas() {
        assertEquals(60.seconds, mediaPosition(track.copy(playing = false), now + 10.minutes))
    }

    @Test
    fun remainingTimeCountsDownToTheEndOfTheTrack() {
        assertEquals(130.seconds, mediaRemaining(track, now))
        assertEquals(Duration.ZERO, mediaRemaining(track, now + 10.minutes))
        assertNull(mediaRemaining(track.copy(length = null), now))
    }

    @Test
    fun mediaWithoutPositionHasNoProgress() {
        assertNull(mediaPosition(track.copy(position = null), now))
        assertNull(mediaProgress(track.copy(length = null), now))
    }

    @Test
    fun positionReportedAheadOfTheViewerClockDoesNotRewind() {
        assertEquals(60.seconds, mediaPosition(track.copy(position_at = (now + 5.seconds).toWire()), now))
    }

    private val hour = 3600

    @Test
    fun nightRunsFromElevenEveningToSevenMorning() {
        assertTrue(isNight(LocalTime(23, 0)))
        assertTrue(isNight(LocalTime(2, 40)))
        assertTrue(isNight(LocalTime(6, 59)))
        assertFalse(isNight(LocalTime(7, 0)))
        assertFalse(isNight(LocalTime(22, 59)))
    }

    @Test
    fun offsetGapIsSignedAndKeepsHalfHours() {
        assertEquals(180, offsetGapMinutes(9 * hour, 6 * hour))
        assertEquals(-120, offsetGapMinutes(4 * hour, 6 * hour))
        assertEquals(-210, offsetGapMinutes(5 * hour + 1800, 9 * hour))
        assertEquals(0, offsetGapMinutes(6 * hour, 6 * hour))
    }

    @Test
    fun hourMinuteKeepsTwoDigitMinutes() {
        assertEquals("1:22", hourMinute(1.hours + 22.minutes))
        assertEquals("0:05", hourMinute(5.minutes))
        assertEquals("0:00", hourMinute(-3.minutes))
    }

    @Test
    fun signedHoursShowsWholeHoursAndHalfHours() {
        assertEquals("+3", signedHours(180))
        assertEquals("-2", signedHours(-120))
        assertEquals("-3:30", signedHours(-210))
        assertEquals("+5:45", signedHours(345))
    }

    @Test
    fun dayShiftComparesCalendarDatesOfBothZones() {
        val lateEvening = Instant.parse("2026-09-30T16:00:00Z")
        val earlyMorning = Instant.parse("2026-09-30T02:00:00Z")
        assertEquals(DayShift.AHEAD, dayShift(lateEvening, 9 * hour, zoneAt(6 * hour)))
        assertEquals(DayShift.BEHIND, dayShift(earlyMorning, -5 * hour, zoneAt(6 * hour)))
        assertEquals(DayShift.SAME, dayShift(lateEvening, 4 * hour, zoneAt(6 * hour)))
    }

    @Test
    fun morningIsCountedFromTheMemberNight() {
        assertEquals(PhaseChange(DayPhase.MORNING, 4.hours + 20.minutes), nextPhaseChange(LocalTime(2, 40)))
        assertEquals(PhaseChange(DayPhase.MORNING, 8.hours), nextPhaseChange(LocalTime(23, 0)))
    }

    @Test
    fun nightFallsAfterTheDay() {
        assertEquals(PhaseChange(DayPhase.NIGHT, 11.hours), nextPhaseChange(LocalTime(12, 0)))
        assertEquals(PhaseChange(DayPhase.NIGHT, 16.hours), nextPhaseChange(LocalTime(7, 0)))
    }

    private fun parts(local: LocalTime) = dayPartsAhead(local).map { Triple(it.from, it.to, it.night) }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun dayPartsAheadStartAtNowAndCoverTheWholeWindow() {
        assertEquals(
            listOf(
                Triple(0.hours, 4.hours + 20.minutes, false),
                Triple(4.hours + 20.minutes, 12.hours + 20.minutes, true),
                Triple(12.hours + 20.minutes, 24.hours, false),
            ),
            parts(LocalTime(18, 40)),
        )
        assertEquals(
            listOf(
                Triple(0.hours, 6.hours + 20.minutes, true),
                Triple(6.hours + 20.minutes, 22.hours + 20.minutes, false),
                Triple(22.hours + 20.minutes, 24.hours, true),
            ),
            parts(LocalTime(0, 40)),
        )
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun dayPartsAheadFollowTheNightBoundaries() {
        assertEquals(listOf(Triple(0.hours, 16.hours, false), Triple(16.hours, 24.hours, true)), parts(LocalTime(7, 0)))
        assertEquals(
            listOf(Triple(0.hours, 1.minutes, true), Triple(1.minutes, 16.hours + 1.minutes, false), Triple(16.hours + 1.minutes, 24.hours, true)),
            parts(LocalTime(6, 59)),
        )
        assertEquals(listOf(Triple(0.hours, 8.hours, true), Triple(8.hours, 24.hours, false)), parts(LocalTime(23, 0)))
        assertEquals(
            listOf(Triple(0.hours, 1.minutes, false), Triple(1.minutes, 8.hours + 1.minutes, true), Triple(8.hours + 1.minutes, 24.hours, false)),
            parts(LocalTime(22, 59)),
        )
        assertEquals(
            listOf(
                Triple(0.hours, 7.hours + 1.minutes, true),
                Triple(7.hours + 1.minutes, 23.hours + 1.minutes, false),
                Triple(23.hours + 1.minutes, 24.hours, true),
            ),
            parts(LocalTime(23, 59)),
        )
        assertEquals(listOf(Triple(0.hours, 7.hours, true), Triple(7.hours, 23.hours, false), Triple(23.hours, 24.hours, true)), parts(LocalTime(0, 0)))
    }

    @Test
    fun partEdgesAreShownInTheViewerTime() {
        val viewer = LocalTime(20, 40)
        val parts = dayPartsAhead(LocalTime(18, 40))
        assertEquals(listOf("20:40", "01:00", "09:00"), parts.map { viewer.after(it.from).hhmm() })
        assertEquals(listOf("01:00", "09:00", "20:40"), parts.map { viewer.after(it.to).hhmm() })
    }

    @Test
    fun unitBreakdownStartsFromTheLargestNonZeroUnit() {
        assertEquals(listOf(91L, 20L, 31L, 12L), unitValues(91.days + 20.hours + 31.minutes + 12.seconds))
        assertEquals(listOf(31L, 12L), unitValues(31.minutes + 12.seconds))
        assertEquals(listOf(5L, 0L, 0L, 3L), unitValues(5.days + 3.seconds))
        assertEquals(listOf(0L), unitValues(Duration.ZERO))
    }

    @Test
    fun shortSpanIsMinutesUnderAnHourWithAFloorOfOneAndWholeHoursAbove() {
        assertEquals(ShortSpan(ShortUnit.MINUTES, 1), shortSpan(Duration.ZERO))
        assertEquals(ShortSpan(ShortUnit.MINUTES, 1), shortSpan(40.seconds))
        assertEquals(ShortSpan(ShortUnit.MINUTES, 59), shortSpan(59.minutes + 59.seconds))
        assertEquals(ShortSpan(ShortUnit.HOURS, 1), shortSpan(1.hours))
        assertEquals(ShortSpan(ShortUnit.HOURS, 5), shortSpan(5.hours + 59.minutes))
        assertEquals(ShortSpan(ShortUnit.HOURS, 50), shortSpan(2.days + 2.hours))
    }

    @Test
    fun shortDurationPadsMinutesOnceItHasHours() {
        assertEquals(ShortDuration.Minutes(0), shortDuration(Duration.ZERO))
        assertEquals(ShortDuration.Minutes(42), shortDuration(42.minutes + 30.seconds))
        assertEquals(ShortDuration.HoursMinutes(1, 5), shortDuration(1.hours + 5.minutes))
        assertEquals("05", (shortDuration(1.hours + 5.minutes) as ShortDuration.HoursMinutes).paddedMinutes)
        assertEquals(ShortDuration.HoursMinutes(26, 0), shortDuration(26.hours))
    }

    @Test
    fun compactDurationDropsHoursUnderOneHourAndKeepsMinutesUnpadded() {
        assertEquals("0m", compactDuration(Duration.ZERO, "h", "m"))
        assertEquals("44m", compactDuration(44.minutes + 59.seconds, "h", "m"))
        assertEquals("1h 0m", compactDuration(1.hours, "h", "m"))
        assertEquals("1h 7m", compactDuration(1.hours + 7.minutes, "h", "m"))
        assertEquals("12h 5m", compactDuration(12.hours + 5.minutes, "h", "m"))
    }

    @Test
    fun elapsedTextReadsHoursAndMinutesAndGrowsToDays() {
        assertEquals("5 h 12 m", elapsedText(5.hours + 12.minutes + 40.seconds, "d", "h", "m"))
        assertEquals("1 h 0 m", elapsedText(1.hours, "d", "h", "m"))
        assertEquals("12 m", elapsedText(12.minutes, "d", "h", "m"))
        assertEquals("0 m", elapsedText(Duration.ZERO, "d", "h", "m"))
        assertEquals("3 d 4 h", elapsedText(3.days + 4.hours + 30.minutes, "d", "h", "m"))
        assertEquals("5 ч 12 м", elapsedText(5.hours + 12.minutes, "д", "ч", "м"))
    }

    @Test
    fun compactDurationTakesTheUnitsOfTheLocale() {
        assertEquals("44м", compactDuration(44.minutes, "ч", "м"))
        assertEquals("1ч 7м", compactDuration(1.hours + 7.minutes, "ч", "м"))
    }

    @Test
    fun hourMinuteKeepsHoursUnboundedAndPadsMinutes() {
        assertEquals("0:07", hourMinute(7.minutes))
        assertEquals("1:05", hourMinute(65.minutes))
        assertEquals("30:00", hourMinute(30.hours))
    }

    @Test
    fun yearsCountFromTheAnniversaryInEitherDirection() {
        val met = Instant.parse("2025-08-14T00:00:00Z")
        val later = Instant.parse("2026-09-25T10:00:00Z")
        assertEquals(YearsAndDays(1, 42), yearsAndDays(met, later, TimeZone.UTC))
        assertEquals(YearsAndDays(1, 42), yearsAndDays(later, met, TimeZone.UTC))
        assertEquals(YearsAndDays(0, 364), yearsAndDays(met, Instant.parse("2026-08-13T23:00:00Z"), TimeZone.UTC))
        assertEquals(YearsAndDays(1, 0), yearsAndDays(met, Instant.parse("2026-08-14T00:00:00Z"), TimeZone.UTC))
    }

    @Test
    fun aLeapDayAnniversaryFallsOnFebruary28InCommonYears() {
        val met = Instant.parse("2024-02-29T12:00:00Z")
        assertEquals(YearsAndDays(0, 364), yearsAndDays(met, Instant.parse("2025-02-28T11:59:00Z"), TimeZone.UTC))
        assertEquals(YearsAndDays(1, 0), yearsAndDays(met, Instant.parse("2025-02-28T12:00:00Z"), TimeZone.UTC))
        assertEquals(YearsAndDays(1, 1), yearsAndDays(met, Instant.parse("2025-03-01T12:00:00Z"), TimeZone.UTC))
        assertEquals(YearsAndDays(3, 365), yearsAndDays(met, Instant.parse("2028-02-28T12:00:00Z"), TimeZone.UTC))
        assertEquals(YearsAndDays(4, 0), yearsAndDays(met, Instant.parse("2028-02-29T12:00:00Z"), TimeZone.UTC))
        assertEquals(YearsAndDays(4, 1), yearsAndDays(met, Instant.parse("2028-03-01T12:00:00Z"), TimeZone.UTC))
    }

    @Test
    fun daysAreCalendarDaysInTheZoneAcrossDaylightSaving() {
        val berlin = TimeZone.of("Europe/Berlin")
        val met = Instant.parse("2024-01-09T23:30:00Z")
        assertEquals(YearsAndDays(1, 90), yearsAndDays(met, Instant.parse("2025-04-09T22:45:00Z"), berlin))
        assertEquals(YearsAndDays(1, 89), yearsAndDays(met, Instant.parse("2025-04-09T22:15:00Z"), berlin))
    }
}
