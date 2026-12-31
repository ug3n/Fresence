package app.fresence.card.scene

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.media.RecentCache
import app.fresence.uikit.attempt
import coil3.disk.DiskCache
import fresence.content.v1.Outline
import fresence.content.v1.SceneCanvas
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

private const val KEPT_BYTES = 32 * 1024 * 1024
private const val BYTES_PER_PIXEL = 4

internal expect fun ImageBitmap.png(): ByteArray

/** One canvas at one size under one theme. [build] is the app's version and the system's: another build may draw it differently. */
class CanvasKey(
    internal val canvas: SceneCanvas,
    internal val outlines: List<Outline>,
    internal val colors: ColorScheme,
    internal val scale: Float,
    build: String,
    internal val sizeRibbons: Float = 0f,
) {
    internal val width = max(1, ceil(canvas.w * scale).toInt())
    internal val height = max(1, ceil(canvas.h * scale).toInt())
    internal val id: String = Buffer().apply {
        fun part(bytes: ByteString) {
            writeInt(bytes.size)
            write(bytes)
        }
        writeUtf8(build)
        writeUtf8(colors.toString())
        writeInt(scale.toRawBits())
        writeInt(ribbonStepFor(sizeRibbons).toRawBits())
        part(canvas.encodeByteString())
        outlines.forEach { part(it.encodeByteString()) }
    }.sha256().hex()
}

/** Replays a canvas once: the picture is kept in memory up to [limit] bytes, the one asked for longest ago leaving first, and on [disk]. */
class CanvasPictures(private val replayer: CanvasReplayer, private val disk: DiskCache?, private val limit: Int = KEPT_BYTES) {
    private val kept = RecentCache<String, ImageBitmap>(limit) { it.width * it.height * BYTES_PER_PIXEL }

    /** Past this scale the canvases drawn together, each beside the picture it fades from, do not fit and would push each other out. */
    fun largestScale(canvases: Collection<SceneCanvas>): Float = sqrt(limit / (2f * BYTES_PER_PIXEL * canvases.sumOf { (it.w + 1.0) * (it.h + 1.0) }.toFloat()))

    /** The picture in memory, for a first frame that must not wait. */
    fun kept(key: CanvasKey): CanvasPicture.Drawn? = kept[key.id]?.let { CanvasPicture.Drawn(it) }

    suspend fun picture(key: CanvasKey): CanvasPicture = brought(key) { it }

    /** As [picture], and hands none out: one on its way back to a busy thread is held past the limit. Null once it is kept. */
    suspend fun refusal(key: CanvasKey): CanvasPicture.Refused? = brought(key) { it as? CanvasPicture.Refused ?: Unit } as? CanvasPicture.Refused

    /** [told] runs before the dispatcher is left, so only what it returns travels back. */
    private suspend fun <T : Any> brought(key: CanvasKey, told: (CanvasPicture) -> T): T = kept(key)?.let(told)
        ?: withContext(CanvasDispatchers.disk) { stored(key)?.let(told) }
        ?: withContext(CanvasDispatchers.replay) { told(kept(key) ?: replayed(key)) }

    private suspend fun replayed(key: CanvasKey): CanvasPicture {
        val picture = replayer.picture(key.canvas, key.outlines, key.colors, key.scale, key.sizeRibbons)
        if (picture is CanvasPicture.Drawn) {
            keep(key, picture.image)
            store(key, picture.image)
        }
        return picture
    }

    private fun keep(key: CanvasKey, image: ImageBitmap): CanvasPicture.Drawn {
        kept[key.id] = image
        return CanvasPicture.Drawn(image)
    }

    private suspend fun stored(key: CanvasKey): CanvasPicture.Drawn? = attempt {
        disk?.openSnapshot(key.id)?.use { snapshot ->
            val digest = disk.fileSystem.read(snapshot.metadata) { readByteString() }
            val bytes = disk.fileSystem.read(snapshot.data) { readByteArray() }
            if (bytes.toByteString().sha256() != digest) return@use null
            bytes.decodeToImageBitmap().takeIf { it.width == key.width && it.height == key.height }
        }
    }.getOrNull()?.let { keep(key, it) }

    private suspend fun store(key: CanvasKey, image: ImageBitmap) {
        attempt {
            disk?.openEditor(key.id)?.let { editor ->
                attempt {
                    val bytes = image.png()
                    disk.fileSystem.write(editor.metadata) { write(bytes.toByteString().sha256()) }
                    disk.fileSystem.write(editor.data) { write(bytes) }
                }.fold({ editor.commit() }, { editor.abort() })
            }
        }
    }
}
