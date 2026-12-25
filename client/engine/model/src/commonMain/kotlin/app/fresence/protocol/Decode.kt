package app.fresence.protocol

import com.squareup.wire.ProtoAdapter
import okio.ByteString
import okio.ByteString.Companion.toByteString
import okio.IOException

// Wire throws IllegalStateException or IllegalArgumentException, not only IOException, on some malformed input.
fun <M : Any> ProtoAdapter<M>.decodeUntrusted(bytes: ByteString): M = try {
    decode(bytes)
} catch (e: IllegalStateException) {
    throw IOException("malformed ${type?.simpleName}", e)
} catch (e: IllegalArgumentException) {
    throw IOException("malformed ${type?.simpleName}", e)
}

fun <M : Any> ProtoAdapter<M>.decodeUntrusted(bytes: ByteArray): M = decodeUntrusted(bytes.toByteString())
