package app.fresence.card.sky

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.asComposeShader
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.SamplingMode

/** Sprites of a tile saved as a picture: baked in place and blended where the picture magnifies them. */
fun stillCloudSprites() = CloudSprites(inline = true, bake = ::bakeSpriteAside, tiles = ::blendedTiles)

// ImageShader on desktop takes the nearest texel.
private fun blendedTiles(image: ImageBitmap): Shader =
    image.asSkiaBitmap().makeShader(FilterTileMode.REPEAT, FilterTileMode.CLAMP, SamplingMode.LINEAR).asComposeShader()
