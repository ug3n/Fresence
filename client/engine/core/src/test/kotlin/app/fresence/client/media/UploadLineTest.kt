package app.fresence.client.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val MIB = 1 shl 20
private const val LONG_CLIP = MIB * 34 / 10
private const val COLD = 24.0 * 1024
private val TICK = 500.milliseconds

private const val BYTES_PER_KBIT = 125
private const val GOODPUT = 0.93
private val ROUND_TRIP = 200.milliseconds

// Motion.uploadFollow: the ring on screen heads for the newest value over a linear second.
private val FOLLOW = 1.seconds
private val FRAME = 10.milliseconds
private const val CHANGE_FRAMES = 20

private const val TABLE_SLACK = 1.3

private fun UploadLine.ticks(until: Duration): List<Long> = generateSequence(Duration.ZERO) { it + TICK }.takeWhile { it <= until }.map(::at).toList()

private fun answerAfter(bytes: Int, kbit: Int): Duration = (bytes / (kbit * BYTES_PER_KBIT * GOODPUT)).seconds + ROUND_TRIP

private fun knownSpeed(kbit: Int) = UploadSpeed().apply { answered(MIB, answerAfter(MIB, kbit)) }

private class Shown(val at: Duration, val sent: Long)

private class Drive(val size: Int, val line: List<Shown>, val answers: List<Duration>)

private fun drive(size: Int, links: List<Int>, speed: UploadSpeed): Drive {
    val line = mutableListOf<Shown>()
    val answers = mutableListOf<Duration>()
    var now = Duration.ZERO
    var offset = 0
    while (offset < size) {
        val bytes = minOf(MIB, size - offset)
        val chunk = UploadLine(size.toLong(), line.lastOrNull()?.sent ?: 0, offset + bytes.toLong(), bytes, speed.of())
        val answer = answerAfter(bytes, links[minOf(answers.size, links.lastIndex)])
        val ticks = generateSequence(TICK) { it + TICK }.takeWhile { it < answer }
        (ticks + answer).forEach { line += Shown(now + it, chunk.at(it)) }
        speed.answered(bytes, answer)
        now += answer
        answers += now
        offset += bytes
    }
    return Drive(size, line, answers)
}

private fun Drive.ring(): List<Double> {
    var start = Duration.ZERO
    var from = 0.0
    var aim = 0.0
    var next = 0
    fun drawn(at: Duration) = from + (aim - from) * ((at - start) / FOLLOW).coerceAtMost(1.0)
    return generateSequence(Duration.ZERO) { it + FRAME }.takeWhile { it <= answers.last() }.map { frame ->
        while (next < line.size && line[next].at <= frame) {
            val shown = line[next++]
            if (shown.sent > aim) {
                from = drawn(shown.at)
                aim = shown.sent.toDouble()
                start = shown.at
            }
        }
        drawn(frame)
    }.toList()
}

// Time to gain 0.25 % of the size, 0.4 dp of the ring's arc.
private fun List<Double>.longestStand(size: Int): Duration {
    var moved = 0
    var longest = 0
    forEachIndexed { frame, drawn ->
        if (drawn - this[moved] >= size / 400.0) {
            longest = maxOf(longest, frame - moved)
            moved = frame
        }
    }
    return FRAME * maxOf(longest, lastIndex - moved)
}

private fun List<Double>.largestChangePercent(size: Int): Double = indices.maxOf { this[minOf(it + CHANGE_FRAMES, lastIndex)] - this[it] } * 100 / size

private class Link(val kbit: Int, val size: Int, val stand: Duration, val changePercent: Double)

class UploadLineTest {
    @Test
    fun theRingNeitherStandsNorLeapsOnALinkOfKnownSpeed() {
        val links = listOf(
            Link(100, MIB, 1.1.seconds, 0.2),
            Link(100, LONG_CLIP, 2.1.seconds, 0.1),
            Link(220, MIB, 0.8.seconds, 0.3),
            Link(220, LONG_CLIP, 1.3.seconds, 0.2),
            Link(2_000, MIB, 0.5.seconds, 3.1),
            Link(2_000, LONG_CLIP, 0.6.seconds, 1.4),
            Link(20_000, MIB, 0.5.seconds, 2.1),
            Link(20_000, LONG_CLIP, 0.5.seconds, 5.9),
        )

        links.forEach { link ->
            val drive = drive(link.size, listOf(link.kbit), knownSpeed(link.kbit))
            val ring = drive.ring()
            val stand = ring.longestStand(link.size)
            val change = ring.largestChangePercent(link.size)
            val case = "${link.kbit} kbit/s, ${link.size} bytes"
            assertEquals(drive.line.map { it.sent }.sorted(), drive.line.map { it.sent }, case)
            assertTrue(stand <= link.stand * TABLE_SLACK, "$case stood $stand")
            assertTrue(change <= link.changePercent * TABLE_SLACK, "$case changed $change % in 200 ms")
        }
    }

    @Test
    fun aSmallSecondChunkAfterALateAnswerDoesNotStandTheRing() {
        val stands = (MIB + 1_000..MIB * 105 / 100 step 1_000).flatMap { size ->
            listOf(100, 220).flatMap { kbit ->
                listOf(2 * kbit, 20_000).map { guessed ->
                    val drive = drive(size, listOf(kbit), knownSpeed(guessed))
                    drive.ring().drop((drive.answers.first() / FRAME).toInt()).longestStand(size)
                }
            }
        }

        assertTrue(stands.max() <= 2.seconds, "stood ${stands.max()}")
    }

    @Test
    fun aLateAnswerFindsTheLineStillMoving() {
        val size = MIB.toLong()
        val line = UploadLine(size, 0, size, MIB, 2 * 25_600.0)
        val expected = (MIB / 51_200.0).seconds

        val late = expected * 2
        assertTrue(line.at(late + 2500.milliseconds) - line.at(late) >= size / 400)
    }

    @Test
    fun theLineRisesAndNeverReachesTheUnansweredCeiling() {
        val size = 3 * MIB.toLong()
        val line = UploadLine(size, 0, size, MIB, COLD).ticks(600.seconds)

        assertTrue(line == line.sorted())
        assertTrue(line.last() < size * 95 / 100)
    }

    @Test
    fun aWronglyFastSpeedSpendsAtMostAThirdOfTheWayEachSecond() {
        val size = MIB.toLong()
        val line = UploadLine(size, 0, size, MIB, 1e9)

        assertTrue(line.at(1.seconds) <= size * 3 / 10)
    }

    @Test
    fun aSmallLastChunkDoesNotStandTheLine() {
        val size = MIB + 30_000L
        val from = UploadLine(size, 0, MIB.toLong(), MIB, COLD).at((MIB / COLD).seconds)
        val line = UploadLine(size, from, size, 30_000, COLD)

        assertTrue(line.at(1.seconds) - from >= size / 20, "stood at $from of $size")
    }
}
