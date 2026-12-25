package app.fresence.media

import android.content.Context
import android.media.MediaMetadataRetriever
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer

@OptIn(UnstableApi::class)
fun Leases.exoPlayer(context: Context, file: String): Lease<ExoPlayer> {
    val player = ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true)).build().apply {
        useSound(false)
        trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
        setMediaItem(MediaItem.fromUri(clipUri(file)))
        prepare()
    }
    return acquire(Live.Decoder, player) { it.release() }
}

fun Leases.retriever(): Lease<MediaMetadataRetriever> = acquire(Live.Decoder, MediaMetadataRetriever()) { it.release() }
