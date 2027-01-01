package app.fresence.desktop.tileagent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fresence.card.scene.SceneStill
import app.fresence.card.scene.sceneOf
import app.fresence.card.scene.sceneSpan
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.RoundedTileRadius
import app.fresence.card.tile.providesWithMedia
import app.fresence.client.tiles.TileDrawing
import app.fresence.media.StillDrawing
import app.fresence.model.scene.TileSize
import fresence.content.v1.SceneNode
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import java.util.concurrent.Executors
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds

/** What a model is shown without its picture being shrunk first. */
private const val SIDE = 1536
private const val SMALLER = 0.7f
private const val MAX_BYTES = 1024 * 1024
private const val PAD = 10
private const val LABEL = 20
private const val CELL_STEP = 80f
private const val ALL_STATES = 4
private const val KEPT_STATES = 2
private const val MAX_ROWS = 10
private const val FRAME_NANOS = 50_000_000L
private const val QUIET_FRAMES = 3
private const val MOST_FRAMES = 400
private val FRAME_PAUSE = 10.milliseconds

/** The PNG of the scene once every canvas counted in `still` has its picture. */
@OptIn(ExperimentalComposeUiApi::class)
internal suspend fun ImageComposeScene.settledPng(still: StillDrawing, from: Int = 0): ByteArray {
    var frame = from
    var quiet = 0
    while (quiet < QUIET_FRAMES && frame - from < MOST_FRAMES) {
        render(frame++ * FRAME_NANOS).close()
        quiet = if (still.pending == 0) quiet + 1 else 0
        if (quiet == 0) delay(FRAME_PAUSE)
    }
    return checkNotNull(render(frame * FRAME_NANOS).encodeToData(EncodedImageFormat.PNG)).bytes
}

/** `cells` are where scenes were drawn; `leftOut` names the rows that did not fit. */
internal class TilePicture(val png: ByteArray, val cells: List<IntRect>, val leftOut: List<String>)

internal fun interface TilePainter {
    suspend fun paint(drawings: List<TileDrawing>): TilePicture
}

internal val paintingThread = Executors.newSingleThreadExecutor { task -> Thread(task, "tile-picture").apply { isDaemon = true } }
    .asCoroutineDispatcher()

internal val offscreenPainter = TilePainter { drawings ->
    withContext(paintingThread) {
        val picture = paint(drawings, SIDE)
        if (picture.png.size <= MAX_BYTES) picture else paint(drawings, (SIDE * SMALLER).toInt())
    }
}

private class Row(val name: String, val drawings: List<TileDrawing?>)

private class Rows(val sizes: List<TileSize>, val shown: List<Row>, val leftOut: List<String>)

private fun rows(drawings: List<TileDrawing>): Rows {
    val sizes = drawings.map { it.place.size }.distinct()
    val byState = drawings.groupBy { it.place.state }
    fun row(state: String?, name: String = state.named()) = Row(
        name,
        sizes.map { size ->
            val drawn = byState[state].orEmpty().filter { it.place.size == size }
            drawn.firstOrNull { it.place.living } ?: drawn.firstOrNull()
        },
    )
    val (acts, states) = byState.keys.filterNotNull().partition { it.startsWith("after ") }
    val kept = if (states.size > ALL_STATES) {
        states.sortedByDescending { differs(byState[null].orEmpty(), byState.getValue(it)) }.take(KEPT_STATES).toSet()
    } else {
        states.toSet()
    }
    val back = byState.entries.firstOrNull { (_, drawn) -> drawn.any { it.scene.back != null } }?.let { row(it.key, "back") }
    val sample = if (null in byState) row(null) else null
    val all = listOfNotNull(sample, back?.turned()) + (states.filter { it in kept } + acts).map { row(it) }
    val leftOut = states.filterNot { it in kept }.map { it.named() } + all.drop(MAX_ROWS).map { it.name }
    return Rows(sizes, all.take(MAX_ROWS), leftOut)
}

private fun Row.turned() = Row(name, drawings.map { it?.turned() })

private fun TileDrawing.turned(): TileDrawing? = scene.back?.let { back ->
    val face = scene.copy(plate = back.plate.ifEmpty { scene.plate }, nodes = back.nodes, back = null)
    copy(art = art.copy(sizes = listOf(art.sizes.single().copy(scene = face))))
}

private fun differs(sample: List<TileDrawing>, state: List<TileDrawing>): Int {
    val first = sample.associateBy { it.place }
    return state.sumOf { drawing ->
        val other = first[drawing.place.copy(state = null)]?.scene ?: return@sumOf 0
        val mine = drawing.scene.nodes.leaves().toSet()
        val theirs = other.nodes.leaves().toSet()
        (mine - theirs).size + (theirs - mine).size + if (drawing.scene.plate == other.plate) 0 else 1
    }
}

private fun List<SceneNode>.leaves(): List<SceneNode> = flatMap { it.group?.children?.leaves() ?: listOf(it) }

private class Cell(val rect: IntRect, val drawing: TileDrawing?)

/** One state in one scheme: its five sizes packed as they lie on a card. */
private class Block(val rect: IntRect, val scheme: String, val name: String, val cells: List<Cell>)

private class Sheet(val width: Int, val height: Int, val scale: Float, val blocks: List<Block>)

private val packed = mapOf(
    TileSize(4, 2) to (0 to 0),
    TileSize(4, 1) to (0 to 2),
    TileSize(2, 2) to (0 to 3),
    TileSize(2, 1) to (2 to 3),
    TileSize(1, 1) to (2 to 4),
)
private val blockWide = sceneSpan(4)
private val blockTall = sceneSpan(5)

/** As many states side by side as make the drawings largest inside a square of `side`; a state keeps its schemes together. */
private fun sheet(rows: Rows, side: Int): Sheet {
    val schemes = tileSchemes.keys.toList()
    fun lines(across: Int) = (rows.shown.size + across - 1) / across
    fun scale(across: Int) = min(
        (side.toFloat() / (across * schemes.size) - 2 * PAD) / blockWide,
        (side.toFloat() / lines(across) - 2 * PAD - LABEL) / blockTall,
    )
    val across = (1..rows.shown.size.coerceAtLeast(1)).maxBy(::scale)
    val scale = scale(across)
    val wide = (blockWide * scale).toInt() + 2 * PAD
    val tall = (blockTall * scale).toInt() + 2 * PAD + LABEL
    val blocks = rows.shown.flatMapIndexed { index, row ->
        schemes.mapIndexed { turn, scheme ->
            val at = IntOffset((index % across * schemes.size + turn) * wide, index / across * tall)
            val cells = rows.sizes.zip(row.drawings) { size, drawing ->
                val (column, line) = packed.getValue(size)
                val corner = at + IntOffset(PAD + (column * CELL_STEP * scale).toInt(), PAD + LABEL + (line * CELL_STEP * scale).toInt())
                Cell(IntRect(corner, IntSize((sceneSpan(size.cols) * scale).toInt(), (sceneSpan(size.rows) * scale).toInt())), drawing)
            }
            Block(IntRect(at, IntSize(wide, tall)), scheme, "${row.name}, $scheme", cells)
        }
    }
    return Sheet(across * schemes.size * wide, lines(across) * tall, scale, blocks)
}

private suspend fun paint(drawings: List<TileDrawing>, side: Int): TilePicture {
    val rows = rows(drawings)
    val sheet = sheet(rows, side)
    val still = StillDrawing()
    val scene = ImageComposeScene(sheet.width, sheet.height, Density(1f)) {
        val ambient = remember { CardAmbient(still = still) }
        CompositionLocalProvider(*LocalCardAmbient providesWithMedia ambient) { Drawn(sheet) }
    }
    val png = try {
        scene.settledPng(still)
    } finally {
        scene.close()
    }
    return TilePicture(png, sheet.blocks.flatMap { it.cells }.filter { it.drawing != null }.map { it.rect }, rows.leftOut)
}

@Composable
private fun Drawn(sheet: Sheet) {
    Box(Modifier.fillMaxSize()) {
        for (block in sheet.blocks) Drawn(block, sheet.scale)
    }
}

@Composable
private fun Drawn(block: Block, scale: Float) {
    MaterialTheme(colorScheme = tileSchemes.getValue(block.scheme)) {
        val quiet = MaterialTheme.colorScheme.onSurfaceVariant
        Box(Modifier.at(block.rect).background(MaterialTheme.colorScheme.surfaceContainerLow))
        Text(block.name, Modifier.offset((block.rect.left + PAD).dp, (block.rect.top + PAD / 2).dp), quiet, fontSize = 13.sp, maxLines = 1)
        for (cell in block.cells) {
            val scene = cell.drawing?.let { sceneOf(it.scene, it.art.outlines, it.art.glyphs) }
            if (scene != null) {
                SceneStill(scene, Modifier.at(cell.rect).clip(RoundedCornerShape(RoundedTileRadius * scale)))
            } else {
                Text("no drawing", Modifier.at(cell.rect), quiet, fontSize = 11.sp)
            }
        }
    }
}

private fun Modifier.at(rect: IntRect) = offset(rect.left.dp, rect.top.dp).size(rect.width.dp, rect.height.dp)
