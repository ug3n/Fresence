package app.fresence.platform.collect

import app.fresence.client.collect.HideRules
import app.fresence.client.collect.History
import fresence.content.v1.Game
import fresence.content.v1.GameSession
import fresence.content.v1.GameSource
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private val start = Instant.parse("2026-10-12T10:00:00Z")
private val noRules = HideRules(emptyList())
private val subway = Game(name = "Subway Surfers", source = GameSource.GAME_SOURCE_ANDROID, id = "com.kiloo.subwaysurf", started_at = start.toJavaInstant())

private fun session(startedAt: Instant, endedAt: Instant? = null) =
    GameSession(name = subway.name, started_at = startedAt.toJavaInstant(), ended_at = endedAt?.toJavaInstant())

class GameOnScreenTest {
    @Test
    fun `a running game carries today's session`() {
        val history = History { ZoneOffset.UTC }
        history.observeGame(start, subway, noRules)

        val game = history.observeGame(start + 5.minutes, subway, noRules)

        assertEquals(listOf(session(start)), game?.today)
    }

    @Test
    fun `a tick that did not read the screen keeps the session going`() {
        val history = History { ZoneOffset.UTC }
        history.observeGame(start, subway, noRules)

        val game = history.observeGame(start + 10.minutes, subway, noRules)

        assertEquals(listOf(session(start)), game?.today)
    }

    @Test
    fun `no game on screen ends the session`() {
        val history = History { ZoneOffset.UTC }
        history.observeGame(start, subway, noRules)
        history.observeGame(start + 5.minutes, null, noRules)

        val later = subway.copy(started_at = (start + 20.minutes).toJavaInstant())
        val game = history.observeGame(start + 21.minutes, later, noRules)

        assertEquals(listOf(session(start, endedAt = start + 5.minutes)), game?.today)
    }

    @Test
    fun `hidden games stay out of today's sessions`() {
        val history = History { ZoneOffset.UTC }
        history.observeGame(start, subway, noRules)

        val game = history.observeGame(start + 5.minutes, subway, HideRules(listOf(subway.name)))

        assertTrue(game?.today.orEmpty().isEmpty())
    }
}
