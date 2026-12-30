package app.fresence.platform.clip

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import app.fresence.client.media.ClipTrimmer
import app.fresence.client.runtime.Logger
import app.fresence.media.Leases
import app.fresence.media.retriever
import app.fresence.media.useValue
import app.fresence.model.ClientError
import app.fresence.platform.newOutgoingFile
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.VideoFile
import app.fresence.ui.room.clip.CLIP_MAX_FPS
import app.fresence.ui.room.clip.ClipMinCut
import app.fresence.ui.room.clip.clipSize
import app.fresence.ui.room.clip.encodeToFit
import app.fresence.ui.room.clip.withClipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val CLIP_PREFIX = "clip"
private const val CLIP_SUFFIX = ".mp4"
private val SIDEWAYS = setOf(90, 270)
private val SyncFrameSpacing = 1.seconds

class GalleryClipMaker(private val context: Context, private val log: Logger) :
    ClipMaker,
    ClipTrimmer {
    override suspend fun open(file: String): VideoFile? = withContext(Dispatchers.IO) {
        try {
            Leases.retriever().useValue { retriever ->
                retriever.setDataSource(context, Uri.parse(file))
                fun read(key: Int) = retriever.extractMetadata(key)?.toIntOrNull()
                val length = read(MediaMetadataRetriever.METADATA_KEY_DURATION)?.milliseconds ?: return@withContext null
                val width = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH) ?: return@withContext null
                val height = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT) ?: return@withContext null
                if (width <= 0 || height <= 0 || length < ClipMinCut) return@withContext null
                val sideways = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) in SIDEWAYS
                if (sideways) VideoFile(file, length, height, width) else VideoFile(file, length, width, height)
            }
        } catch (e: RuntimeException) {
            log.warn("clip_video_open_failed", cause = e)
            null
        }
    }

    override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> =
        retrievedFrames(times, side, SyncFrameSpacing) { setDataSource(context, Uri.parse(file)) }

    override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T {
        val source = Uri.parse(video.file)
        val effects = clipEffects(video)
        return withClipFile({ newOutgoingFile(context, CLIP_PREFIX, CLIP_SUFFIX) }, { target ->
            encodeToFit(
                encode = { bitrate, onProgress -> transcodeClip(context, source, target, cut, bitrate, clipVideoMime(log), effects, onProgress) },
                sizeOf = { withContext(Dispatchers.IO) { target.length() } },
                progress = progress,
                onRefit = { bytes, bitrate -> log.debug("clip_reencoded_to_fit", "bytes" to bytes, "bitrate" to bitrate) },
            )
        }, use)
    }

    override suspend fun trim(clip: File, start: Duration, end: Duration, muted: Boolean, into: File) {
        val video = open(clip.path) ?: throw ClientError.Failed("clip_unreadable")
        make(video, ClipCut(start, end, muted), {}) { made -> File(made).copyTo(into, overwrite = true) }
    }
}

@OptIn(UnstableApi::class)
private fun clipEffects(video: VideoFile): List<Effect> {
    val (width, height) = clipSize(video.width to video.height)
    val scaled = Presentation.createForWidthAndHeight(width, height, Presentation.LAYOUT_SCALE_TO_FIT).takeIf { width < video.width }
    return listOfNotNull(FrameDropEffect.createDefaultFrameDropEffect(CLIP_MAX_FPS.toFloat()), scaled)
}

internal fun retrievedFrames(times: List<Duration>, side: Int, keyframeSpacing: Duration, open: MediaMetadataRetriever.() -> Unit): Flow<ImageBitmap?> = flow {
    Leases.retriever().useValue { retriever ->
        val opened = runCatching { retriever.open() }.isSuccess
        val spacing = times.zipWithNext { a, b -> b - a }.minOrNull() ?: Duration.ZERO
        val option = if (spacing >= keyframeSpacing) MediaMetadataRetriever.OPTION_CLOSEST_SYNC else MediaMetadataRetriever.OPTION_CLOSEST
        times.forEach { at ->
            emit(if (opened) runCatching { retriever.frameAt(at, option, side)?.asImageBitmap() }.getOrNull() else null)
        }
    }
}.flowOn(Dispatchers.IO)

private fun MediaMetadataRetriever.frameAt(at: Duration, option: Int, side: Int): Bitmap? = getScaledFrameAtTime(at.inWholeMicroseconds, option, side, side)
