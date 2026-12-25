package app.fresence.platform.collect

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val GAME_GRACE = 1.minutes

data class GameSession(val packageName: String, val startedAt: Instant)

class GameSessions(private val isGame: (String) -> Boolean, private val grace: Duration = GAME_GRACE) {
    private var session: GameSession? = null
    private var leftAt: Instant? = null

    fun resumed(packageName: String, at: Instant) {
        if (!isGame(packageName)) return
        val left = leftAt
        if (session?.packageName != packageName || (left != null && at - left > grace)) {
            session = GameSession(packageName, at)
        }
        leftAt = null
    }

    fun paused(packageName: String, at: Instant) {
        if (packageName == session?.packageName && leftAt == null) leftAt = at
    }

    fun clear() {
        session = null
        leftAt = null
    }

    fun current(now: Instant): GameSession? {
        val left = leftAt ?: return session
        return session.takeIf { now - left <= grace }
    }
}
