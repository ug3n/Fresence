package app.fresence.model

import fresence.content.v1.PhotoMime
import okio.ByteString
import kotlin.jvm.JvmInline

const val AVATAR_MAX_SIDE = 256
const val AVATAR_MAX_BYTES = 12 * 1024
const val AVATAR_BLOB_MAX_BYTES = 16 * 1024

@JvmInline
value class Avatar(val bytes: ByteString)

class PhotoFormat(val mime: PhotoMime, val width: Int, val height: Int, val animated: Boolean = false)

fun avatarOf(image: ByteString): Avatar? {
    if (image.size == 0 || image.size > AVATAR_MAX_BYTES) return null
    val format = photoFormat(image.toByteArray()) ?: return null
    if (format.mime == PhotoMime.PHOTO_MIME_AVIF || format.animated || format.width !in 1..AVATAR_MAX_SIDE || format.width != format.height) return null
    return Avatar(image)
}

private fun ByteArray.u8(at: Int): Int = this[at].toInt() and 0xFF

private fun ByteArray.u16(at: Int): Int = (u8(at) shl 8) or u8(at + 1)

private fun ByteArray.u16le(at: Int): Int = u8(at) or (u8(at + 1) shl 8)

private fun ByteArray.u24le(at: Int): Int = u16le(at) or (u8(at + 2) shl 16)

private fun ByteArray.ascii(at: Int, text: String): Boolean = at + text.length <= size && text.indices.all { this[at + it] == text[it].code.toByte() }

private val sofMarkers = (0xC0..0xCF).toSet() - setOf(0xC4, 0xC8, 0xCC)

private const val JPEG_SOI = 0xFFD8
private const val WEBP_MIN_BYTES = 30

fun photoFormat(data: ByteArray): PhotoFormat? = jpegFormat(data) ?: webpFormat(data) ?: avifFormat(data)

private fun jpegFormat(data: ByteArray): PhotoFormat? {
    if (data.size < 4 || data.u16(0) != JPEG_SOI) return null
    var i = 2
    while (i + 4 <= data.size) {
        if (data[i] != 0xFF.toByte()) return null
        val marker = data.u8(i + 1)
        when {
            marker == 0xFF -> i += 1
            marker in 0xD0..0xD9 || marker == 0x01 -> i += 2
            marker in sofMarkers ->
                return if (i + 9 <= data.size) PhotoFormat(PhotoMime.PHOTO_MIME_JPEG, data.u16(i + 7), data.u16(i + 5)) else null
            else -> i += 2 + data.u16(i + 2)
        }
    }
    return null
}

// Header layouts: https://developers.google.com/speed/webp/docs/riff_container
private fun webpFormat(data: ByteArray): PhotoFormat? {
    if (data.size < WEBP_MIN_BYTES || !data.ascii(0, "RIFF") || !data.ascii(8, "WEBP")) return null
    val (width, height) = when {
        data.ascii(12, "VP8X") -> 1 + data.u24le(24) to 1 + data.u24le(27)
        data.ascii(12, "VP8 ") -> (data.u16le(26) and 0x3FFF) to (data.u16le(28) and 0x3FFF)
        data.ascii(12, "VP8L") && data.u8(20) == 0x2F -> {
            val bits = data.u16le(21) or (data.u16le(23) shl 16)
            1 + (bits and 0x3FFF) to 1 + ((bits ushr 14) and 0x3FFF)
        }
        else -> return null
    }
    return PhotoFormat(PhotoMime.PHOTO_MIME_WEBP, width, height, animated = data.ascii(12, "VP8X") && (data.u8(20) and 0x02) != 0)
}

private fun ByteArray.u32(at: Int): Long = (u16(at).toLong() shl 16) or u16(at + 2).toLong()

private const val MIN_BOX_BYTES = 8

private class PhotoBox(val type: String, val payload: Int, val end: Int)

private fun photoBoxes(data: ByteArray, start: Int, end: Int): List<PhotoBox>? {
    val boxes = mutableListOf<PhotoBox>()
    var at = start
    while (at < end) {
        if (end - at < MIN_BOX_BYTES) break
        val size = data.u32(at)
        val header = if (size == 1L) 16 else 8
        if (end - at < header) return null
        val length = when (size) {
            0L -> (end - at).toLong()
            1L -> {
                if (data.u32(at + 8) != 0L) return null
                data.u32(at + 12)
            }
            else -> size
        }
        if (length < header || length > end - at) return null
        val next = at + length.toInt()
        boxes += PhotoBox(data.decodeToString(at + 4, at + 8), at + header, next)
        at = next
    }
    return boxes
}

private fun avifFormat(data: ByteArray): PhotoFormat? {
    val boxes = photoBoxes(data, 0, data.size) ?: return null
    val type = boxes.firstOrNull { it.type == "ftyp" } ?: return null
    if (type.end - type.payload < 8 || (type.end - type.payload) % 4 != 0) return null
    val brands = listOf(type.payload) + (type.payload + 8 until type.end step 4)
    if (brands.none { data.ascii(it, "avif") }) return null
    val meta = boxes.firstOrNull { it.type == "meta" } ?: return null
    if (meta.end - meta.payload < 4) return null
    val metadata = photoBoxes(data, meta.payload + 4, meta.end) ?: return null
    if (boxes.none { it.type == "mdat" && it.end > it.payload } && metadata.none { it.type == "idat" && it.end > it.payload }) return null
    val properties = metadata.firstOrNull { it.type == "iprp" } ?: return null
    val container = photoBoxes(data, properties.payload, properties.end)?.firstOrNull { it.type == "ipco" } ?: return null
    val sizes = photoBoxes(data, container.payload, container.end) ?: return null
    val largest = sizes.filter { it.type == "ispe" }.map { box ->
        if (box.end - box.payload != 12 || data.u32(box.payload) != 0L) return null
        val width = data.u32(box.payload + 4)
        val height = data.u32(box.payload + 8)
        if (width !in 1..Int.MAX_VALUE.toLong() || height !in 1..Int.MAX_VALUE.toLong()) return null
        width.toInt() to height.toInt()
    }.maxByOrNull { maxOf(it.first, it.second) } ?: return null
    val primary = primaryProperties(data, metadata, properties, sizes) ?: sizes
    val (width, height) = primary.firstOrNull { it.type == "clap" }?.let { cleanAperture(data, it, largest) } ?: largest
    val quarterTurned = primary.firstOrNull { it.type == "irot" && it.end - it.payload == 1 }?.let { data.u8(it.payload) and 1 == 1 } ?: false
    return if (quarterTurned) PhotoFormat(PhotoMime.PHOTO_MIME_AVIF, height, width) else PhotoFormat(PhotoMime.PHOTO_MIME_AVIF, width, height)
}

private fun primaryProperties(data: ByteArray, metadata: List<PhotoBox>, properties: PhotoBox, all: List<PhotoBox>): List<PhotoBox>? {
    val primaryItem = metadata.firstOrNull { it.type == "pitm" }?.let { primaryItemId(data, it) } ?: return null
    val association = photoBoxes(data, properties.payload, properties.end)?.firstOrNull { it.type == "ipma" } ?: return null
    return associatedIndexes(data, association, primaryItem)?.mapNotNull { all.getOrNull(it - 1) }
}

private fun primaryItemId(data: ByteArray, box: PhotoBox): Long? {
    val wide = box.end - box.payload >= 8 && data.u8(box.payload) != 0
    val length = if (wide) 8 else 6
    if (box.end - box.payload < length) return null
    return if (wide) data.u32(box.payload + 4) else data.u16(box.payload + 4).toLong()
}

private fun associatedIndexes(data: ByteArray, box: PhotoBox, item: Long): List<Int>? {
    if (box.end - box.payload < 8) return null
    val wideItems = data.u8(box.payload) != 0
    val wideIndexes = data.u8(box.payload + 3) and 1 == 1
    val itemBytes = if (wideItems) 4 else 2
    val indexBytes = if (wideIndexes) 2 else 1
    var at = box.payload + 8
    repeat(data.u32(box.payload + 4).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) {
        if (at + itemBytes + 1 > box.end) return null
        val id = if (wideItems) data.u32(at) else data.u16(at).toLong()
        val count = data.u8(at + itemBytes)
        at += itemBytes + 1
        if (at + count * indexBytes > box.end) return null
        if (id == item) {
            return (0 until count).map { if (wideIndexes) data.u16(at + it * 2) and 0x7FFF else data.u8(at + it) and 0x7F }
        }
        at += count * indexBytes
    }
    return null
}

private fun cleanAperture(data: ByteArray, box: PhotoBox, image: Pair<Int, Int>): Pair<Int, Int>? {
    if (box.end - box.payload != 32) return null
    val width = data.u32(box.payload) / data.u32(box.payload + 4).coerceAtLeast(1)
    val height = data.u32(box.payload + 8) / data.u32(box.payload + 12).coerceAtLeast(1)
    return if (width in 1..image.first && height in 1..image.second) width.toInt() to height.toInt() else null
}
