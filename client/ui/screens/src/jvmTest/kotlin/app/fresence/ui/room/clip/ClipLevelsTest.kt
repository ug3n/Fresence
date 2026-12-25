package app.fresence.ui.room.clip

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class ClipLevelsTest {
    @Test
    fun theHaloStaysAtItsRestingEdgeInAQuietRoomAndOpensFullyOnLoudSpeech() {
        assertTrue(haloLevel(0.005f, dead = false) < 0.1f, "a quiet room opens the halo to ${haloLevel(0.005f, false)}")
        assertTrue(haloLevel(0.025f, dead = false) in 0.25f..0.4f, "ordinary speech opens the halo to ${haloLevel(0.025f, false)}")
        assertTrue(haloLevel(0.06f, dead = false) in 0.7f..0.9f, "loud speech opens the halo to ${haloLevel(0.06f, false)}")
        assertEquals(1f, haloLevel(0.1f, dead = false))
    }

    @Test
    fun aDeadMicKeepsTheHaloAtRestWhateverTheLastLevel() {
        assertEquals(0f, haloLevel(1f, dead = true))
    }

    @Test
    fun withoutALevelSourceTheHaloRestsAndTheMicIsNeverDead() {
        val levels = ClipLevels()
        levels.sample(5.seconds, null)
        levels.sample(30.seconds, null)
        assertFalse(levels.micDead)
        assertEquals(0f, haloLevel(levels.peak, levels.micDead))
    }

    @Test
    fun aQuietPauseNeverShowsTheMicAsDead() {
        val levels = ClipLevels()
        for (ms in 0..10_000 step 100) levels.sample(ms.milliseconds, 0.003f)
        assertFalse(levels.micDead, "a quiet room at 0.003 amplitude shows the mic as dead")
    }

    @Test
    fun aMicThatGivesZeroSamplesForTwoSecondsIsDead() {
        val levels = ClipLevels()
        levels.sample(0.seconds, 0f)
        levels.sample(1900.milliseconds, 0f)
        assertFalse(levels.micDead, "dead before 2 seconds")
        levels.sample(2.seconds, 0f)
        assertTrue(levels.micDead, "not dead after 2 seconds of zero samples")
    }

    @Test
    fun aNewTakeDoesNotInheritTheSilenceOfThePreviousOne() {
        val levels = ClipLevels()
        levels.sample(5.seconds, 0f)
        levels.sample(100.milliseconds, 0f)
        levels.sample(1500.milliseconds, 0f)
        assertFalse(levels.micDead, "a new take counted silence from the previous take")
    }

    @Test
    fun aMicBlockedByTheSystemIsDeadAtOnceWhateverItsLevel() {
        val levels = ClipLevels()
        levels.sample(0.seconds, 0.3f, blocked = true)
        assertTrue(levels.micDead)
    }

    @Test
    fun soundBringsTheMicBack() {
        val levels = ClipLevels()
        levels.sample(0.seconds, 0f)
        levels.sample(3.seconds, 0f)
        assertTrue(levels.micDead)
        levels.sample(3100.milliseconds, 0.5f)
        assertFalse(levels.micDead)
    }
}
