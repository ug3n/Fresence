package app.fresence.desktop.tileagent

import app.fresence.client.tiles.Asking
import app.fresence.client.tiles.RequestIds
import app.fresence.desktop.api.SilentLog
import app.fresence.model.scene.PictureRead
import app.fresence.model.scene.PictureRefusal
import app.fresence.model.scene.RequestPicture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

class RequestPictureStoreTest {
    private val directory = Files.createTempDirectory("fresence-pictures")
    private var ids: RequestIds? = asked(1)

    private fun at(second: Long) = Instant.fromEpochSeconds(second)

    private fun asked(second: Long, answered: Boolean = false) = RequestIds(setOf("t1"), loaded = true, asked = mapOf("t1" to Asking(at(second), answered)))

    private fun store() = RequestPictureStore(directory, Dispatchers.IO, SilentLog, { ids })

    private fun generated(width: Int, height: Int, format: String = "png", type: Int = BufferedImage.TYPE_INT_RGB): ByteArray {
        val image = BufferedImage(width, height, type)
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
    fun aPhotoOfFiftyMegapixelsIsScaledDownAndStandsUpright() = runBlocking<Unit> {
        val jpeg = generated(8160, 6144, "jpg", BufferedImage.TYPE_BYTE_GRAY)
        val turned = "Exif\u0000\u0000MM\u0000*".encodeToByteArray() +
            byteArrayOf(0, 0, 0, 8, 0, 1, 1, 0x12, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0, 0, 0, 0, 0)
        val tagged = jpeg.copyOfRange(0, 2) + byteArrayOf(-1, -31, 0, (turned.size + 2).toByte()) + turned + jpeg.copyOfRange(2, jpeg.size)

        val image = Image.makeFromEncoded(store().picture(tagged).bytes)

        assertEquals(1600, image.height)
        assertTrue(image.width in 1200..1210, "${image.width}")
    }

    @Test
    fun aSmallFileThatUnpacksToGigabytesIsRefused() = runBlocking<Unit> {
        val bytes = generated(17_000, 16_000, type = BufferedImage.TYPE_BYTE_BINARY)

        assertTrue(bytes.size < PICTURE_MAX_BYTES)
        assertEquals(PictureRead.Refused(PictureRefusal.TOO_LARGE), store().read(bytes, 0))
    }

    @Test
    fun picturesSurviveARestartAndARequestWithoutNewOnes() = runBlocking<Unit> {
        val picture = store().picture()
        store().keep("t1", at(1), listOf(picture))

        val again = store()
        again.keep("t1", at(2), emptyList())

        assertContentEquals(picture.bytes, again.of("t1").single().bytes)
    }

    @Test
    fun picturesGoWithTheirRequestAndNotBeforeTheAccountIsRead() = runBlocking<Unit> {
        val store = store()
        store.keep("t1", at(1), listOf(store.picture()))
        ids = asked(1, answered = true)
        store.settle()

        ids = RequestIds(emptySet())
        assertEquals(1, store().of("t1").size)
        ids = asked(1, answered = true)
        store.settle()
        ids = RequestIds(emptySet(), loaded = true)

        assertTrue(store.of("t1").isEmpty())
    }

    @Test
    fun aRequestRemovedWhileTheAppWasOffIsSwept() = runBlocking<Unit> {
        val store = store()
        store.keep("gone", at(1), listOf(store.picture()))

        assertTrue(store().of("gone").isEmpty())
        assertFalse(Files.exists(directory.resolve("gone")))
    }

    @Test
    fun aChangeOfACardTakesItsPicturesToTheCard() = runBlocking<Unit> {
        val store = store()
        store.keep("asked", at(1), listOf(store.picture()))

        ids = RequestIds(setOf("c1"), moved = mapOf("asked" to "c1"), loaded = true, asked = mapOf("c1" to Asking(at(1))))

        assertEquals(1, store.of("c1").size)
    }

    @Test
    fun aChangeTakenBackLeavesTheCardsOwnPictures() = runBlocking<Unit> {
        val store = store()
        val own = store.picture()
        val brought = store.picture(generated(10, 20))
        fun card(second: Long, answered: Boolean = false, live: Set<String> = setOf("c1"), moved: Map<String, String> = emptyMap()) =
            RequestIds(live, moved, loaded = true, asked = mapOf("c1" to Asking(at(second), answered)))
        ids = card(1)
        store.keep("c1", at(1), listOf(own))
        ids = card(1, answered = true)
        store.settle()

        ids = card(1, answered = true, live = setOf("c1", "asked"))
        store.keep("asked", at(2), listOf(brought))
        ids = card(2, moved = mapOf("asked" to "c1"))
        assertContentEquals(brought.bytes, store.attached("c1").single().bytes)
        ids = RequestIds(setOf("c1"), loaded = true)

        assertTrue(store.attached("c1").isEmpty())
        assertContentEquals(own.bytes, store.of("c1").single().bytes)
    }

    @Test
    fun aKillInTheMiddleOfKeepingLeavesTheKeptPicturesWhole() = runBlocking<Unit> {
        val store = store()
        val picture = store.picture()
        store.keep("t1", at(1), listOf(picture, picture))
        ids = asked(1, answered = true)
        store.settle()
        val dying = object : AbstractList<RequestPicture>() {
            override val size = 2

            override fun get(index: Int) = if (index == 0) picture else throw Error("killed")
        }

        assertFailsWith<Error> { store.keep("t1", at(2), dying) }

        ids = asked(2)
        assertTrue(store().attached("t1").isEmpty())
        assertEquals(2, store().of("t1").size)
        assertEquals(listOf("t1"), directory.listDirectoryEntries().map { it.name })
        assertEquals(listOf("kept"), directory.resolve("t1").listDirectoryEntries().map { it.name })
    }

    @Test
    fun aRequestFromADeviceWhoseClockIsBehindTakesThePicturesAlong() = runBlocking<Unit> {
        val store = store()
        store.keep("t1", at(5), listOf(store.picture()))
        ids = asked(5)
        store.settle()

        ids = asked(2)

        assertEquals(1, store.attached("t1").size)
    }

    @Test
    fun aWakeUpWithAnOldAccountRemovesNothing() = runBlocking<Unit> {
        val store = store()
        store.keep("t1", at(2), listOf(store.picture()))
        ids = asked(2)
        store.settle()

        store.follow(flowOf(RequestIds(emptySet(), loaded = true)))

        assertEquals(1, store().attached("t1").size)
    }

    @Test
    fun aRefusedCorrectionGivesItsPicturesToNoRequest() = runBlocking<Unit> {
        val store = store()
        ids = asked(1)
        store.settle()
        store.keep("t1", at(2), listOf(store.picture()))
        ids = asked(2)
        store.settle()

        ids = asked(1)

        assertTrue(store.attached("t1").isEmpty())
    }

    @Test
    fun aRefusedCorrectionWithoutPicturesLeavesThoseOfTheRequestBeforeIt() = runBlocking<Unit> {
        val store = store()
        store.keep("t1", at(1), listOf(store.picture()))
        ids = asked(1)
        store.settle()
        ids = asked(2)
        assertEquals(1, store.attached("t1").size)

        ids = asked(1)

        assertEquals(1, store.attached("t1").size)
    }
}
