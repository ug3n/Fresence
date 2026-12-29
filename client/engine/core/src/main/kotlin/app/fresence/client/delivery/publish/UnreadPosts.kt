package app.fresence.client.delivery.publish

import app.fresence.client.rpc.SendOutcome
import app.fresence.client.runtime.Backoff
import app.fresence.model.ClientError
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

// The changed posts with a room whose log could not be read. They wait in a pass and on a backoff of their own, which
// neither slows the retries of the readings nor starts over with every reading sent.
internal class UnreadPosts(cap: Duration, random: Random) {
    private val backoff = Backoff(1.seconds, cap, random)
    var ids = emptySet<String>()
        private set

    fun found(pass: PlannedPass, unread: Set<String>) {
        ids = if (pass.ofUnreadPosts) unread else ids + unread
    }

    fun forget() {
        ids = emptySet()
    }

    fun failureOf(pass: PlannedPass): ClientError? {
        if (!pass.ofUnreadPosts) return null
        if (ids.isNotEmpty()) return ClientError.NotSent
        backoff.reset()
        return null
    }

    fun paced(pass: PlannedPass, outcome: SendOutcome): SendOutcome =
        if (pass.ofUnreadPosts && outcome is SendOutcome.Retry && outcome.wait == null) outcome.copy(wait = backoff.next(outcome.atMost)) else outcome
}
