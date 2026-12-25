package app.fresence.desktop

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val TIFF_MAGIC = 42
private const val MAX_IFDS = 32
private const val MAX_SUB_IFDS = 16
private const val PREVIEW_MAX_BYTES = 64 shl 20
private const val TAG_COMPRESSION = 259
private const val TAG_PHOTOMETRIC = 262
private const val TAG_STRIP_OFFSETS = 273
private const val TAG_STRIP_BYTE_COUNTS = 279
private const val TAG_SUB_IFDS = 330
private const val TAG_JPEG_OFFSET = 513
private const val TAG_JPEG_LENGTH = 514
private const val TYPE_SHORT = 3
private val JPEG_COMPRESSIONS = setOf(6L, 7L)
private val RAW_PHOTOMETRICS = setOf(32803L, 34892L)
private val JPEG_START = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())

// The agent cannot take raw sensor data, but a DNG carries JPEG previews the camera already rendered; the largest one goes.
internal fun dngPreview(file: File): ByteArray? = RandomAccessFile(file, "r").use { Tiff(it).largestJpegPreview() }

private class Tiff(private val file: RandomAccessFile) {
    private class Entry(val type: Int, val count: Long, val at: Long)

    private class Span(val at: Long, val length: Long)

    private val order = when (String(bytes(0, 2), Charsets.ISO_8859_1)) {
        "II" -> ByteOrder.LITTLE_ENDIAN
        "MM" -> ByteOrder.BIG_ENDIAN
        else -> throw IOException("dng is not a tiff")
    }

    init {
        if (u16(2) != TIFF_MAGIC) throw IOException("dng is not a tiff")
    }

    fun largestJpegPreview(): ByteArray? = previews()
        .filter { it.length in JPEG_START.size..PREVIEW_MAX_BYTES && it.at + it.length <= file.length() }
        .sortedByDescending { it.length }
        .map { bytes(it.at, it.length.toInt()) }
        .firstOrNull { it.copyOf(JPEG_START.size).contentEquals(JPEG_START) }

    private fun previews(): List<Span> {
        val seen = mutableSetOf<Long>()
        val pending = ArrayDeque(listOf(u32(4)))
        val found = mutableListOf<Span>()
        while (pending.isNotEmpty() && seen.size < MAX_IFDS) {
            val at = pending.removeFirst()
            if (at == 0L || at >= file.length() || !seen.add(at)) continue
            val count = u16(at)
            val entries = (0 until count).associate { i ->
                val entry = at + 2 + 12L * i
                u16(entry) to Entry(u16(entry + 2), u32(entry + 4), entry + 8)
            }
            fun value(tag: Int) = entries[tag]?.let { values(it).firstOrNull() }
            entries[TAG_SUB_IFDS]?.let { pending += values(it).take(MAX_SUB_IFDS) }
            pending += u32(at + 2 + 12L * count)
            if (value(TAG_COMPRESSION) !in JPEG_COMPRESSIONS || value(TAG_PHOTOMETRIC) in RAW_PHOTOMETRICS) continue
            val jpeg = value(TAG_JPEG_OFFSET)?.let { offset -> value(TAG_JPEG_LENGTH)?.let { Span(offset, it) } }
            val strip = entries[TAG_STRIP_OFFSETS]?.takeIf { it.count == 1L }?.let { offsets ->
                value(TAG_STRIP_BYTE_COUNTS)?.let { Span(values(offsets).first(), it) }
            }
            listOfNotNull(jpeg, strip).forEach(found::add)
        }
        return found
    }

    private fun values(entry: Entry): List<Long> {
        val size = if (entry.type == TYPE_SHORT) 2 else 4
        val count = entry.count.coerceAtMost(MAX_SUB_IFDS.toLong()).toInt()
        val base = if (size * entry.count <= 4) entry.at else u32(entry.at)
        return (0 until count).map { if (size == 2) u16(base + 2L * it).toLong() else u32(base + 4L * it) }
    }

    private fun bytes(at: Long, size: Int) = ByteArray(size).also {
        file.seek(at)
        file.readFully(it)
    }

    private fun buffer(at: Long, size: Int) = ByteBuffer.wrap(bytes(at, size)).order(order)

    private fun u16(at: Long) = buffer(at, 2).short.toInt() and 0xFFFF

    private fun u32(at: Long) = buffer(at, 4).int.toLong() and 0xFFFFFFFFL
}
