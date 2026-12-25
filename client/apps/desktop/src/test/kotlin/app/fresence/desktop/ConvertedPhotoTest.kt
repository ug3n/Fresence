package app.fresence.desktop

import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConvertedPhotoTest {
    @Test
    fun assemblesTheTilesOfAHeicInsteadOfItsThumbnail() {
        val sent = sent(fixture("tiled.heic"))
        assertEquals(1100 to 700, sent.width to sent.height)
        assertTrue(sent.isRed(sent.width / 4, sent.height / 2) && sent.isBlue(sent.width * 3 / 4, sent.height / 2))
    }

    @Test
    fun turnsAHeicTheWayItAsksToBeShown() {
        val sent = sent(fixture("turned.heic"))
        assertEquals(700 to 1100, sent.width to sent.height)
        assertTrue(sent.isRed(sent.width / 2, sent.height / 4) && sent.isBlue(sent.width / 2, sent.height * 3 / 4))
    }

    @Test
    fun convertsAnAvif() {
        val sent = sent(fixture("halves.avif"))
        assertEquals(1100 to 700, sent.width to sent.height)
        assertTrue(sent.isRed(sent.width / 4, sent.height / 2))
    }

    @Test
    fun convertsTiffAndBmp() {
        listOf("tiff", "bmp").forEach { format ->
            val photo = Files.createTempFile(tempDir("converted-photo"), "fresence-photo-", ".$format").toFile().apply { ImageIO.write(halves(), format, this) }
            val sent = sent(photo)
            assertEquals(110 to 70, sent.width to sent.height)
            assertTrue(sent.isRed(20, 35) && sent.isBlue(90, 35), format)
        }
    }

    @Test
    fun leavesOtherFilesAlone() {
        assertNull(convertedPhoto(Files.createTempFile(tempDir("converted-photo"), "fresence-photo-", ".txt").toFile()))
    }

    private fun sent(photo: File): BufferedImage {
        val converted = convertedPhoto(photo)!!
        assertEquals("jpg", converted.extension)
        return ImageIO.read(converted)
    }

    private fun fixture(name: String): File = Files.createTempFile(tempDir("converted-photo"), "fresence-photo-", ".${File(name).extension}").toFile().apply {
        writeBytes(ConvertedPhotoTest::class.java.getResourceAsStream("/photos/$name")!!.use { it.readBytes() })
    }

    private fun halves() = BufferedImage(110, 70, BufferedImage.TYPE_INT_RGB).apply {
        createGraphics().apply {
            color = Color.RED
            fillRect(0, 0, 55, 70)
            color = Color.BLUE
            fillRect(55, 0, 55, 70)
            dispose()
        }
    }

    private fun BufferedImage.isRed(x: Int, y: Int) = Color(getRGB(x, y)).run { red > 200 && blue < 60 }

    private fun BufferedImage.isBlue(x: Int, y: Int) = Color(getRGB(x, y)).run { blue > 200 && red < 60 }
}
