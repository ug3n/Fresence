package app.fresence.client.runtime

import app.fresence.model.CropRect
import okio.ByteString

const val MAX_PHOTO_SOURCE_BYTES = 32 shl 20

enum class PhotoEncoding { WEBP, AVIF }

fun interface PhotoEncoder {
    fun encode(image: ByteArray, maxSide: Int, quality: Int, crop: CropRect?, format: PhotoEncoding): ByteArray?

    fun encode(image: ByteArray, maxSide: Int, quality: Int, format: PhotoEncoding): ByteArray? = encode(image, maxSide, quality, null, format)

    fun thumbhash(photo: ByteArray): ByteString? = null
}
