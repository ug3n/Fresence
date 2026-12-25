package app.fresence.desktop

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException

// Phones decode each AV1 frame of an AVIF with a MediaCodec that has a size cap (the Redmi Note 12: 1920x1080 and 1280x1280),
// so a larger photo is a grid of tiles no larger than androidx AvifWriter's 512.
private const val MAX_AVIF_TILE_SIDE = 512

// MIAF 7.3.11.4 (libavif and so Chrome refuse otherwise): a 4:2:0 grid has even output and tile sides, tiles at least 64.
private const val MIN_AVIF_TILE_SIDE = 64

internal class AvifGrid(photoWidth: Int, photoHeight: Int) {
    val single = maxOf(photoWidth, photoHeight) <= MAX_AVIF_TILE_SIDE || minOf(photoWidth, photoHeight) < MIN_AVIF_TILE_SIDE
    val width = if (single) photoWidth else photoWidth and 1.inv()
    val height = if (single) photoHeight else photoHeight and 1.inv()
    val columns = (width + MAX_AVIF_TILE_SIDE - 1) / MAX_AVIF_TILE_SIDE
    val rows = (height + MAX_AVIF_TILE_SIDE - 1) / MAX_AVIF_TILE_SIDE
    val tileWidth = evenCeil(width, columns)
    val tileHeight = evenCeil(height, rows)

    private fun evenCeil(side: Int, parts: Int): Int {
        val share = (side + parts - 1) / parts
        return if (single) share else share + share % 2
    }
}

internal class AvifItem(val brands: ByteArray, val properties: List<ByteArray>, val payload: ByteArray)

private class Box(val type: String, val start: Int, val payload: Int, val end: Int)

private fun ByteArray.u32(at: Int) = (0 until 4).fold(0) { value, index -> (value shl 8) or (this[at + index].toInt() and 0xFF) }

private fun ByteArray.boxes(from: Int, to: Int): List<Box> {
    val found = mutableListOf<Box>()
    var at = from
    while (at + 8 <= to) {
        val size = u32(at)
        if (size < 8 || at + size > to) throw IOException("avif_item_unreadable")
        found += Box(decodeToString(at + 4, at + 8), at, at + 8, at + size)
        at += size
    }
    return found
}

private fun List<Box>.named(type: String) = firstOrNull { it.type == type } ?: throw IOException("avif_item_missing_$type")

internal fun avifItem(file: ByteArray): AvifItem {
    val top = file.boxes(0, file.size)
    val meta = top.named("meta")
    val properties = file.boxes(meta.payload + 4, meta.end).named("iprp").let { file.boxes(it.payload, it.end) }.named("ipco")
    val kept = file.boxes(properties.payload, properties.end).filter { it.type in setOf("av1C", "pixi", "colr") }
    val ftyp = top.named("ftyp")
    val mdat = top.named("mdat")
    return AvifItem(
        file.copyOfRange(ftyp.payload, ftyp.end),
        kept.map { file.copyOfRange(it.start, it.end) },
        file.copyOfRange(mdat.payload, mdat.end),
    )
}

private const val GRID_ITEM = 1
private const val HIDDEN = 1

private fun box(type: String, version: Int? = null, flags: Int = 0, body: DataOutputStream.() -> Unit): ByteArray {
    val content = ByteArrayOutputStream().also {
        DataOutputStream(it).apply {
            if (version != null) writeInt((version shl 24) or flags)
            body()
        }
    }.toByteArray()
    return ByteArrayOutputStream().also { out ->
        DataOutputStream(out).apply {
            writeInt(content.size + 8)
            writeBytes(type)
            write(content)
        }
    }.toByteArray()
}

private fun ispe(width: Int, height: Int) = box("ispe", 0) {
    writeInt(width)
    writeInt(height)
}

internal fun avifGridFile(grid: AvifGrid, tiles: List<AvifItem>): ByteArray {
    require(tiles.size == grid.columns * grid.rows)
    val properties = mutableListOf(ispe(grid.tileWidth, grid.tileHeight), ispe(grid.width, grid.height))
    fun indexOf(property: ByteArray) =
        properties.indexOfFirst { it.contentEquals(property) }.takeIf { it >= 0 } ?: properties.size.also { properties += property }
    val tileProperties = tiles.map { tile -> tile.properties.map { indexOf(it) + 1 } }
    val shared = tiles.first().properties.filter { String(it, 4, 4, Charsets.ISO_8859_1) != "av1C" }.map { indexOf(it) + 1 }
    val tileIds = tiles.indices.map { GRID_ITEM + 1 + it }
    val gridDescriptor = ByteArrayOutputStream().also { out ->
        DataOutputStream(out).apply {
            writeByte(0)
            writeByte(0)
            writeByte(grid.rows - 1)
            writeByte(grid.columns - 1)
            writeShort(grid.width)
            writeShort(grid.height)
        }
    }.toByteArray()
    fun meta(mdatPayload: Int) = box("meta", 0) {
        write(
            box("hdlr", 0) {
                writeInt(0)
                writeBytes("pict")
                repeat(3) { writeInt(0) }
                writeByte(0)
            },
        )
        write(box("pitm", 0) { writeShort(GRID_ITEM) })
        write(
            box("iloc", 1) {
                writeByte(0x44)
                writeByte(0x00)
                writeShort(tiles.size + 1)
                writeShort(GRID_ITEM)
                writeShort(1)
                writeShort(0)
                writeShort(1)
                writeInt(0)
                writeInt(gridDescriptor.size)
                var offset = mdatPayload
                tiles.forEachIndexed { index, tile ->
                    writeShort(tileIds[index])
                    writeShort(0)
                    writeShort(0)
                    writeShort(1)
                    writeInt(offset)
                    writeInt(tile.payload.size)
                    offset += tile.payload.size
                }
            },
        )
        write(
            box("iinf", 0) {
                writeShort(tiles.size + 1)
                write(
                    box("infe", 2) {
                        writeShort(GRID_ITEM)
                        writeShort(0)
                        writeBytes("grid")
                        writeByte(0)
                    },
                )
                tileIds.forEach { id ->
                    write(
                        box("infe", 2, HIDDEN) {
                            writeShort(id)
                            writeShort(0)
                            writeBytes("av01")
                            writeByte(0)
                        },
                    )
                }
            },
        )
        write(
            box("iref", 0) {
                write(
                    box("dimg") {
                        writeShort(GRID_ITEM)
                        writeShort(tileIds.size)
                        tileIds.forEach { writeShort(it) }
                    },
                )
            },
        )
        write(
            box("iprp") {
                write(box("ipco") { properties.forEach { write(it) } })
                write(
                    box("ipma", 0) {
                        writeInt(tiles.size + 1)
                        val gridAssociations = listOf(2) + shared
                        writeShort(GRID_ITEM)
                        writeByte(gridAssociations.size)
                        gridAssociations.forEach { writeByte(it) }
                        tiles.indices.forEach { index ->
                            val associations = listOf(1) + tileProperties[index]
                            writeShort(tileIds[index])
                            writeByte(associations.size)
                            associations.forEach { property ->
                                val essential = String(properties[property - 1], 4, 4, Charsets.ISO_8859_1) == "av1C"
                                writeByte(if (essential) 0x80 or property else property)
                            }
                        }
                    },
                )
            },
        )
        write(box("idat") { write(gridDescriptor) })
    }
    val ftyp = box("ftyp") { write(tiles.first().brands) }
    val head = ftyp.size + meta(0).size
    val mdatPayload = head + 8
    return ByteArrayOutputStream().also { out ->
        out.write(ftyp)
        out.write(meta(mdatPayload))
        DataOutputStream(out).apply {
            writeInt(8 + tiles.sumOf { it.payload.size })
            writeBytes("mdat")
        }
        tiles.forEach { out.write(it.payload) }
    }.toByteArray()
}
