package app.fresence.ui.rooms

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesOrder
import app.fresence.card.tile.postId
import app.fresence.card.tile.seriesItem
import app.fresence.media.LocalLogError
import app.fresence.media.LogError
import app.fresence.model.MediaId
import app.fresence.model.ResolvedElement
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.SeenMedia
import app.fresence.ui.platform.mark
import app.fresence.ui.viewmodel.runQuietly
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Runner
import okio.ByteString.Companion.decodeHex
import kotlin.time.Instant

private const val SEEN_KEY = "seen-media"

@Stable
internal class CardMedia(
    private val files: MediaFiles?,
    private val seenMedia: SeenMedia?,
    private val runner: Runner,
    private val now: State<Instant>,
    private val logError: LogError,
) {
    val markOpened: (SeriesItem) -> Unit = { item ->
        runner.runQuietly(SEEN_KEY, "media_seen_mark_failed", logError) { seenMedia?.mark(mapOf(item.id to item.expiresAt), now.value) }
    }

    fun items(posts: List<ResolvedElement>): List<SeriesItem> =
        posts.mapNotNull { it.seriesItem(files?.file(it.postId), files?.unavailable(it.postId) == true) }.sortedWith(SeriesOrder)

    fun hold(card: String, posts: List<ResolvedElement>, tileless: String?) {
        if (files == null) return
        val held = posts.mapTo(HashSet()) { MediaId(it.postId.decodeHex()) }
        tileless?.let { held += MediaId(it.decodeHex()) }
        files.show(card, held)
    }

    fun release(card: String) {
        files?.hide(card)
    }

    @Composable
    fun seenAmong(posts: List<ResolvedElement>, tileless: String?): Set<String>? = seenMedia?.let { store ->
        val expiries = produceState(remember(store) { store.expiries.value }, store) { store.expiries.collect { value = it } }
        val seen by remember(expiries, posts, tileless) {
            val ids = posts.mapTo(HashSet()) { it.postId }
            tileless?.let { ids += it }
            derivedStateOf { ids.filterTo(HashSet()) { it in expiries.value.keys } }
        }
        seen
    }
}

@Composable
internal fun rememberCardMedia(files: MediaFiles?, card: String, posts: List<ResolvedElement>, tileless: String?): CardMedia {
    val seenMedia = LocalSeenMedia.current
    val runner = LocalRunner.current
    val now = LocalNow.current
    val logError = LocalLogError.current
    val media = remember(files, seenMedia, runner) { CardMedia(files, seenMedia, runner, now, logError) }
    DisposableEffect(media, card, posts, tileless) {
        media.hold(card, posts, tileless)
        onDispose { media.release(card) }
    }
    return media
}
