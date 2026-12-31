package app.fresence.card.scene

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.uikit.attempt
import coil3.disk.DiskCache
import fresence.content.v1.Outline
import fresence.content.v1.SceneCanvas
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

private const val KEPT_BYTES = 32 * 1024 * 1024
private const val BYTES_PER_PIXEL = 4
private const val PICTURES_IN_A_FADE = 2
private const val SCALE_STEPS_IN_A_DOUBLING = 4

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

private val ImageBitmap.bytes get() = width * height * BYTES_PER_PIXEL

private class LiveCanvas(val canvas: SceneCanvas, val held: Set<String>)

/** [images] go from the one asked for longest ago to the last one. */
private class Shelf(val images: Map<String, ImageBitmap>, val live: Map<Any, LiveCanvas>) {
    fun within(limit: Int): Shelf {
        val held = live.values.flatMapTo(mutableSetOf()) { it.held }
        val left = images.toMutableMap()
        var over = images.values.sumOf { it.bytes } - limit
        for ((id, image) in images) {
            if (over <= 0) break
            if (id in held) continue
            left -= id
            over -= image.bytes
        }
        return Shelf(left, live)
    }

    /** The root of sum((w * scale + 1) * (h * scale + 1)) = pixels: a picture's sides are rounded up. */
    fun largestScale(limit: Int): Float {
        if (live.isEmpty()) return Float.POSITIVE_INFINITY
        val pixels = limit.toDouble() / (PICTURES_IN_A_FADE * BYTES_PER_PIXEL) - live.size
        val area = live.values.sumOf { it.canvas.w.toDouble() * it.canvas.h }
        val sides = live.values.sumOf { it.canvas.w.toDouble() + it.canvas.h }
        return steppedDown((sqrt(sides * sides + 4 * area * pixels.coerceAtLeast(0.0)) - sides) / (2 * area))
    }
}

/** In coarse steps, so that a canvas that comes or leaves seldom changes the size of all the others. */
private fun steppedDown(scale: Double): Float = 2.0.pow(floor(log2(scale) * SCALE_STEPS_IN_A_DOUBLING) / SCALE_STEPS_IN_A_DOUBLING).toFloat()

/**
 * Replays a canvas once and keeps the picture in memory and on [disk]. Memory has [limit] bytes: a picture a painter holds stays,
 * the others leave from the one asked for longest ago, and [largestScale] keeps the held ones within the limit.
 */
class CanvasPictures(private val replayer: CanvasReplayer, private val disk: DiskCache?, private val limit: Int = KEPT_BYTES) {
    private val shelf = MutableStateFlow(Shelf(emptyMap(), emptyMap()))
    private val decoding = CanvasDispatchers.disk.limitedParallelism(1)

    internal val bytes: Int get() = shelf.value.images.values.sumOf { it.bytes }

    /** Up to this scale all live canvases fit, each beside the picture it fades from. */
    internal val largestScale: Float get() = shelf.value.largestScale(limit)
    internal val largestScales: Flow<Float> = shelf.map { it.largestScale(limit) }.distinctUntilChanged()

    internal fun join(painter: Any, canvas: SceneCanvas) = shelf.update { now ->
        Shelf(now.images, now.live + (painter to LiveCanvas(canvas, now.live[painter]?.held.orEmpty())))
    }

    internal fun leave(painter: Any) = shelf.update { Shelf(it.images, it.live - painter).within(limit) }

    /** [painter] holds the pictures of [keys] and lets go of every other. */
    internal fun hold(painter: Any, keys: List<CanvasKey>) {
        shelf.update { now ->
            val live = now.live[painter] ?: return
            Shelf(now.images, now.live + (painter to LiveCanvas(live.canvas, keys.mapTo(mutableSetOf()) { it.id }))).within(limit)
        }
    }

    /** The picture in memory, for a first frame that must not wait. */
    fun kept(key: CanvasKey): CanvasPicture.Drawn? = kept(key, painter = null)

    suspend fun picture(key: CanvasKey): CanvasPicture = brought(key, painter = null) { it }

    /** As [picture], held for [painter] too. It hands no image out: one on its way back to a busy thread is counted nowhere. Null once it is held. */
    internal suspend fun refusal(key: CanvasKey, painter: Any): CanvasPicture.Refused? =
        brought(key, painter) { it as? CanvasPicture.Refused ?: Unit } as? CanvasPicture.Refused

    /** [told] runs before the dispatcher is left, so only what it returns travels back. */
    private suspend fun <T : Any> brought(key: CanvasKey, painter: Any?, told: (CanvasPicture) -> T): T = kept(key, painter)?.let(told)
        ?: stored(key, painter, told)
        ?: withContext(CanvasDispatchers.replay) { told(kept(key, painter) ?: replayed(key, painter)) }

    private suspend fun replayed(key: CanvasKey, painter: Any?): CanvasPicture {
        val picture = replayer.picture(key.canvas, key.outlines, key.colors, key.scale, key.sizeRibbons)
        if (picture is CanvasPicture.Drawn) {
            keep(key, picture.image, painter)
            store(key, picture.image)
        }
        return picture
    }

    internal fun kept(key: CanvasKey, painter: Any?): CanvasPicture.Drawn? = shelf.value.images[key.id]?.let { keep(key, it, painter) }

    private fun keep(key: CanvasKey, image: ImageBitmap, painter: Any?): CanvasPicture.Drawn {
        shelf.update { now ->
            val live = painter?.let { now.live[it] }
            val holding = if (live == null) now.live else now.live + (painter to LiveCanvas(live.canvas, live.held + key.id))
            Shelf(now.images - key.id + (key.id to (now.images[key.id] ?: image)), holding).within(limit)
        }
        return CanvasPicture.Drawn(image)
    }

    private suspend fun <T : Any> stored(key: CanvasKey, painter: Any?, told: (CanvasPicture) -> T): T? = withContext(decoding) {
        kept(key, painter)?.let { return@withContext told(it) }
        attempt {
            disk?.openSnapshot(key.id)?.use { snapshot ->
                val digest = disk.fileSystem.read(snapshot.metadata) { readByteString() }
                val bytes = disk.fileSystem.read(snapshot.data) { readByteArray() }
                if (bytes.toByteString().sha256() != digest) return@use null
                bytes.decodeToImageBitmap().takeIf { it.width == key.width && it.height == key.height }
            }
        }.getOrNull()?.let { told(keep(key, it, painter)) }
    }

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
