package app.fresence.client.store

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors

private object Bundled

/** A text file of the client's own resources, `name` counted from `app/fresence/client`. */
internal fun bundledText(name: String): String =
    checkNotNull(Bundled::class.java.getResource("/app/fresence/client/$name")) { "resource_missing name=$name" }.readText()

/** One daemon thread with room for native code that recurses deeper than a default stack allows. */
internal fun deepStackThread(name: String, stackBytes: Long): CoroutineDispatcher =
    Executors.newSingleThreadExecutor { task -> Thread(null, task, name, stackBytes).apply { isDaemon = true } }.asCoroutineDispatcher()
