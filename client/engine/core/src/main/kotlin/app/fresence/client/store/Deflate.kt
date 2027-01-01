package app.fresence.client.store

import okio.Buffer
import okio.BufferedSink
import okio.ByteString
import okio.DeflaterSink
import okio.IOException
import okio.InflaterSource
import okio.buffer
import java.util.zip.Deflater
import java.util.zip.Inflater

/** Android and the desktop give different bytes for equal input. */
internal fun deflated(write: (BufferedSink) -> Unit): ByteString {
    val packed = Buffer()
    DeflaterSink(packed, Deflater(Deflater.BEST_COMPRESSION, true)).buffer().use(write)
    return packed.readByteString()
}

/** Null for a broken body or one that unpacks past `bound` bytes, which is read no further. */
internal fun inflated(packed: ByteString, bound: Int): ByteString? = try {
    InflaterSource(Buffer().write(packed), Inflater(true)).buffer().use { source ->
        if (source.request(bound + 1L)) null else source.readByteString()
    }
} catch (_: IOException) {
    null
}
