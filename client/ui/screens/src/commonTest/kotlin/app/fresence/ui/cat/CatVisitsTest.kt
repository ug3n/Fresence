package app.fresence.ui.cat

import app.fresence.card.cat.CatPace
import app.fresence.card.cat.CatReason
import fresence.local.v1.RoomCat
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val Morning = Instant.parse("2026-12-23T08:00:00Z")
private const val DAYS = 30

class CatVisitsTest {
    private fun visitedEvery(rest: Duration, times: Int): RoomCat = (0 until times).fold(RoomCat()) { cat, i -> cat.visited("taps", Morning + rest * i) }

    @Test
    fun aQuietVisitWaitsAnHourAndAHalfAndAVisitAfterAChangeAnHour() {
        val cat = RoomCat().visited("taps", Morning)
        assertFalse(cat.lets(CatReason.CAME_ONLINE, Morning + 59.minutes))
        assertTrue(cat.lets(CatReason.CAME_ONLINE, Morning + 61.minutes))
        assertFalse(cat.lets(CatReason.QUIET, Morning + 89.minutes))
        assertTrue(cat.lets(CatReason.QUIET, Morning + 90.minutes))
    }

    @Test
    fun aSeventhVisitInADayDoesNotHappenAlsoAfterAChange() {
        val cat = visitedEvery(3.hours, times = 6)
        assertFalse(cat.lets(CatReason.CAME_ONLINE, Morning + 20.hours))
        assertTrue(cat.lets(CatReason.CAME_ONLINE, Morning + 25.hours))
    }

    @Test
    fun aVisitInTheFutureOfAClockMovedBackIsForgotten() {
        val cat = RoomCat().visited("taps", Morning)
        val yesterday = Morning - 1.days
        assertTrue(cat.lets(CatReason.QUIET, yesterday))
        assertEquals(listOf("tail"), cat.visited("tail", yesterday).visits.map { it.scene })
    }

    @Test
    fun theLastSceneIsKnownForADay() {
        val cat = RoomCat().visited("taps", Morning).visited("tail", Morning + 5.hours)
        assertEquals("tail", cat.lastScene(Morning + 28.hours))
        assertEquals(null, cat.lastScene(Morning + 30.hours))
    }

    @Test
    fun turnedOffItNeverComes() = assertFalse(RoomCat(off = true).lets(CatReason.CAME_ONLINE, Morning))

    @Test
    fun aVisitKeepsTheSwitch() = assertTrue(RoomCat(off = true).visited("taps", Morning).off)

    private fun month(opened: List<Duration>, lasting: Duration, seed: Int): List<Duration> {
        val random = Random(seed)
        var cat = RoomCat()
        val delays = mutableListOf<Duration>()
        repeat(DAYS) { day ->
            opened.forEach { hour ->
                val open = Morning + day.days + hour
                var at = open + CatPace.Rare.watch(random)
                while (at < open + lasting) {
                    if (cat.lets(CatReason.QUIET, at)) {
                        cat = cat.visited("taps", at)
                        delays += at - open
                    }
                    at += CatPace.Rare.watch(random)
                }
            }
        }
        return delays
    }

    @Test
    fun aRoomOpenAllDayGetsFiveOrSixVisitsADay() {
        val visits = month(listOf(Duration.ZERO), lasting = 9.hours, seed = 1).size
        assertTrue(visits in DAYS * 5..DAYS * 6, "$visits visits in $DAYS days")
    }

    @Test
    fun threeMinutesADayInShortLooksBringItOnceOrTwiceADay() {
        val visits = month(List(9) { it.hours }, lasting = 20.seconds, seed = 4).size
        assertTrue(visits in DAYS..DAYS * 2, "$visits visits in $DAYS days")
    }

    @Test
    fun aMinuteEachMorningBringsItOnSomeMorningsAtADifferentSecond() {
        val delays = month(listOf(Duration.ZERO), lasting = 1.minutes, seed = 2)
        assertTrue(delays.size in DAYS / 3..DAYS * 4 / 5, "${delays.size} mornings of $DAYS")
        assertTrue(delays.max() - delays.min() > 20.seconds, "came between ${delays.min()} and ${delays.max()}")
    }

    @Test
    fun tenShortLooksADayStayWithinTheCap() {
        val visits = month(List(10) { it.hours }, lasting = 1.minutes, seed = 3).size
        assertTrue(visits in DAYS * 2..DAYS * 5, "$visits visits in $DAYS days")
    }
}
