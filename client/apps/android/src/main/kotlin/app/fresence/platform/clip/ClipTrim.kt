package app.fresence.platform.clip

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import app.fresence.ui.clip.ClipCut
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

private const val PERCENT = 100f
private val ProgressPoll = 100.milliseconds

suspend fun trimClip(context: Context, source: File, target: File, cut: ClipCut, bitrate: Int, videoMime: String) =
    transcodeClip(context, Uri.fromFile(source), target, cut, bitrate, videoMime)

@OptIn(UnstableApi::class)
suspend fun transcodeClip(
    context: Context,
    source: Uri,
    target: File,
    cut: ClipCut,
    bitrate: Int,
    videoMime: String,
    videoEffects: List<Effect> = emptyList(),
    progress: (Float) -> Unit = {},
) {
    val clipping = MediaItem.ClippingConfiguration.Builder()
        .setStartPositionMs(cut.start.inWholeMilliseconds)
        .setEndPositionMs(if (cut.end.isInfinite()) C.TIME_END_OF_SOURCE else cut.end.inWholeMilliseconds)
        .build()
    val item = MediaItem.Builder().setUri(source).setClippingConfiguration(clipping).build()
    val edited = EditedMediaItem.Builder(item).setRemoveAudio(cut.muted).setEffects(Effects(emptyList(), videoEffects)).build()

    @Suppress("DEPRECATION")
    val sequence = EditedMediaItemSequence.Builder(edited).build()
    val composition = Composition.Builder(sequence)
        .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
        .build()
    exportComposition(context, composition, target, bitrate, videoMime, progress)
}

@OptIn(UnstableApi::class)
suspend fun exportComposition(context: Context, composition: Composition, target: File, bitrate: Int, videoMime: String, progress: (Float) -> Unit = {}) {
    withContext(Dispatchers.Main) { export(context, composition, target, bitrate, videoMime, progress) }
}

@OptIn(UnstableApi::class)
private suspend fun CoroutineScope.export(
    context: Context,
    composition: Composition,
    target: File,
    bitrate: Int,
    videoMime: String,
    progress: (Float) -> Unit,
) {
    val encoders = DefaultEncoderFactory.Builder(context)
        .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build())
        .build()
    val done = CompletableDeferred<Unit>()
    val transformer = Transformer.Builder(context)
        .setVideoMimeType(videoMime)
        // Media3 1.11.1 loads the next part only after this part's video ends and holds video over 500 ms ahead of the sound.
        // AMR comes out in 512 ms blocks, so a join of three parts deadlocks.
        .setAudioMimeType(MimeTypes.AUDIO_AAC)
        .setEncoderFactory(encoders)
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                done.complete(Unit)
            }

            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                done.completeExceptionally(exportException)
            }
        })
        .build()
    transformer.start(composition, target.path)
    val polling = launch {
        val holder = ProgressHolder()
        while (true) {
            if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) progress(holder.progress / PERCENT)
            delay(ProgressPoll)
        }
    }
    try {
        done.await()
    } finally {
        polling.cancel()
        if (!done.isCompleted) transformer.cancel()
    }
}
