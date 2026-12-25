package app.fresence.ui.feedback

import app.fresence.uikit.now
import coil3.PlatformContext
import coil3.asImage
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import org.jetbrains.skia.Bitmap
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class ImageFailuresTest {
    private var now = Instant.fromEpochSeconds(1790500000)
    private val reported = mutableListOf<Pair<String, Map<String, Any?>>>()
    private val causes = mutableListOf<Throwable?>()
    private val listener = ImageFailureListener({ now }) { event, fields, cause ->
        reported += event to fields.toMap()
        causes += cause
    }

    private fun request(url: String) = ImageRequest.Builder(PlatformContext.INSTANCE).data(url).build()

    private fun fail(url: String, error: Throwable = IOException("reset")) {
        val request = request(url)
        listener.onError(request, ErrorResult(null, request, error))
    }

    private fun load(url: String) {
        val request = request(url)
        listener.onSuccess(request, SuccessResult(Bitmap().apply { allocN32Pixels(1, 1) }.asImage(), request))
    }

    private fun failRepeatedly(url: String, times: Int = IMAGE_HOST_FAILURES) = repeat(times) {
        fail(url)
        now += 20.seconds
    }

    @Test
    fun localFileThatCannotBeDecodedIsReportedOnceByName() {
        val path = "/data/user/0/app.fresence/files/photos/Xk3_9-aB.cached.webp"
        val error = IllegalStateException("bad data")
        repeat(3) {
            val request = request(path)
            listener.onError(request, ErrorResult(null, request, error))
        }

        val (event, fields) = reported.single()
        assertEquals(LOCAL_IMAGE_FAILED_EVENT, event)
        assertEquals("Xk3_9-aB.cached.webp", fields["file"])
        assertEquals(listOf<Throwable?>(error), causes)
    }

    @Test
    fun aBackgroundUrlTypedKeyByKeyIsNotReportedAsALocalFile() {
        "https://media.example.com/a.gif".indices.forEach { fail("https://media.example.com/a.gif".take(it + 1), IllegalStateException("bad data")) }
        fail("media.example.com/a.gif", IllegalStateException("bad data"))

        assertEquals(emptyList(), reported)
    }

    @Test
    fun hostThatKeepsFailingIsReportedOnceWithoutThePath() {
        failRepeatedly("https://media.example.com/gifs/secret-name.gif?token=abc", times = IMAGE_HOST_FAILURES + 3)

        assertEquals(1, reported.size)
        val (event, fields) = reported.single()
        assertEquals(IMAGE_HOST_FAILING_EVENT, event)
        assertEquals("media.example.com", fields["host"])
        assertEquals(IMAGE_HOST_FAILURES, fields["failures"])
        assertEquals("reset", (causes.single() as IOException).message)
        assertTrue(fields.values.none { it.toString().contains("secret-name") || it.toString().contains("token") })
    }

    @Test
    fun failuresInAFlashAreNotAFailingHost() {
        repeat(IMAGE_HOST_FAILURES * 2) { fail("https://media.example.com/a.gif") }

        assertEquals(emptyList(), reported)
    }

    @Test
    fun aLoadFromTheHostEndsTheStreak() {
        failRepeatedly("https://media.example.com/a.gif", IMAGE_HOST_FAILURES - 1)
        load("https://media.example.com/b.gif")
        failRepeatedly("https://media.example.com/a.gif", IMAGE_HOST_FAILURES - 1)

        assertEquals(emptyList(), reported)
    }

    @Test
    fun hostsAreCountedApart() {
        repeat(IMAGE_HOST_FAILURES) {
            fail("https://a.example.com/x.gif")
            fail("https://b.example.com/x.gif")
            now += 20.seconds
        }
        load("https://a.example.com/y.gif")

        assertEquals(listOf("a.example.com", "b.example.com"), reported.map { it.second["host"] })
    }

    @Test
    fun staleFailuresDoNotJoinANewStreak() {
        failRepeatedly("https://media.example.com/a.gif", IMAGE_HOST_FAILURES - 1)
        now += 31.minutes
        failRepeatedly("https://media.example.com/a.gif", IMAGE_HOST_FAILURES - 1)

        assertEquals(emptyList(), reported)
    }

    @Test
    fun nonNetworkErrorsFromAHostAreIgnored() {
        repeat(IMAGE_HOST_FAILURES) {
            fail("https://media.example.com/a.gif", IllegalStateException("decoder"))
            now += 20.seconds
        }

        assertEquals(emptyList(), reported)
    }
}
