package app.fresence.client.store

import app.fresence.model.fits
import app.fresence.protocol.TILE_ART_MAX_PACKED_BYTES
import app.fresence.protocol.TILE_ART_MAX_UNPACKED_BYTES
import fresence.content.v1.TileArt
import okio.ByteString
import okio.IOException

/** Null past a bound a viewer refuses. */
internal fun packedArt(art: TileArt, starts: Int): ByteString? {
    if (!art.fits(starts)) return null
    return deflated { TileArt.ADAPTER.encode(it, art) }.takeIf { it.size <= TILE_ART_MAX_PACKED_BYTES }
}

/** Null for a body that is not an art or unpacks past the bound, which is read no further. */
internal fun unpackedArt(packed: ByteString): TileArt? {
    if (packed.size > TILE_ART_MAX_PACKED_BYTES) return null
    return try {
        inflated(packed, TILE_ART_MAX_UNPACKED_BYTES)?.let(TileArt.ADAPTER::decode)
    } catch (_: IOException) {
        null
    }
}
