package app.fresence.client.collect

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private fun playing(key: String, wantedRank: Int? = null) = PlayerCandidate(key, playing = true, wantedRank = wantedRank)

private fun paused(key: String, wantedRank: Int? = null) = PlayerCandidate(key, playing = false, wantedRank = wantedRank)

class PlayerPickTest {
    @Test
    fun `a playing player beats a paused preferred one`() {
        val pick = PlayerPick()

        assertEquals("b", pick.pick(listOf(paused("a", wantedRank = 0), playing("b"))))
    }

    @Test
    fun `a playing preferred player beats a playing one that is not preferred`() {
        val pick = PlayerPick()

        assertEquals("b", pick.pick(listOf(playing("a"), playing("b", wantedRank = 0))))
    }

    @Test
    fun `an earlier preferred player beats a later one when both play`() {
        val pick = PlayerPick()

        assertEquals("b", pick.pick(listOf(playing("a", wantedRank = 1), playing("b", wantedRank = 0))))
    }

    @Test
    fun `nothing playing and nothing shown before shows nothing`() {
        val pick = PlayerPick()

        assertNull(pick.pick(listOf(paused("a"), paused("b", wantedRank = 0))))
        assertNull(pick.pick(emptyList()))
    }

    @Test
    fun `a paused player stays shown until its player closes`() {
        val pick = PlayerPick()
        assertEquals("a", pick.pick(listOf(playing("a"), paused("b"))))

        assertEquals("a", pick.pick(listOf(paused("a"), paused("b"))))
        assertEquals("a", pick.pick(listOf(paused("b"), paused("a"))))
        assertNull(pick.pick(listOf(paused("b"))))
        assertNull(pick.pick(listOf(paused("b"), paused("a"))))
    }

    @Test
    fun `a paused preferred player does not replace the paused track on screen`() {
        val pick = PlayerPick()
        assertEquals("a", pick.pick(listOf(playing("a"), paused("b"))))

        assertEquals("a", pick.pick(listOf(paused("a"), paused("b", wantedRank = 0))))
    }

    @Test
    fun `of two playing players that started together the order is by key`() {
        val pick = PlayerPick()

        assertEquals("a", pick.pick(listOf(playing("b"), playing("a"))))
    }

    @Test
    fun `of two playing players the one that started last wins and stays until it stops`() {
        val pick = PlayerPick()
        assertEquals("a", pick.pick(listOf(playing("a"), paused("b"))))

        assertEquals("b", pick.pick(listOf(playing("a"), playing("b"))))
        assertEquals("b", pick.pick(listOf(playing("b"), playing("a"))))
        assertEquals("b", pick.pick(listOf(playing("a"), playing("b"))))
        assertEquals("a", pick.pick(listOf(playing("a"), paused("b"))))
    }

    @Test
    fun `the choice does not depend on the order the system lists players in`() {
        val pick = PlayerPick()
        assertEquals("a", pick.pick(listOf(playing("a"), paused("b"), paused("c"))))
        assertEquals("c", pick.pick(listOf(playing("a"), paused("b"), playing("c"))))

        repeat(3) {
            assertEquals("c", pick.pick(listOf(playing("c"), playing("a"), paused("b"))))
            assertEquals("c", pick.pick(listOf(paused("b"), playing("a"), playing("c"))))
        }
    }

    @Test
    fun `a player that stopped and started again counts as started last`() {
        val pick = PlayerPick()
        assertEquals("a", pick.pick(listOf(playing("a"), paused("b"))))
        assertEquals("b", pick.pick(listOf(playing("a"), playing("b"))))
        assertEquals("a", pick.pick(listOf(playing("a"), paused("b"))))

        assertEquals("b", pick.pick(listOf(playing("a"), playing("b"))))
    }
}
