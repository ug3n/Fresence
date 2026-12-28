package app.fresence.desktop.tileagent

import app.fresence.client.tiles.RequestIds
import app.fresence.desktop.api.SilentLog
import app.fresence.model.scene.PictureRead
import app.fresence.model.scene.PictureRefusal
import app.fresence.model.scene.RequestPicture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RequestPictureStoreTest {
    private val directory = Files.createTempDirectory("fresence-pictures")
    private var ids: RequestIds? = RequestIds(setOf("t1"), loaded = true)

    private fun store() = RequestPictureStore(directory, Dispatchers.IO, SilentLog, { ids })

    private fun generated(width: Int, height: Int, format: String = "png"): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            fillOval(0, 0, width, height)
            dispose()
        }
        return ByteArrayOutputStream().also { ImageIO.write(image, format, it) }.toByteArray()
    }

    private suspend fun RequestPictureStore.picture(bytes: ByteArray = generated(20, 10)): RequestPicture = assertIs<PictureRead.Taken>(read(bytes, 0)).picture

    @Test
    fun aPictureIsScaledDownAndLosesItsMetadata() = runBlocking<Unit> {
        val jpeg = generated(3200, 800, "jpg")
        val note = "Exif\u0000\u0000where-it-was-taken".encodeToByteArray()
        val tagged = jpeg.copyOfRange(0, 2) + byteArrayOf(-1, -31, 0, (note.size + 2).toByte()) + note + jpeg.copyOfRange(2, jpeg.size)

        val taken = store().picture(tagged)

        assertFalse("where-it-was-taken" in taken.bytes.decodeToString())
        val image = Image.makeFromEncoded(taken.bytes)
        assertEquals(1600 to 400, image.width to image.height)
    }

    @Test
    fun theFourthABrokenAndAnOversizedPictureAreRefused() = runBlocking<Unit> {
        val store = store()

        assertEquals(PictureRead.Refused(PictureRefusal.TOO_MANY), store.read(generated(4, 4), 3))
        assertEquals(PictureRead.Refused(PictureRefusal.NOT_A_PICTURE), store.read("not a picture".encodeToByteArray(), 0))
        assertEquals(PictureRead.Refused(PictureRefusal.TOO_LARGE), store.read(ByteArray(PICTURE_MAX_BYTES + 1), 0))
    }

    @Test
    fun picturesSurviveARestartAndARequestWithoutNewOnes() = runBlocking<Unit> {
        val picture = store().picture()
        store().keep("t1", listOf(picture))

        val again = store()
        again.keep("t1", emptyList())

        assertContentEquals(picture.bytes, again.of("t1").single().bytes)
    }

    @Test
    fun picturesGoWithTheirRequestAndNotBeforeTheAccountIsRead() = runBlocking<Unit> {
        val store = store()
        store.keep("t1", listOf(store.picture()))

        ids = RequestIds(emptySet())
        assertEquals(1, store().of("t1").size)
        ids = RequestIds(setOf("t1"), loaded = true)
        store.settle()
        ids = RequestIds(emptySet(), loaded = true)

        assertTrue(store.of("t1").isEmpty())
    }

    @Test
    fun aRequestRemovedWhileTheAppWasOffIsSwept() = runBlocking<Unit> {
        val store = store()
        store.keep("gone", listOf(store.picture()))

        assertTrue(store().of("gone").isEmpty())
    }

    @Test
    fun aChangeOfACardTakesItsPicturesToTheCard() = runBlocking<Unit> {
        val store = store()
        store.keep("asked", listOf(store.picture()))

        ids = RequestIds(setOf("c1"), moved = mapOf("asked" to "c1"), loaded = true)

        assertEquals(1, store.of("c1").size)
    }
}
