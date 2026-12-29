package app.fresence.client.delivery.publish

import app.fresence.client.RecordingLogger
import app.fresence.client.delivery.OwnLogs
import app.fresence.client.runtime.Reconnect
import app.fresence.client.testEnv
import app.fresence.model.ClientError
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class DoubtfulPostsTest {
    private var doubtful = setOf("photo:a")
    private var readable = false
    private val reads = mutableListOf<Set<String>>()
    private val logs = OwnLogs { _, posts ->
        reads += posts
        if (readable) doubtful = emptySet()
        doubtful
    }

    private fun TestScope.started(logs: OwnLogs = this@DoubtfulPostsTest.logs): DoubtfulPosts {
        val env = testEnv(RecordingLogger())
        return DoubtfulPosts(env, logs, Reconnect(env.pace)) { doubtful }.also { posts ->
            backgroundScope.launch { posts.run() }
            runCurrent()
        }
    }

    @Test
    fun aPostWhoseRoomCannotBeReadIsNotReadAtEveryChangeOfTheStore() = runTest {
        val posts = started()
        repeat(120) {
            posts.check()
            advanceTimeBy(1.seconds)
        }
        assertTrue(reads.size in 5..9, "${reads.size} reads in two minutes")
    }

    @Test
    fun aFailedReadIsTriedAgainWithoutAChangeOfTheStore() = runTest {
        val failing = OwnLogs { groups, posts -> if (reads.isEmpty()) throw ClientError.Offline.also { reads += posts } else logs.read(groups, posts) }
        started(failing)
        assertEquals(1, reads.size)
        readable = true
        advanceTimeBy(5.seconds)
        assertEquals(listOf(setOf("photo:a"), setOf("photo:a")), reads)
        advanceTimeBy(5.minutes)
        assertEquals(2, reads.size, "nothing is in doubt any more")
    }

    @Test
    fun aNewDoubtDoesNotWaitOutThePauseOfTheEarlierOne() = runTest {
        val posts = started()
        advanceTimeBy(1.minutes)
        reads.clear()
        doubtful = setOf("photo:a", "photo:b")
        posts.check()
        runCurrent()
        assertEquals(listOf(setOf("photo:a", "photo:b")), reads)
    }
}
