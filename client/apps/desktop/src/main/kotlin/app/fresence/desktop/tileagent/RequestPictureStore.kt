package app.fresence.desktop.tileagent

import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.PhotoEncoder
import app.fresence.client.runtime.PhotoEncoding
import app.fresence.client.tiles.Asking
import app.fresence.client.tiles.RequestIds
import app.fresence.desktop.SkiaPhotoEncoder
import app.fresence.desktop.scaledTo
import app.fresence.model.scene.PictureRead
import app.fresence.model.scene.PictureRefusal
import app.fresence.model.scene.REQUEST_PICTURES_MAX
import app.fresence.model.scene.REQUEST_PICTURE_MAX_BYTES
import app.fresence.model.scene.RequestPicture
import app.fresence.model.scene.RequestPictures
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.EncodedOrigin
import org.jetbrains.skiko.toImage
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.math.max
import kotlin.time.Instant

internal const val PICTURE_MAX_BYTES = REQUEST_PICTURE_MAX_BYTES
internal const val PICTURE_MAX_SIDE = 1600
internal const val PICTURE_MIME = "image/webp"
internal const val PICTURE_QUALITY = 85
private const val WHOLE_READ_MAX_PIXELS = 50_000_000L
private const val PICTURE_MAX_PIXELS = 250_000_000L

private val REQUEST_ID = Regex("[A-Za-z0-9_-]+")
private const val KEPT = "kept"
private const val STAGED = ".new"

private class PictureShape(val width: Int, val height: Int, val origin: EncodedOrigin) {
    val pixels get() = width.toLong() * height

    companion object {
        fun of(bytes: ByteArray): PictureShape? = try {
            Codec.makeFromData(Data.makeFromBytes(bytes)).use { PictureShape(it.width, it.height, it.encodedOrigin) }
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

/** Takes every n-th pixel while it reads, so the full size is never in memory. Null for a format that cannot be read so. */
private fun encodeReadInSteps(bytes: ByteArray, shape: PictureShape): ByteArray? {
    val step = max(1, max(shape.width, shape.height) / (2 * PICTURE_MAX_SIDE))
    val input = MemoryCacheImageInputStream(bytes.inputStream())
    val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
    val pixels = try {
        reader.input = input
        reader.read(0, reader.defaultReadParam.apply { setSourceSubsampling(step, step, 0, 0) })
    } catch (_: IOException) {
        return null
    } finally {
        reader.dispose()
    }
    return pixels.toImage().use { image ->
        image.scaledTo(PICTURE_MAX_SIDE, shape.origin).use { surface ->
            surface.makeImageSnapshot().use { it.encodeToData(EncodedImageFormat.WEBP, PICTURE_QUALITY)?.use { data -> data.bytes } }
        }
    }
}

/** A folder of pictures for each request id. It follows the account: what is gone from there is gone from here. */
internal class RequestPictureStore(
    private val directory: Path,
    private val io: CoroutineDispatcher,
    private val log: Logger,
    private val requests: () -> RequestIds?,
    private val photos: PhotoEncoder = SkiaPhotoEncoder,
) : RequestPictures {
    private val mutex = Mutex()
    private var seen: Set<String> = emptySet()
    private var asked: Map<String, Asking> = emptyMap()
    private val stood = mutableSetOf<Pair<String, Instant>>()
    private var swept = false

    override suspend fun read(bytes: ByteArray, held: Int): PictureRead = withContext(io) {
        when {
            held >= REQUEST_PICTURES_MAX -> PictureRead.Refused(PictureRefusal.TOO_MANY)
            bytes.size > PICTURE_MAX_BYTES -> PictureRead.Refused(PictureRefusal.TOO_LARGE)
            else -> scaledDown(bytes)
        }
    }

    private fun scaledDown(bytes: ByteArray): PictureRead {
        val shape = PictureShape.of(bytes) ?: return PictureRead.Refused(PictureRefusal.NOT_A_PICTURE)
        val webp = when {
            shape.pixels <= WHOLE_READ_MAX_PIXELS -> photos.encode(bytes, PICTURE_MAX_SIDE, PICTURE_QUALITY, PhotoEncoding.WEBP)
            shape.pixels <= PICTURE_MAX_PIXELS -> encodeReadInSteps(bytes, shape) ?: return PictureRead.Refused(PictureRefusal.TOO_LARGE)
            else -> return PictureRead.Refused(PictureRefusal.TOO_LARGE)
        }
        return webp?.let { PictureRead.Taken(RequestPicture(it)) } ?: PictureRead.Refused(PictureRefusal.NOT_A_PICTURE)
    }

    override suspend fun keep(request: String, at: Instant, pictures: List<RequestPicture>): Boolean {
        require(pictures.size <= REQUEST_PICTURES_MAX)
        if (pictures.isEmpty()) return true
        return locked(false) {
            val folder = folder(request) ?: return@locked false
            val now = requests()?.also(::arrange)
            val spared = listOfNotNull(folder.resolve(KEPT), requested(request, now))
            if (folder.isDirectory()) folder.listDirectoryEntries().filterNot { it in spared }.forEach(::delete)
            write(pictures, folder.resolve(named(at)))
            true
        }
    }

    override suspend fun forget(request: String) = locked(Unit) { folder(request)?.let(::delete) ?: Unit }

    override suspend fun of(request: String): List<RequestPicture> = settled { now ->
        pictures(requested(request, now)).ifEmpty { pictures(folder(request)?.resolve(KEPT)) }
    }

    override suspend fun attached(request: String): List<RequestPicture> = settled { now -> pictures(requested(request, now)) }

    suspend fun follow(changes: Flow<*>) = changes.collect { settle() }

    suspend fun settle() = locked(Unit) { requests()?.let(::arrange) ?: Unit }

    private suspend fun settled(read: (RequestIds?) -> List<RequestPicture>) = locked(emptyList()) {
        val now = requests()
        now?.let(::arrange)
        read(now)
    }

    // Only what was seen and is gone is deleted: the account reads as empty until it is loaded.
    private fun arrange(now: RequestIds) {
        delete(directory.resolve(STAGED))
        now.moved.forEach { (from, to) -> now.asked[to]?.let { move(askedFolder(from, it.madeAt), askedFolder(to, it.madeAt)) } }
        now.asked.forEach { (id, asking) -> if (asking.answered) move(askedFolder(id, asking.madeAt), folder(id)?.resolve(KEPT)) else takeAlong(id, asking) }
        asked = now.asked
        val first = now.loaded && !swept && directory.isDirectory()
        val gone = if (first) directory.listDirectoryEntries().map { it.name } - now.live else seen - now.live
        gone.forEach { id -> folder(id)?.let(::delete) }
        if (now.loaded) swept = true
        seen = now.live
    }

    private fun takeAlong(id: String, asking: Asking) {
        if (!stood.add(id to asking.madeAt)) return
        val before = asked[id]?.takeUnless { it.answered } ?: return
        val target = askedFolder(id, asking.madeAt)?.takeUnless { it.exists() } ?: return
        val carried = pictures(askedFolder(id, before.madeAt)).ifEmpty { return }
        write(carried, target)
    }

    private fun requested(request: String, now: RequestIds?): Path? = now?.asked?.get(request)?.let { askedFolder(request, it.madeAt) }

    private fun askedFolder(request: String, at: Instant): Path? = folder(request)?.resolve(named(at))

    private fun named(at: Instant) = at.toEpochMilliseconds().toString()

    private fun pictures(folder: Path?): List<RequestPicture> = folder?.takeIf { it.isDirectory() }
        ?.listDirectoryEntries("*.webp")?.sortedBy { it.name }?.map { RequestPicture(it.readBytes()) }.orEmpty()

    private fun write(pictures: List<RequestPicture>, target: Path) {
        val staged = directory.resolve(STAGED)
        delete(staged)
        Files.createDirectories(staged)
        pictures.forEachIndexed { index, picture -> staged.resolve("$index.webp").writeBytes(picture.bytes) }
        move(staged, target)
    }

    private fun move(source: Path?, target: Path?) {
        if (source == null || target == null || source == target || !source.exists()) return
        delete(target)
        Files.createDirectories(target.parent)
        Files.move(source, target, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun folder(request: String): Path? = request.takeIf { REQUEST_ID.matches(it) }?.let(directory::resolve)

    private fun delete(path: Path) {
        if (!path.exists()) return
        if (path.isDirectory()) path.listDirectoryEntries().forEach(::delete)
        Files.delete(path)
    }

    private suspend fun <T> locked(otherwise: T, block: () -> T): T = mutex.withLock {
        withContext(io) {
            try {
                block()
            } catch (e: IOException) {
                log.warn("request_pictures_failed", cause = IOException(e.javaClass.simpleName))
                otherwise
            }
        }
    }
}
