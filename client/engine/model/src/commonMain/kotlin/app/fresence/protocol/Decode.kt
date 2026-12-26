package app.fresence.protocol

import com.squareup.wire.ProtoAdapter
import okio.ByteString
import okio.ByteString.Companion.toByteString
import okio.IOException

// On malformed input Wire throws not only IOException but also what a generated class or a java.time value throws.
fun <M : Any> ProtoAdapter<M>.decodeUntrusted(bytes: ByteString): M = try {
    decode(bytes)
} catch (e: RuntimeException) {
    throw IOException("malformed ${type?.simpleName}", e)
}

fun <M : Any> ProtoAdapter<M>.decodeUntrusted(bytes: ByteArray): M = decodeUntrusted(bytes.toByteString())
