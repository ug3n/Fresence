package app.fresence.card.tile

import coil3.Image
import coil3.request.ImageRequest

actual fun ImageRequest.Builder.stillFrame(): ImageRequest.Builder = decoderFactory(coil3.decode.SkiaImageDecoder.Factory())

internal actual val Image.isAnimated: Boolean get() = this is AnimatedImage
