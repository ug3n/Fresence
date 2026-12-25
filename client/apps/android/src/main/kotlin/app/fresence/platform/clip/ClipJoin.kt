package app.fresence.platform.clip

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import app.fresence.media.Leases
import app.fresence.media.retriever
import app.fresence.media.useValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(UnstableApi::class)
suspend fun joinClips(context: Context, parts: List<File>, target: File, bitrate: Int, videoMime: String): List<Long> {
    val lengthsUs = withContext(Dispatchers.IO) { parts.map(::lengthUs) }
    val items = parts.map { EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(it))).build() }

    @Suppress("DEPRECATION")
    val sequence = EditedMediaItemSequence.Builder().addItems(items).experimentalSetForceAudioTrack(true).build()
    exportComposition(context, Composition.Builder(sequence).build(), target, bitrate, videoMime)
    return lengthsUs.runningFold(0L, Long::plus).drop(1).dropLast(1)
}

private fun lengthUs(part: File): Long = Leases.retriever().useValue { retriever ->
    retriever.setDataSource(part.path)
    val ms = checkNotNull(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()) { "no duration in ${part.name}" }
    ms * 1000L
}
