package app.fresence.client.media

import app.fresence.model.PhotoFormat
import app.fresence.model.avatarOf
import app.fresence.model.photoFormat
import fresence.content.v1.PhotoMime
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PhotoFormatTest {
    private fun fixture(name: String): ByteArray = checkNotNull(javaClass.getResource("/photos/$name")) { "no fixture $name" }.readBytes()

    private fun PhotoFormat.described() = Triple(mime, width, height)

    private fun box(type: String, payload: ByteArray): ByteArray = java.nio.ByteBuffer.allocate(payload.size + 8)
        .putInt(payload.size + 8).put(type.encodeToByteArray()).put(payload).array()

    private fun avif(vararg sizes: Pair<Int, Int>, transforms: ByteArray = ByteArray(0)): ByteArray {
        val ispe = sizes.map { (width, height) -> box("ispe", java.nio.ByteBuffer.allocate(12).putInt(0).putInt(width).putInt(height).array()) }
        val properties = box("iprp", box("ipco", ispe.reduce(ByteArray::plus) + transforms))
        return box("ftyp", "avif".encodeToByteArray() + ByteArray(4)) + box("meta", ByteArray(4) + properties) + box("mdat", byteArrayOf(1))
    }

    @Test
    fun anAvifGivesItsTypeAndSize() {
        val bytes = fixture("halves.avif")
        assertEquals(Triple(PhotoMime.PHOTO_MIME_AVIF, 1100, 700), photoFormat(bytes)?.described())
        "mif1".encodeToByteArray().copyInto(bytes, 8)
        assertEquals(Triple(PhotoMime.PHOTO_MIME_AVIF, 1100, 700), photoFormat(bytes)?.described())
    }

    @Test
    fun aTiledPanoramaGivesTheCanvasSizeRatherThanATile() {
        val bytes = avif(512 to 512, 2048 to 64)
        assertEquals(Triple(PhotoMime.PHOTO_MIME_AVIF, 2048, 64), photoFormat(bytes)?.described())
    }

    private fun irot(angle: Int) = box("irot", byteArrayOf(angle.toByte()))

    private fun clap(width: Int, height: Int) = box(
        "clap",
        java.nio.ByteBuffer.allocate(32).putInt(width).putInt(1).putInt(height).putInt(1).putInt(0).putInt(1).putInt(0).putInt(1).array(),
    )

    @Test
    fun anAvifTurnedAQuarterGivesTheUprightSize() {
        assertEquals(Triple(PhotoMime.PHOTO_MIME_AVIF, 700, 1100), photoFormat(avif(1100 to 700, transforms = irot(1)))?.described())
        assertEquals(Triple(PhotoMime.PHOTO_MIME_AVIF, 1100, 700), photoFormat(avif(1100 to 700, transforms = irot(2)))?.described())
        assertEquals(Triple(PhotoMime.PHOTO_MIME_AVIF, 700, 1100), photoFormat(avif(1100 to 700, transforms = irot(3)))?.described())
    }

    @Test
    fun anAvifWithACleanApertureGivesTheCroppedSize() {
        assertEquals(Triple(PhotoMime.PHOTO_MIME_AVIF, 1000, 600), photoFormat(avif(1100 to 700, transforms = clap(1000, 600)))?.described())
    }

    @Test
    fun anAvifCroppedThenTurnedGivesTheCroppedUprightSize() {
        val bytes = avif(1100 to 700, transforms = clap(1000, 600) + irot(1))
        assertEquals(Triple(PhotoMime.PHOTO_MIME_AVIF, 600, 1000), photoFormat(bytes)?.described())
    }

    @Test
    fun anAvifWithACleanApertureLargerThanItsImageKeepsTheImageSize() {
        assertEquals(Triple(PhotoMime.PHOTO_MIME_AVIF, 1100, 700), photoFormat(avif(1100 to 700, transforms = clap(2000, 600)))?.described())
    }

    private fun ispe(width: Int, height: Int) = box("ispe", java.nio.ByteBuffer.allocate(12).putInt(0).putInt(width).putInt(height).array())

    private fun fullBox(type: String, version: Int, flags: Int, payload: ByteArray) = box(type, byteArrayOf(version.toByte(), 0, 0, flags.toByte()) + payload)

    private fun avifOfItems(
        primary: Int,
        properties: List<ByteArray>,
        associations: List<Pair<Int, List<Int>>>,
        version: Int = 0,
        wideIndexes: Boolean = false,
    ): ByteArray {
        fun join(parts: List<ByteArray>) = parts.fold(ByteArray(0), ByteArray::plus)
        fun id(value: Int) =
            if (version == 0) java.nio.ByteBuffer.allocate(2).putShort(value.toShort()).array() else java.nio.ByteBuffer.allocate(4).putInt(value).array()
        val essential = if (wideIndexes) 0x8000 else 0x80
        fun index(value: Int) =
            if (wideIndexes) byteArrayOf(((value or essential) shr 8).toByte(), value.toByte()) else byteArrayOf((value or essential).toByte())
        val entries = associations.map { (item, indexes) -> id(item) + byteArrayOf(indexes.size.toByte()) + join(indexes.map(::index)) }
        val ipma = fullBox("ipma", version, if (wideIndexes) 1 else 0, java.nio.ByteBuffer.allocate(4).putInt(entries.size).array() + join(entries))
        val pitm = fullBox("pitm", version, 0, id(primary))
        val iprp = box("iprp", box("ipco", join(properties)) + ipma)
        return box("ftyp", "avif".encodeToByteArray() + ByteArray(4)) + box("meta", ByteArray(4) + pitm + iprp) + box("mdat", byteArrayOf(1))
    }

    @Test
    fun anAvifWhoseThumbnailCarriesAnIrotKeepsThePrimaryItemsSize() {
        for (version in 0..1) {
            for (wide in listOf(false, true)) {
                val bytes = avifOfItems(1, listOf(ispe(1100, 700), ispe(160, 100), irot(1)), listOf(2 to listOf(2, 3), 1 to listOf(1)), version, wide)
                assertEquals(Triple(PhotoMime.PHOTO_MIME_AVIF, 1100, 700), photoFormat(bytes)?.described(), "version $version wide $wide")
            }
        }
    }

    @Test
    fun anAvifWhoseThumbnailCarriesAClapKeepsThePrimaryItemsSize() {
        val bytes = avifOfItems(1, listOf(ispe(1100, 700), ispe(160, 100), clap(100, 60)), listOf(2 to listOf(2, 3), 1 to listOf(1)))
        assertEquals(Triple(PhotoMime.PHOTO_MIME_AVIF, 1100, 700), photoFormat(bytes)?.described())
    }

    @Test
    fun anAvifTurnedOnlyOnItsPrimaryItemGivesTheUprightSize() {
        for (version in 0..1) {
            for (wide in listOf(false, true)) {
                val bytes = avifOfItems(2, listOf(ispe(1100, 700), ispe(160, 100), irot(1)), listOf(1 to listOf(1), 2 to listOf(1, 3)), version, wide)
                assertEquals(Triple(PhotoMime.PHOTO_MIME_AVIF, 700, 1100), photoFormat(bytes)?.described(), "version $version wide $wide")
            }
        }
    }

    @Test
    fun anAvifAvatarIsRefused() {
        val bytes = avif(128 to 128)
        assertEquals(Triple(PhotoMime.PHOTO_MIME_AVIF, 128, 128), photoFormat(bytes)?.described())
        assertNull(avatarOf(bytes.toByteString()))
    }

    @Test
    fun anAvifWithFewerThanABoxHeaderOfTrailingBytesIsStillReadable() {
        for (padding in 1 until 8) {
            val bytes = fixture("halves.avif") + ByteArray(padding)
            assertEquals(Triple(PhotoMime.PHOTO_MIME_AVIF, 1100, 700), photoFormat(bytes)?.described(), "padding $padding")
        }
    }

    @Test
    fun aTruncatedAvifIsUnreadable() {
        val bytes = fixture("halves.avif")
        for (length in bytes.indices) assertNull(photoFormat(bytes.copyOf(length)), "length $length")
    }

    @Test
    fun lossyWebpGivesItsSize() {
        assertEquals(Triple(PhotoMime.PHOTO_MIME_WEBP, 30, 20), photoFormat(fixture("vp8.webp"))?.described())
    }

    @Test
    fun losslessWebpGivesItsSize() {
        assertEquals(Triple(PhotoMime.PHOTO_MIME_WEBP, 5, 7), photoFormat(fixture("vp8l.webp"))?.described())
    }

    @Test
    fun extendedWebpGivesItsCanvasSize() {
        assertEquals(Triple(PhotoMime.PHOTO_MIME_WEBP, 9, 4), photoFormat(fixture("vp8x.webp"))?.described())
    }

    @Test
    fun truncatedOrForeignBytesGiveNothing() {
        assertNull(photoFormat(fixture("vp8.webp").copyOf(20)))
        assertNull(photoFormat("RIFF....WAVEfmt not a picture at all".encodeToByteArray()))
    }
}
