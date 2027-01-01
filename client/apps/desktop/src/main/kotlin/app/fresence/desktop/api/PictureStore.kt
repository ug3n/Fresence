package app.fresence.desktop.api

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.cellSize
import app.fresence.card.geometry.span
import app.fresence.card.tile.LiveValues
import app.fresence.card.tile.VisibleTile
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.newestPost
import app.fresence.card.tile.postId
import app.fresence.card.tile.shownKind
import app.fresence.client.runtime.Logger
import app.fresence.model.AppModel
import app.fresence.model.MediaId
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.programTile
import app.fresence.protocol.ApiPicture
import app.fresence.uikit.minuteOf
import fresence.content.v1.Element
import fresence.content.v1.TileArt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private val REDRAW_AFTER = 5.seconds
private val PictureCell = cellSize(328.dp)
private const val NAME_HASH_CHARS = 16

internal data class TileLook(
    val view: WidgetView,
    val dimmed: Boolean,
    val size: DpSize,
    val photoFile: String?,
    val clipFile: String?,
    val live: LiveValues,
    val dark: Boolean,
    val canvases: Map<CanvasSlot, TileArt> = emptyMap(),
)

internal class TileDrawing(val png: ByteArray, val width: Int, val height: Int, val readsTime: Boolean, val missing: Boolean = false)

// The tiles as pictures for a program that only shows images. `dir` is in the runtime directory, which is memory.
internal class PictureStore(
    private val dir: () -> Path?,
    private val scope: CoroutineScope,
    private val log: Logger,
    private val dark: () -> Boolean,
    private val draw: suspend (TileLook, Instant) -> TileDrawing = { look, now -> drawTile(look, now) },
    private val time: TimeSource = TimeSource.Monotonic,
) {
    private class Tile(var look: TileLook, var ids: Set<String>, var now: Instant) {
        var picture: ApiPicture? = null
        var drawn: TileLook? = null
        var drawnIds: Set<String> = emptySet()
        var drawnMinute: Instant? = null
        var missing = false
        var started: TimeMark? = null
        var busy = false

        fun due(): Boolean = drawn != look || drawnMinute?.let { it != minuteOf(now) } == true ||
            missing && started?.let { it.elapsedNow() >= RETRY_AFTER } == true

        fun rested(): Boolean = started?.let { it.elapsedNow() >= REDRAW_AFTER } != false
    }

    inner class Pass(private val draws: Boolean, val canvases: Map<CanvasSlot, TileArt>) {
        val named = HashSet<String>()
        val dark by lazy { this@PictureStore.dark() }

        // `ids` are the elements the picture shows, `present` the ones still on the card.
        fun picture(key: String, look: TileLook, ids: Set<String>, present: Set<String>, now: Instant): ApiPicture? {
            named += key
            val tile = tiles[key] ?: if (draws) Tile(look, ids, now).also { tiles[key] = it } else return null
            tile.look = look
            tile.ids = ids
            tile.now = now
            if (!present.containsAll(tile.drawnIds)) withdraw(tile)
            if (draws && !tile.busy && tile.due() && tile.rested()) {
                tile.busy = true
                scope.launch(Dispatchers.IO) { redraw(key, tile) }
            }
            return tile.picture
        }
    }

    private val tiles = HashMap<String, Tile>()
    private val turn = Mutex()

    init {
        clear()
    }

    @Synchronized
    fun holds(): Boolean = tiles.isNotEmpty()

    // A pass names every tile of one state: a tile it does not name has left its card, and so does the file.
    @Synchronized
    fun <T> pass(draws: Boolean, canvases: Map<CanvasSlot, TileArt> = emptyMap(), state: (Pass) -> T): T {
        val pass = Pass(draws, canvases)
        val result = state(pass)
        (tiles.keys - pass.named).forEach { key -> tiles.remove(key)?.let(::withdraw) }
        return result
    }

    @Synchronized
    fun clear() {
        tiles.clear()
        val pictures = dir()?.takeIf(Files::isDirectory) ?: return
        try {
            Files.newDirectoryStream(pictures).use { files -> files.forEach(Files::deleteIfExists) }
        } catch (e: IOException) {
            log.warn("local_api_pictures_left", cause = e)
        }
    }

    private fun withdraw(tile: Tile) {
        tile.picture?.let { delete(it.path) }
        tile.picture = null
        tile.drawn = null
        tile.drawnIds = emptySet()
        tile.drawnMinute = null
        tile.missing = false
    }

    private fun delete(path: String) {
        try {
            Files.deleteIfExists(Path.of(path))
        } catch (e: IOException) {
            log.warn("local_api_pictures_left", cause = e)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun redraw(key: String, tile: Tile) = turn.withLock {
        val (look, ids, now) = begin(key, tile) ?: return@withLock
        try {
            keep(key, tile, look, ids, now, draw(look, now))
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            log.warn("local_api_picture_failed", cause = e)
        } catch (e: RuntimeException) {
            log.warn("local_api_picture_failed", cause = e)
        } finally {
            done(tile)
        }
    }

    @Synchronized
    private fun begin(key: String, tile: Tile): Triple<TileLook, Set<String>, Instant>? {
        if (tiles[key] !== tile) return null
        tile.started = time.markNow()
        return Triple(tile.look, tile.ids, tile.now)
    }

    @Synchronized
    private fun done(tile: Tile) {
        tile.busy = false
    }

    @Synchronized
    private fun keep(key: String, tile: Tile, look: TileLook, ids: Set<String>, now: Instant, drawing: TileDrawing) {
        if (tiles[key] !== tile) return
        val folder = dir() ?: return
        val keyHash = key.encodeUtf8().sha256().hex().take(NAME_HASH_CHARS)
        val pngHash = drawing.png.toByteString().sha256().hex().take(NAME_HASH_CHARS)
        val file = folder.resolve("$keyHash-$pngHash.png")
        if (!Files.exists(file)) {
            Files.createDirectories(folder)
            val part = Files.createTempFile(folder, "picture", ".part")
            Files.write(part, drawing.png)
            Files.move(part, file, ATOMIC_MOVE)
        }
        tile.picture?.takeIf { it.path != file.toString() }?.let { delete(it.path) }
        tile.picture = ApiPicture(height = drawing.height.toLong(), path = file.toString(), width = drawing.width.toLong())
        tile.drawn = look
        tile.drawnIds = ids
        tile.drawnMinute = minuteOf(now).takeIf { drawing.readsTime }
        tile.missing = drawing.missing
    }
}

// The tiles of one card as the app draws them: the card's newest photo and clip go to the tiles that hold such a post.
internal class CardPictures(
    private val pass: PictureStore.Pass,
    private val model: AppModel,
    private val card: String,
    private val live: LiveValues,
    shown: List<VisibleTile>,
    private val now: Instant,
    private val art: (tile: String, size: TileSize) -> TileArt?,
) {
    private val photo = shown.lastOrNull { it.view.shownKind == WidgetKind.PHOTOS }?.view?.newestPost()
    private val clip = shown.lastOrNull { it.view.shownKind == WidgetKind.CLIPS }?.view?.newestPost()
    private val present = shown.flatMapTo(HashSet()) { tile -> tile.view.elements.map { it.id } }

    fun of(grid: GridKind, tile: VisibleTile): ApiPicture? {
        val widget = tile.view.widget
        val place = widget.gridPlace
        val size = DpSize(span(place.cols, PictureCell), span(place.rows, PictureCell))
        val elements = tile.view.elements
        val drawnPhoto = photo?.takeIf { elements.any { it.photo != null } }
        val drawnClip = clip?.takeIf { elements.any { it.clip != null } }
        val sizeInCells = TileSize(place.cols, place.rows)
        val canvases = widget.programTile?.let { name -> art(name, sizeInCells)?.let { mapOf(CanvasSlot(name, sizeInCells) to it) } }
        val look =
            TileLook(tile.view, tile.dimmed, size, drawnPhoto?.let(::file), drawnClip?.let(::file), live, pass.dark, canvases.orEmpty())
        val ids = (elements.map { it.id } + listOfNotNull(drawnPhoto?.element?.id, drawnClip?.element?.id)).toSet()
        val id = widget.id.ifEmpty { widget.hashCode().toString() }
        return pass.picture("$card/$grid/$id", look, ids, present, now)
    }

    private fun file(post: ResolvedElement): String? = model.media.files[MediaId(post.postId.decodeHex())]
}

private val WidgetView.elements: List<Element>
    get() = (state as? WidgetState.Shown)?.elements?.values?.map { it.element }.orEmpty()
