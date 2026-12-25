package app.fresence.card.tile

import android.graphics.Canvas
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import app.fresence.card.motion.DrawStartedPlayback
import app.fresence.card.motion.Playback
import app.fresence.card.motion.RunCounter
import app.fresence.card.motion.RunGated
import coil3.DrawableImage
import coil3.Image
import coil3.ImageLoader
import coil3.decode.BitmapFactoryDecoder
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.request.ImageRequest
import coil3.request.Options

actual fun ImageRequest.Builder.stillFrame(): ImageRequest.Builder = decoderFactory(BitmapFactoryDecoder.Factory())

internal actual val Image.isAnimated: Boolean get() = this is SharedAnimation || (this as? DrawableImage)?.drawable is Animatable

// Coil keeps animated drawables out of the memory cache, so every Picture of the same GIF would
// decode its own copy. Only for AnimatedImageDrawable: RenderThread advances it in every display
// list that draws it, while drawables that animate through invalidateSelf need a single owner.
class SharedAnimations(private val decoders: Decoder.Factory) : Decoder.Factory {
    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
        val decoder = decoders.create(result, options, imageLoader) ?: return null
        return object : Decoder {
            override suspend fun decode(): DecodeResult? = decoder.decode()?.let { DecodeResult(it.image.shared(), it.isSampled) }
        }
    }
}

private fun Image.shared(): Image {
    val drawable = (this as? DrawableImage)?.drawable
    return if (drawable is Animatable) SharedAnimation(drawable) else this
}

private const val BUFFERED_FRAMES = 2

private class SharedAnimation(private val drawable: Drawable) :
    Image,
    RunGated {
    private val playback = DrawStartedPlayback(object : Playback {
        private val animatable = drawable as Animatable
        override val isRunning: Boolean get() = animatable.isRunning

        override fun start() = animatable.start()

        override fun stop() = animatable.stop()
    })

    override val runners: RunCounter get() = playback.runners

    override val width: Int = drawable.intrinsicWidth
    override val height: Int = drawable.intrinsicHeight
    override val size: Long get() = BUFFERED_FRAMES * 4L * width * height
    override val shareable: Boolean get() = true

    init {
        drawable.setBounds(0, 0, width, height)
    }

    override fun draw(canvas: Canvas) {
        playback.beforeDraw()
        drawable.draw(canvas)
    }
}
