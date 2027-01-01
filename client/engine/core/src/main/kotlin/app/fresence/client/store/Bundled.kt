package app.fresence.client.store

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.time.Duration

private object Bundled

/** A text file of the client's own resources, `name` counted from `app/fresence/client`. */
internal fun bundledText(name: String): String =
    checkNotNull(Bundled::class.java.getResource("/app/fresence/client/$name")) { "resource_missing name=$name" }.readText()

internal fun bundledBytes(name: String): ByteArray? = Bundled::class.java.getResource("/app/fresence/client/$name")?.readBytes()

/** One daemon thread with room for native code that recurses deeper than a default stack allows. */
internal fun deepStackThread(name: String, stackBytes: Long): CoroutineDispatcher =
    Executors.newSingleThreadExecutor { task -> Thread(null, task, name, stackBytes).apply { isDaemon = true } }.asCoroutineDispatcher()

private val timer by lazy { Executors.newSingleThreadScheduledExecutor { task -> Thread(task, "real-time").apply { isDaemon = true } } }

/** Runs `then` on a thread of its own once `limit` has passed on the real clock, unless the result is closed before. */
internal fun afterRealTime(limit: Duration, then: () -> Unit): AutoCloseable {
    val waiting = timer.schedule(then, limit.inWholeMilliseconds, TimeUnit.MILLISECONDS)
    return AutoCloseable { waiting.cancel(false) }
}
