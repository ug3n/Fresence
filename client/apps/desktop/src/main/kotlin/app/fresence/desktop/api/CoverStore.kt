package app.fresence.desktop.api

import app.fresence.client.runtime.Logger
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okio.ByteString.Companion.encodeUtf8
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val COVER_SIDE = 512
private const val KEPT_COVERS = 64
internal val RETRY_AFTER = 1.minutes

// A scene player outside the app reads a cover from a file. `dir` is in the runtime directory, which is memory.
internal class CoverStore(private val dir: () -> Path?, private val scope: CoroutineScope, private val log: Logger) {
    private val loading = ConcurrentHashMap<String, TimeMark>()

    @Volatile private var clears = 0

    /** Null until the cover of `url` is on disk; a call that finds none starts loading it. */
    fun path(url: String): String? {
        val file = dir()?.resolve(url.encodeUtf8().sha256().hex() + ".png") ?: return null
        if (Files.exists(file)) return file.toString()
        var start = false
        loading.compute(url) { _, since ->
            if (since != null && since.elapsedNow() < RETRY_AFTER) since else TimeSource.Monotonic.markNow().also { start = true }
        }
        if (start) {
            val clearsBefore = clears
            scope.launch(Dispatchers.IO) { load(url, file, clearsBefore) }
        }
        return null
    }

    @Synchronized
    fun clear() {
        clears++
        loading.clear()
        val covers = dir()?.takeIf(Files::isDirectory) ?: return
        try {
            Files.newDirectoryStream(covers).use { files -> files.forEach(Files::deleteIfExists) }
        } catch (e: IOException) {
            log.warn("local_api_covers_left", cause = e)
        }
    }

    // A failed url stays in `loading`, so the state built every second does not ask for it again at once.
    private suspend fun load(url: String, file: Path, clearsBefore: Int) {
        try {
            val context = PlatformContext.INSTANCE
            val request = ImageRequest.Builder(context).data(url).size(COVER_SIDE).precision(Precision.INEXACT).build()
            val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return failed()
            val png = Image.makeFromBitmap(result.image.toBitmap()).use { it.encodeToData(EncodedImageFormat.PNG) } ?: return failed()
            write(file, png.bytes, clearsBefore)
            loading.remove(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            failed(e)
        }
    }

    @Synchronized
    private fun write(file: Path, bytes: ByteArray, clearsBefore: Int) {
        if (clears != clearsBefore) return
        Files.createDirectories(file.parent)
        val part = Files.createTempFile(file.parent, "cover", ".part")
        Files.write(part, bytes)
        Files.move(part, file, ATOMIC_MOVE)
        Files.newDirectoryStream(file.parent, "*.png").use { covers ->
            covers.sortedByDescending { Files.getLastModifiedTime(it) }.drop(KEPT_COVERS).forEach(Files::deleteIfExists)
        }
    }

    private fun failed(cause: IOException? = null) = log.warn("local_api_cover_failed", cause = cause)
}
