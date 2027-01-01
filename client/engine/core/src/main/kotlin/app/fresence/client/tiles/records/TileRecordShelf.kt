package app.fresence.client.tiles.records

import app.fresence.client.runtime.RandomSource
import app.fresence.model.RecordsBound
import app.fresence.model.boundOfRecords
import app.fresence.model.mergeRecords
import app.fresence.protocol.TILE_RECORDS_OBJECT_MAX_BYTES
import fresence.content.v1.TileRecord
import fresence.content.v1.TileRecords
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.time.Instant
import kotlin.time.toKotlinInstant

private const val PART_BITS = 30

internal fun RandomSource.newPart(): Int = bytes(Int.SIZE_BYTES).toByteString().asByteBuffer().getInt() ushr (Int.SIZE_BITS - PART_BITS)

internal val TileRecords.encodedBytes: Int get() = TileRecords.ADAPTER.encodedSize(this)

internal fun TileRecords.with(record: TileRecord): TileRecords {
    val at = records.indexOfFirst { it.id == record.id }
    return copy(records = if (at < 0) records + record else records.toMutableList().also { it[at] = record })
}

internal sealed interface Shelved {
    data class In(val written: TileRecords) : Shelved

    data class Full(val bound: RecordsBound) : Shelved
}

/**
 * The records objects of all tiles of the account, as [device] holds them and writes its own. A device which lost the
 * account group may get its older objects back later, so [newPart] has to be a number none of them has.
 */
internal class TileRecordShelf(private val objects: List<TileRecords>, private val device: ByteString, private val newPart: () -> Int) {
    fun recordsOf(tile: String): List<TileRecord> = mergeRecords(objects.filter { it.tile == tile })

    /** The own object with [record] in it. A record nobody holds yet goes to [month], any other stays in its own. */
    fun put(tile: String, month: String, record: TileRecord): Shelved {
        val ofTile = objects.filter { it.tile == tile }
        val own = ofTile.filter { it.device == device }
        val replaced = own.holdingNewest(record.id)
        val home = (replaced ?: ofTile.holdingNewest(record.id))?.month ?: month
        val roomiest = own.filter { it.month == home }.minByOrNull { it.encodedBytes }
        val next = TileRecords(tile = tile, month = home, device = device, part = newPart())
        val target = listOfNotNull(replaced, roomiest, next).firstOrNull { it.with(record).encodedBytes <= TILE_RECORDS_OBJECT_MAX_BYTES }
            ?: return Shelved.Full(RecordsBound.OBJECT)
        val written = target.with(record)
        val growth = written.encodedBytes - if (target === next) 0 else target.encodedBytes
        val bound = boundOfRecords(
            objectBytes = written.encodedBytes,
            tileBytes = ofTile.sumOf { it.encodedBytes } + growth,
            accountBytes = objects.sumOf { it.encodedBytes } + growth,
            accountObjects = objects.size + if (target === next) 1 else 0,
        )
        val makesRoom = growth <= 0 || record.deleted
        return if (bound == null || makesRoom) Shelved.In(written) else Shelved.Full(bound)
    }

    private fun List<TileRecords>.holdingNewest(id: ByteString): TileRecords? = mapNotNull { held -> held.records.find { it.id == id }?.let { held to it } }
        .maxByOrNull { (_, version) -> version.edited_at?.toKotlinInstant() ?: Instant.DISTANT_PAST }?.first
}
