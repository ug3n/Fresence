package app.fresence.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import app.fresence.uikit.awaitUntil
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlin.time.Duration

data class SeekRequest(val at: Duration, val id: Int)

typealias OnSeeked = (id: Int, at: Duration) -> Unit

const val CLIP_SEEK_UNCONFIRMED_EVENT = "clip_seek_unconfirmed"

@Composable
@Suppress("ktlint:compose:parameter-naming")
fun SeekReport(file: String, seek: SeekRequest?, onSeeked: OnSeeked?, limit: Duration, seekAndShow: suspend (SeekRequest) -> Unit) {
    val reported by rememberUpdatedState(onSeeked)
    val reach by rememberUpdatedState(seekAndShow)
    val logWarn = LocalLogWarn.current
    val bound = mediaHost().seekReportLimit ?: limit
    LaunchedEffect(seek) {
        val request = seek ?: return@LaunchedEffect
        if (!withinFrames(bound) { reach(request) }) {
            @Suppress("ktlint:standard:max-line-length")
            logWarn(
                CLIP_SEEK_UNCONFIRMED_EVENT,
                arrayOf(
                    "file" to file.substringAfterLast('/').substringAfterLast('\\'),
                    "at_ms" to request.at.inWholeMilliseconds,
                    "waited_ms" to bound.inWholeMilliseconds,
                ),
                null,
            )
        }
        reported?.invoke(request.id, request.at)
    }
}

private suspend fun withinFrames(limit: Duration, block: suspend () -> Unit): Boolean = coroutineScope {
    val work = async { block() }
    val timer = launch { awaitUntil(limit) { false } }
    select {
        work.onAwait { true }
        timer.onJoin { false }
    }.also {
        work.cancel()
        timer.cancel()
    }
}
