package app.fresence.client.delivery.publish

import app.fresence.client.delivery.OwnLogs
import app.fresence.client.rpc.OutboxLoop
import app.fresence.client.rpc.SendOutcome
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Reconnect
import app.fresence.model.ClientError
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

// Reads the rooms of the posts another own device may have taken back, until the logs tell. The posts are the key of the
// pause: a room that cannot be read is not asked at every change of the store, and another doubt is read at once.
internal class DoubtfulPosts(env: CoreEnv, logs: OwnLogs, reconnect: Reconnect, find: suspend () -> Set<String>) {
    private val queue = OutboxLoop<Set<String>>(
        name = "doubtful_posts",
        log = env.log,
        pace = env.pace,
        reconnect = reconnect,
        first = 1.seconds,
        cap = 1.minutes,
        key = { it },
        next = { listOf(find()).filter { it.isNotEmpty() } },
        send = { posts -> if (logs.read(emptyList(), posts).isNotEmpty()) throw ClientError.NotSent },
        classify = { _, e -> if (e is ClientError) SendOutcome.Retry() else throw e },
    )

    suspend fun run() = queue.run()

    fun check() = queue.wake()
}
