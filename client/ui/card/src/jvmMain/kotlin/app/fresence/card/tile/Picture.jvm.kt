package app.fresence.card.tile

import app.fresence.card.motion.RunGated
import coil3.Image
import coil3.decode.SkiaImageDecoder
import coil3.request.ImageRequest

actual fun ImageRequest.Builder.stillFrame(): ImageRequest.Builder = decoderFactory(SkiaImageDecoder.Factory())

internal actual val Image.isAnimated: Boolean get() = this is AnimatedImage || this is RunGated
