package app.fresence.client.tiles.records

import app.fresence.client.delivery.Written
import app.fresence.client.delivery.tileRecordsKey
import app.fresence.model.mergeRecords
import app.fresence.protocol.TILE_RECORDS_OBJECT_MAX_BYTES
import fresence.content.v1.Content
import fresence.content.v1.TileRecord
import fresence.content.v1.TileRecords
import fresence.content.v1.Tombstone
import fresence.local.v1.ContentWrite
import okio.ByteString

private const val YEAR_LENGTH = 4

/** [copies] are own objects to write; a write of [removals] yields to a queued write of its object. */
internal class Inheritance(val copies: List<TileRecords>, val removals: List<ContentWrite>)

/**
 * What the objects of removed devices and the own months of a past year ask of [device]. Such an object goes only once the
 * logged own objects that stay hold all of it, so a copy that never leaves the queue loses nothing. No bound of the tile or
 * the account stops a copy: the object it is taken from goes afterwards.
 */
internal fun inheritRecords(
    logged: List<Written>,
    unsent: List<TileRecords>,
    // Only a known revocation: a device list not loaded yet or behind would miss a live device and take its object away.
    removed: (ByteString) -> Boolean,
    device: ByteString,
    year: String,
    newPart: () -> Int,
): Inheritance {
    val objects = logged.mapNotNull { written -> written.content.tile_records?.let { written to it } }
    val own = (objects.map { it.second } + unsent).filter { it.device == device }.associateBy(::tileRecordsKey)
    val closed = own.filterValues { it.month.closedBy(year) != it.month }
    val sources = objects.map { it.second }.filter { removed(it.device) } + closed.values
    if (sources.isEmpty()) return Inheritance(emptyList(), emptyList())
    val open = (own - closed.keys).values
    val copies = sources.groupBy { it.tile }.flatMap { (tile, ofTile) ->
        Heir(tile, open.filter { it.tile == tile }, device, newPart).take(ofTile, year)
    }
    val going = objects.filter { (_, held) -> removed(held.device) || tileRecordsKey(held) in closed }
    val staying = objects.map { it.second }.filter { it.device == device && tileRecordsKey(it) !in closed }
    val removals = going.filter { (_, source) -> covers(staying.filter { it.tile == source.tile }, source) }
        .map { (written, source) -> removalOf(written, source) }
    return Inheritance(copies, removals)
}

private fun covers(own: List<TileRecords>, source: TileRecords): Boolean = mergeRecords(own) == mergeRecords(own + source)

private class Heir(private val tile: String, own: List<TileRecords>, private val device: ByteString, private val newPart: () -> Int) {
    private val held = own.associateByTo(LinkedHashMap(), ::tileRecordsKey)
    private val changed = LinkedHashSet<String>()

    fun take(sources: List<TileRecords>, year: String): List<TileRecords> {
        val mine = mergeRecords(held.values.toList()).associateBy { it.id }
        for (record in mergeRecords(held.values + sources)) {
            val before = mine[record.id]
            if (record == before) continue
            val holder = before?.let { old -> held.values.find { old in it.records } }
            put(record, holder, holder?.month ?: sources.first { record in it.records }.month.closedBy(year))
        }
        return changed.map(held::getValue)
    }

    private fun put(record: TileRecord, holder: TileRecords?, month: String) {
        val roomiest = held.values.filter { it.month == month }.minByOrNull { it.encodedBytes }
        val written = listOfNotNull(holder, roomiest).map { it.with(record) }
            .firstOrNull { it.encodedBytes <= TILE_RECORDS_OBJECT_MAX_BYTES }
            ?: TileRecords(tile = tile, month = month, device = device, part = newPart(), records = listOf(record))
        val key = tileRecordsKey(written)
        held[key] = written
        changed += key
    }
}

private fun String.closedBy(year: String): String = take(YEAR_LENGTH).let { if (it < year) it else this }

private fun removalOf(written: Written, source: TileRecords): ContentWrite {
    val removed = Content(tile_records = source.copy(records = emptyList()))
    val tombstone = Content(tombstone = Tombstone(removed = removed))
    return ContentWrite(written.group, tombstone.encodeByteString(), written.author.bytes, written.seq)
}
