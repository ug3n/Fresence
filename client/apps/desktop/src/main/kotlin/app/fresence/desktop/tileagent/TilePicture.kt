package app.fresence.desktop.tileagent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fresence.card.scene.SceneStill
import app.fresence.card.scene.sceneOf
import app.fresence.card.scene.sceneSpan
import app.fresence.client.tiles.TileDrawing
import app.fresence.model.scene.TileSize
import fresence.content.v1.Scene
import fresence.content.v1.SceneNode
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import java.util.concurrent.Executors

private const val WIDTH = 1400
private const val SMALLER = 0.7f
private const val MAX_BYTES = 1024 * 1024
private const val PAD = 8
private const val HALVES_GAP = 12
private const val CELL_GAP = 6
private const val LABEL = 20
private const val ROW_GAP = 6
private const val CORNER = 16f
private const val ALL_STATES = 4
private const val KEPT_STATES = 2
private const val MAX_ROWS = 10

/** `cells` are where scenes were drawn; `leftOut` names the rows that did not fit. */
internal class TilePicture(val png: ByteArray, val cells: List<IntRect>, val leftOut: List<String>)

internal fun interface TilePainter {
    suspend fun paint(drawings: List<TileDrawing>): TilePicture
}

private val paintingThread = Executors.newSingleThreadExecutor { task -> Thread(task, "tile-picture").apply { isDaemon = true } }
    .asCoroutineDispatcher()

internal val offscreenPainter = TilePainter { drawings ->
    withContext(paintingThread) {
        val picture = paint(drawings, WIDTH)
        if (picture.png.size <= MAX_BYTES) picture else paint(drawings, (WIDTH * SMALLER).toInt())
    }
}

private class Row(val name: String, val scenes: List<Scene?>)

private class Rows(val sizes: List<TileSize>, val shown: List<Row>, val leftOut: List<String>)

private fun rows(drawings: List<TileDrawing>): Rows {
    val sizes = drawings.map { it.place.size }.distinct()
    val byState = drawings.groupBy { it.place.state }
    fun row(state: String?, name: String = state.named()) = Row(
        name,
        sizes.map { size ->
            val drawn = byState[state].orEmpty().filter { it.place.size == size }
            (drawn.firstOrNull { it.place.living } ?: drawn.firstOrNull())?.scene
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

private fun Row.turned() = Row(
    name,
    scenes.map { scene -> scene?.back?.let { scene.copy(plate = it.plate.ifEmpty { scene.plate }, nodes = it.nodes, back = null) } },
)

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

private class Cell(val rect: IntRect, val scheme: String, val scene: Scene?)

private class Label(val x: Int, val y: Int, val scheme: String, val text: String)

private class Sheet(val width: Int, val height: Int, val half: Int, val scale: Float, val cells: List<Cell>, val labels: List<Label>)

private fun sheet(rows: Rows, width: Int): Sheet {
    val half = (width - 2 * PAD - HALVES_GAP) / 2
    val spans = rows.sizes.map { sceneSpan(it.cols) }
    val scale = (half - CELL_GAP * (spans.size + 1)) / spans.sum()
    val widths = spans.map { (it * scale).toInt() }
    val heights = rows.sizes.map { (sceneSpan(it.rows) * scale).toInt() }
    val tall = heights.max()
    val cells = mutableListOf<Cell>()
    val labels = mutableListOf<Label>()
    tileSchemes.keys.forEachIndexed { side, scheme ->
        val start = PAD + side * (half + HALVES_GAP) + CELL_GAP
        val lefts = widths.runningFold(start) { left, wide -> left + wide + CELL_GAP }
        rows.sizes.forEachIndexed { i, size -> labels += Label(lefts[i], PAD, scheme, "${size.cols}x${size.rows}") }
        rows.shown.forEachIndexed { index, row ->
            val top = PAD + LABEL + index * (LABEL + tall + ROW_GAP)
            labels += Label(start, top, scheme, row.name)
            row.scenes.forEachIndexed { i, scene ->
                cells += Cell(IntRect(lefts[i], top + LABEL, lefts[i] + widths[i], top + LABEL + heights[i]), scheme, scene)
            }
        }
    }
    val height = 2 * PAD + LABEL + rows.shown.size * (LABEL + tall + ROW_GAP)
    return Sheet(width, height, half, scale, cells, labels)
}

private fun paint(drawings: List<TileDrawing>, width: Int): TilePicture {
    val rows = rows(drawings)
    val sheet = sheet(rows, width)
    val scene = ImageComposeScene(sheet.width, sheet.height, Density(1f)) { Drawn(sheet) }
    val png = try {
        checkNotNull(scene.render().encodeToData(EncodedImageFormat.PNG)).bytes
    } finally {
        scene.close()
    }
    return TilePicture(png, sheet.cells.filter { it.scene != null }.map { it.rect }, rows.leftOut)
}

@Composable
private fun Drawn(sheet: Sheet) {
    Box(Modifier.fillMaxSize()) {
        tileSchemes.entries.forEachIndexed { side, (name, colors) ->
            Half(sheet, name, colors, IntRect(side * (sheet.half + HALVES_GAP + PAD), 0, sheet.width, sheet.height))
        }
    }
}

@Composable
private fun Half(sheet: Sheet, scheme: String, colors: ColorScheme, back: IntRect) {
    MaterialTheme(colorScheme = colors) {
        Box(Modifier.at(back).background(colors.surfaceContainerLow))
        sheet.labels.filter { it.scheme == scheme }.forEach { label ->
            Text(label.text, Modifier.offset(label.x.dp, label.y.dp), colors.onSurfaceVariant, fontSize = 11.sp, maxLines = 1)
        }
        sheet.cells.filter { it.scheme == scheme }.forEach { cell ->
            val scene = cell.scene?.let(::sceneOf)
            if (scene != null) {
                SceneStill(scene, Modifier.at(cell.rect).clip(RoundedCornerShape((CORNER * sheet.scale).dp)))
            } else {
                Text("no drawing", Modifier.at(cell.rect), colors.onSurfaceVariant, fontSize = 11.sp)
            }
        }
    }
}

private fun Modifier.at(rect: IntRect) = offset(rect.left.dp, rect.top.dp).size(rect.width.dp, rect.height.dp)
