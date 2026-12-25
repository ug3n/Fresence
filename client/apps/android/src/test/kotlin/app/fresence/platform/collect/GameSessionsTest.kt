package app.fresence.platform.collect

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val GAME = "com.kiloo.subwaysurf"
private const val OTHER_GAME = "com.supercell.clashroyale"
private const val OVERLAY = "com.oplus.acc.gac"

private val start = Instant.parse("2026-09-29T00:25:55Z")

private fun sessions() = GameSessions(isGame = { it == GAME || it == OTHER_GAME }, grace = 1.minutes)

class GameSessionsTest {
    @Test
    fun `resumed game is playing since it came to the foreground`() {
        val games = sessions()
        games.resumed(GAME, start)

        assertEquals(GameSession(GAME, start), games.current(start + 10.minutes))
    }

    @Test
    fun `non-game apps never start a session`() {
        val games = sessions()
        games.resumed(OVERLAY, start)

        assertNull(games.current(start))
    }

    @Test
    fun `short pause keeps the session and its start`() {
        val games = sessions()
        games.resumed(GAME, start)
        games.paused(GAME, start + 5.seconds)
        games.resumed(OVERLAY, start + 5.seconds)

        assertEquals(GameSession(GAME, start), games.current(start + 20.seconds))

        games.resumed(GAME, start + 30.seconds)
        assertEquals(GameSession(GAME, start), games.current(start + 5.minutes))
    }

    @Test
    fun `session ends once the game stays away past the grace`() {
        val games = sessions()
        games.resumed(GAME, start)
        games.paused(GAME, start + 1.minutes)

        assertNull(games.current(start + 3.minutes))
    }

    @Test
    fun `returning after the grace starts a new session`() {
        val games = sessions()
        games.resumed(GAME, start)
        games.paused(GAME, start + 1.minutes)
        games.resumed(GAME, start + 5.minutes)

        assertEquals(GameSession(GAME, start + 5.minutes), games.current(start + 6.minutes))
    }

    @Test
    fun `switching to another game starts its session`() {
        val games = sessions()
        games.resumed(GAME, start)
        games.paused(GAME, start + 1.minutes)
        games.resumed(OTHER_GAME, start + 1.minutes)

        assertEquals(GameSession(OTHER_GAME, start + 1.minutes), games.current(start + 2.minutes))
    }

    @Test
    fun `clearing drops the session`() {
        val games = sessions()
        games.resumed(GAME, start)

        games.clear()

        assertNull(games.current(start + 1.minutes))
    }
}
