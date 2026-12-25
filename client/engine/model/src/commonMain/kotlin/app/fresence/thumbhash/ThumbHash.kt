// Port of ThumbHash by Evan Wallace (https://github.com/evanw/thumbhash), MIT licensed.
package app.fresence.thumbhash

import app.fresence.protocol.Base64Url
import app.fresence.protocol.Bytes
import okio.ByteString
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

const val THUMBHASH_MAX_SIDE = 100

private class DctChannel(val dc: Double, val ac: DoubleArray, val scale: Double)

private fun dct(values: DoubleArray, w: Int, h: Int, nx: Int, ny: Int): DctChannel {
    var dc = 0.0
    val ac = ArrayList<Double>()
    var scale = 0.0
    val fx = DoubleArray(w)
    for (cy in 0 until ny) {
        var cx = 0
        while (cx * ny < nx * (ny - cy)) {
            for (x in 0 until w) fx[x] = cos(PI / w * cx * (x + 0.5))
            var f = 0.0
            for (y in 0 until h) {
                val fy = cos(PI / h * cy * (y + 0.5))
                for (x in 0 until w) f += values[x + y * w] * fx[x] * fy
            }
            f /= (w * h)
            if (cx > 0 || cy > 0) {
                ac += f
                scale = max(scale, abs(f))
            } else {
                dc = f
            }
            cx++
        }
    }
    val normalized = if (scale > 0) DoubleArray(ac.size) { 0.5 + 0.5 / scale * ac[it] } else ac.toDoubleArray()
    return DctChannel(dc, normalized, scale)
}

fun argbToThumbHash(width: Int, height: Int, argb: IntArray): ByteArray {
    require(width in 1..THUMBHASH_MAX_SIDE && height in 1..THUMBHASH_MAX_SIDE) {
        "thumbhash frame must be at most ${THUMBHASH_MAX_SIDE}x$THUMBHASH_MAX_SIDE, got ${width}x$height"
    }
    fun alphaOf(px: Int) = ((px ushr 24) and 0xFF) / 255.0
    var avgR = 0.0
    var avgG = 0.0
    var avgB = 0.0
    var avgA = 0.0
    for (px in argb) {
        val alpha = alphaOf(px)
        avgR += alpha / 255 * ((px ushr 16) and 0xFF)
        avgG += alpha / 255 * ((px ushr 8) and 0xFF)
        avgB += alpha / 255 * (px and 0xFF)
        avgA += alpha
    }
    if (avgA > 0) {
        avgR /= avgA
        avgG /= avgA
        avgB /= avgA
    }
    val hasAlpha = avgA < width * height
    val lLimit = if (hasAlpha) 5 else 7
    val lx = max(1, (lLimit * width.toDouble() / max(width, height)).roundToInt())
    val ly = max(1, (lLimit * height.toDouble() / max(width, height)).roundToInt())

    val l = DoubleArray(width * height)
    val p = DoubleArray(width * height)
    val q = DoubleArray(width * height)
    val a = DoubleArray(width * height)
    for (i in argb.indices) {
        val px = argb[i]
        val alpha = alphaOf(px)
        val r = avgR * (1 - alpha) + alpha / 255 * ((px ushr 16) and 0xFF)
        val g = avgG * (1 - alpha) + alpha / 255 * ((px ushr 8) and 0xFF)
        val b = avgB * (1 - alpha) + alpha / 255 * (px and 0xFF)
        l[i] = (r + g + b) / 3
        p[i] = (r + g) / 2 - b
        q[i] = r - g
        a[i] = alpha
    }

    val lChan = dct(l, width, height, max(3, lx), max(3, ly))
    val pChan = dct(p, width, height, 3, 3)
    val qChan = dct(q, width, height, 3, 3)
    val aChan = if (hasAlpha) dct(a, width, height, 5, 5) else null

    val isLandscape = width > height
    val header24 = (63 * lChan.dc).roundToInt() or
        ((31.5 + 31.5 * pChan.dc).roundToInt() shl 6) or
        ((31.5 + 31.5 * qChan.dc).roundToInt() shl 12) or
        ((31 * lChan.scale).roundToInt() shl 18) or
        (if (hasAlpha) 1 shl 23 else 0)
    val header16 = (if (isLandscape) ly else lx) or
        ((63 * pChan.scale).roundToInt() shl 3) or
        ((63 * qChan.scale).roundToInt() shl 9) or
        (if (isLandscape) 1 shl 15 else 0)

    val channels = listOfNotNull(lChan, pChan, qChan, aChan)
    val acStart = if (aChan != null) 6 else 5
    val hash = ByteArray(acStart + (channels.sumOf { it.ac.size } + 1) / 2)
    hash[0] = header24.toByte()
    hash[1] = (header24 shr 8).toByte()
    hash[2] = (header24 shr 16).toByte()
    hash[3] = header16.toByte()
    hash[4] = (header16 shr 8).toByte()
    if (aChan != null) hash[5] = ((15 * aChan.dc).roundToInt() or ((15 * aChan.scale).roundToInt() shl 4)).toByte()
    var acIndex = 0
    for (v in channels.flatMap { it.ac.asList() }) {
        val at = acStart + (acIndex shr 1)
        hash[at] = (hash[at].toInt() or ((15 * v).roundToInt() shl ((acIndex and 1) shl 2))).toByte()
        acIndex++
    }
    return hash
}

class RgbaImage(val width: Int, val height: Int, val rgba: ByteArray)

private const val THUMB_SIDE = 32
private const val SATURATION_BOOST = 1.25

fun thumbHashImage(hash: Bytes): RgbaImage? = runCatching { thumbHashToRgba(Base64Url.decode(hash)) }.getOrNull()

fun thumbHashImage(hash: ByteString): RgbaImage? = runCatching { thumbHashToRgba(hash.toByteArray()) }.getOrNull()

fun thumbHashAspect(hash: Bytes): Float? = runCatching { Base64Url.decode(hash) }.getOrNull()?.let(::thumbHashAspect)

fun thumbHashAspect(hash: ByteString): Float? = thumbHashAspect(hash.toByteArray())

private fun thumbHashAspect(bytes: ByteArray): Float? = runCatching {
    approximateAspectRatio(IntArray(bytes.size) { bytes[it].toInt() and 0xff }).toFloat()
}.getOrNull()?.takeIf { it.isFinite() && it > 0f }

fun thumbHashToRgba(hash: ByteArray): RgbaImage {
    val u = IntArray(hash.size) { hash[it].toInt() and 0xff }
    val header24 = u[0] or (u[1] shl 8) or (u[2] shl 16)
    val header16 = u[3] or (u[4] shl 8)
    val lDc = (header24 and 63) / 63.0
    val pDc = ((header24 shr 6) and 63) / 31.5 - 1
    val qDc = ((header24 shr 12) and 63) / 31.5 - 1
    val lScale = ((header24 shr 18) and 31) / 31.0
    val hasAlpha = header24 shr 23 != 0
    val pScale = ((header16 shr 3) and 63) / 63.0
    val qScale = ((header16 shr 9) and 63) / 63.0
    val isLandscape = header16 shr 15 != 0
    val lx = max(3, if (isLandscape) (if (hasAlpha) 5 else 7) else header16 and 7)
    val ly = max(
        3,
        if (isLandscape) {
            header16 and 7
        } else if (hasAlpha) {
            5
        } else {
            7
        },
    )
    val aDc = if (hasAlpha) (u[5] and 15) / 15.0 else 1.0
    val aScale = (u[5] shr 4) / 15.0

    val acStart = if (hasAlpha) 6 else 5
    var acIndex = 0
    fun channel(nx: Int, ny: Int, scale: Double): DoubleArray {
        val ac = ArrayList<Double>()
        for (cy in 0 until ny) {
            var cx = if (cy > 0) 0 else 1
            while (cx * ny < nx * (ny - cy)) {
                val nibble = (u[acStart + (acIndex shr 1)] shr ((acIndex and 1) shl 2)) and 15
                ac += (nibble / 7.5 - 1) * scale
                acIndex++
                cx++
            }
        }
        return ac.toDoubleArray()
    }
    val lAc = channel(lx, ly, lScale)
    val pAc = channel(3, 3, pScale * SATURATION_BOOST)
    val qAc = channel(3, 3, qScale * SATURATION_BOOST)
    val aAc = if (hasAlpha) channel(5, 5, aScale) else DoubleArray(0)

    val ratio = approximateAspectRatio(u)
    val w = (if (ratio > 1) THUMB_SIDE.toDouble() else THUMB_SIDE * ratio).roundToInt()
    val h = (if (ratio > 1) THUMB_SIDE / ratio else THUMB_SIDE.toDouble()).roundToInt()
    val rgba = ByteArray(w * h * 4)
    val fx = DoubleArray(max(lx, if (hasAlpha) 5 else 3))
    val fy = DoubleArray(max(ly, if (hasAlpha) 5 else 3))
    var i = 0
    for (y in 0 until h) {
        for (x in 0 until w) {
            var l = lDc
            var p = pDc
            var q = qDc
            var a = aDc
            for (cx in fx.indices) fx[cx] = cos(PI / w * (x + 0.5) * cx)
            for (cy in fy.indices) fy[cy] = cos(PI / h * (y + 0.5) * cy)

            var j = 0
            for (cy in 0 until ly) {
                val fy2 = fy[cy] * 2
                var cx = if (cy > 0) 0 else 1
                while (cx * ly < lx * (ly - cy)) {
                    l += lAc[j++] * fx[cx] * fy2
                    cx++
                }
            }
            j = 0
            for (cy in 0 until 3) {
                val fy2 = fy[cy] * 2
                for (cx in (if (cy > 0) 0 else 1) until 3 - cy) {
                    val f = fx[cx] * fy2
                    p += pAc[j] * f
                    q += qAc[j] * f
                    j++
                }
            }
            if (hasAlpha) {
                j = 0
                for (cy in 0 until 5) {
                    val fy2 = fy[cy] * 2
                    for (cx in (if (cy > 0) 0 else 1) until 5 - cy) a += aAc[j++] * fx[cx] * fy2
                }
            }

            val b = l - 2.0 / 3 * p
            val r = (3 * l - b + q) / 2
            val g = r - q
            rgba[i] = channelByte(r)
            rgba[i + 1] = channelByte(g)
            rgba[i + 2] = channelByte(b)
            rgba[i + 3] = channelByte(a)
            i += 4
        }
    }
    return RgbaImage(w, h, rgba)
}

private fun channelByte(v: Double): Byte = max(0.0, 255 * min(1.0, v)).toInt().toByte()

private fun approximateAspectRatio(u: IntArray): Double {
    val header = u[3]
    val hasAlpha = u[2] and 0x80 != 0
    val isLandscape = u[4] and 0x80 != 0
    val lx = if (isLandscape) (if (hasAlpha) 5 else 7) else header and 7
    val ly = if (isLandscape) {
        header and 7
    } else if (hasAlpha) {
        5
    } else {
        7
    }
    return lx.toDouble() / ly
}
