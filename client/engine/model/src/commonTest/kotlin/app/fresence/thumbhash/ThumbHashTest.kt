package app.fresence.thumbhash

import app.fresence.protocol.Base64Url
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThumbHashTest {
    private fun RgbaImage.pixel(index: Int): List<Int> = (0 until 4).map { rgba[index * 4 + it].toInt() and 0xff }

    private fun RgbaImage.argb(): IntArray = IntArray(width * height) { i ->
        val (r, g, b, a) = pixel(i)
        (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun image(width: Int, height: Int, rgba: (x: Int, y: Int) -> List<Int>): IntArray = IntArray(width * height) { i ->
        val (r, g, b, a) = rgba(i % width, i / width)
        (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun encode(width: Int, height: Int, rgba: (x: Int, y: Int) -> List<Int>): String =
        Base64Url.encode(argbToThumbHash(width, height, image(width, height, rgba)))

    @Test
    fun encoderMatchesTheReferenceEncoder() {
        assertEquals("mwgOFZhwd3eBeHiHiHiIh3hwB_eI", encode(24, 16) { x, y -> listOf(x * 10, y * 15, (x + y) * 5, 255) })
        assertEquals("ormGGw44cFiHd3dwWPh3eniIj4eIiHg", encode(12, 20) { x, y -> listOf(200, x * 20, 100, 255 - y * 12) })
        assertEquals("XmQBBwBpiFyPeIeGeId4iIeMdQmHsHkB", encode(8, 8) { _, _ -> listOf(40, 120, 200, 255) })
    }

    @Test
    fun decodedHashEncodesBackToACloseImage() {
        val source = thumbHashImage("1QcSHQRnh493V4dIh4eXh1h4kJUI")!!
        val again = thumbHashToRgba(argbToThumbHash(source.width, source.height, source.argb()))
        assertEquals(source.width to source.height, again.width to again.height)
        val meanError = source.rgba.indices.sumOf { abs((source.rgba[it].toInt() and 0xff) - (again.rgba[it].toInt() and 0xff)) }.toDouble() / source.rgba.size
        assertTrue(meanError < 6, "mean channel error $meanError")
    }

    private fun RgbaImage.fnv1a(): String {
        var hash = 0x811c9dc5u
        for (b in rgba) hash = (hash xor (b.toUInt() and 0xffu)) * 0x01000193u
        return hash.toString(16)
    }

    @Test
    fun opaquePortraitMatchesTheReferenceDecoder() {
        val image = thumbHashImage("1QcSHQRnh493V4dIh4eXh1h4kJUI")!!
        assertEquals(23 to 32, image.width to image.height)
        assertContentEquals(listOf(64, 77, 113, 255), image.pixel(0))
        assertContentEquals(listOf(83, 62, 55, 255), image.pixel(image.width * image.height / 2))
        assertContentEquals(listOf(0, 4, 39, 255), image.pixel(image.width * image.height - 1))
        assertEquals("487d64f3", image.fnv1a())
    }

    @Test
    fun translucentLandscapeMatchesTheReferenceDecoder() {
        val image = thumbHashImage("ntaFQ5A7dIdgh3hgcxf2an-Fh3iHaGg")!!
        assertEquals(32 to 19, image.width to image.height)
        assertContentEquals(listOf(18, 33, 226, 229), image.pixel(0))
        assertContentEquals(listOf(124, 108, 135, 183), image.pixel(image.width * image.height / 2))
        assertContentEquals(listOf(148, 184, 108, 119), image.pixel(image.width * image.height - 1))
        assertEquals("e74c6d8", image.fnv1a())
    }

    @Test
    fun aspectFollowsTheEncodedFrame() {
        val flat = { _: Int, _: Int -> listOf(90, 90, 90, 255) }
        assertEquals(1f, thumbHashAspect(encode(100, 100, flat)))
        assertEquals(7f / 4, thumbHashAspect(encode(100, 56, flat)))
        assertEquals(4f / 7, thumbHashAspect(encode(56, 100, flat)))
    }

    @Test
    fun malformedHashDecodesToNothing() {
        assertNull(thumbHashImage("AAE"))
        assertNull(thumbHashImage("not base64!"))
        assertNull(thumbHashAspect("AAE"))
        assertNull(thumbHashAspect("not base64!"))
    }
}
