package app.fresence.client.crypto

import app.fresence.client.runtime.RandomSource
import okio.ByteString
import okio.ByteString.Companion.toByteString

class SealedPhoto(val key: ByteString, val blob: ByteArray)

fun sealPhoto(random: RandomSource, plaintext: ByteArray): SealedPhoto {
    val key = random.bytes(KEY_SIZE)
    return SealedPhoto(key.toByteString(), sealBlob(random, key, plaintext))
}

fun openPhoto(key: ByteString, blob: ByteArray): ByteArray = openBlob(key.toByteArray(), blob)

internal fun photoOpener(key: ByteString) = NonceFirstOpener(key.toByteArray())
