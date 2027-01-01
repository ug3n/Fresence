package app.fresence.client.store

import app.fresence.model.fits
import app.fresence.protocol.TILE_ART_MAX_PACKED_BYTES
import app.fresence.protocol.TILE_ART_MAX_UNPACKED_BYTES
import fresence.content.v1.TileArt
import okio.Buffer
import okio.ByteString
import okio.DeflaterSink
import okio.IOException
import okio.InflaterSource
import okio.buffer
import java.util.zip.Deflater
import java.util.zip.Inflater

/** Null past a bound a viewer refuses. */
internal fun packedArt(art: TileArt, starts: Int): ByteString? {
    if (!art.fits(starts)) return null
    val packed = Buffer()
    val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
    DeflaterSink(packed, deflater).buffer().use { TileArt.ADAPTER.encode(it, art) }
    return packed.takeIf { it.size <= TILE_ART_MAX_PACKED_BYTES }?.readByteString()
}

/** Null for a body that is not an art or unpacks past the bound, which is read no further. */
internal fun unpackedArt(packed: ByteString): TileArt? {
    if (packed.size > TILE_ART_MAX_PACKED_BYTES) return null
    return try {
        InflaterSource(Buffer().write(packed), Inflater(true)).buffer().use { source ->
            if (source.request(TILE_ART_MAX_UNPACKED_BYTES + 1L)) null else TileArt.ADAPTER.decode(source.readByteString())
        }
    } catch (_: IOException) {
        null
    }
}
