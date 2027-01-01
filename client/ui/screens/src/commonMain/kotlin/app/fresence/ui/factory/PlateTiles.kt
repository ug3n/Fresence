package app.fresence.ui.factory

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.TileGap
import app.fresence.card.geometry.cellSize
import app.fresence.card.geometry.span
import app.fresence.card.scene.SceneTile
import app.fresence.card.scene.sceneOf
import app.fresence.card.tile.RoundedTile
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.WorkTile
import app.fresence.model.scene.programTile
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.sheetSurface
import fresence.content.v1.Layout
import fresence.content.v1.SceneDrawing
import fresence.content.v1.Widget

internal val BETWEEN_GRIDS = 25.dp
private const val ROW_THRESHOLD = 0.01f
private const val TILE_ARRIVES_FROM = 0.7f
private const val WORDS_FROM = 0.75f

internal fun waitTileTag(tile: String) = "card-wait-tile-$tile"

internal fun late(risen: Float) = ((risen - WORDS_FROM) / (1f - WORDS_FROM)).coerceIn(0f, 1f)

@Composable
internal fun Plate(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.clip(RoundedCornerShape(28.dp)).background(colors.sheetSurface).padding(16.dp), content = content)
}

private data class Spot(val col: Int, val row: Int, val under: Int? = null)

/** Where the own tiles stand: first-fit while the card is in work, then on their way to the places the layout gives them. */
private class TilePlaces(val tiles: List<WorkTile>, layout: Layout?) {
    private val from = firstFit(tiles.map { it.size })
    private val to = layout?.spots()
    val rows = tiles.indices.maxOfOrNull { from[it].row + tiles[it].size.rows } ?: 0

    fun leftOut(tile: WorkTile) = to != null && tile.id !in to

    fun at(index: Int, cell: Dp, landed: Float): DpOffset {
        val start = from[index].on(cell)
        return lerp(start, to?.get(tiles[index].id)?.on(cell) ?: start, landed)
    }

    private fun Spot.on(cell: Dp): DpOffset {
        val step = cell + TileGap
        return DpOffset(step * col, step * row + (under?.let { span(it, cell) + BETWEEN_GRIDS } ?: 0.dp))
    }
}

/** The own tiles stand first-fit over the card and move to their places in it; what else is on the card appears once they are there. */
@Composable
internal fun PlateTiles(card: CustomCard?, drawings: Map<String, SceneDrawing>, tiles: List<WorkTile>, progress: () -> Float, pictures: CardPictures) =
    BoxWithConstraints {
        val cell = cellSize(maxWidth)
        val places = remember(tiles, card?.layout) { TilePlaces(tiles, card?.layout) }
        val landed = { if (card == null) 0f else progress() }
        val flies by remember(card == null, tiles.isEmpty()) { derivedStateOf { tiles.isNotEmpty() && landed() != 1f } }
        val rows = animateFloatAsState(places.rows.toFloat(), Motion.panel(ROW_THRESHOLD), label = "rows")
        Layout(
            contents = listOf(
                {
                    if (card != null) {
                        Box(Modifier.graphicsLayer { alpha = if (flies) late(landed()) else 1f }) { pictures.Card(card, drawings, Modifier, live = true) }
                    }
                },
                { if (flies) FlyingTiles(places, cell, stood = card != null, landed) },
            ),
        ) { (whole, own), constraints ->
            val laid = whole.firstOrNull()?.measure(constraints.copy(minHeight = 0))
            val flown = own.map { it.measure(Constraints()) }
            val gathered = ((cell + TileGap) * rows.value - TileGap).roundToPx().coerceAtLeast(0)
            val height = laid?.let { if (flown.isEmpty()) it.height else lerp(gathered, it.height, landed()) } ?: gathered
            layout(constraints.maxWidth, height) {
                laid?.placeRelative(0, 0)
                flown.forEachIndexed { index, tile ->
                    val at = places.at(index, cell, landed())
                    tile.placeRelative(at.x.roundToPx(), at.y.roundToPx())
                }
            }
        }
    }

@Composable
private fun FlyingTiles(places: TilePlaces, cell: Dp, stood: Boolean, landed: () -> Float) {
    for (tile in places.tiles) {
        key(tile.id) {
            FlyingTile(tile, cell, stood, Modifier.graphicsLayer { alpha = if (places.leftOut(tile)) 1f - late(landed()) else 1f })
        }
    }
}

@Composable
private fun FlyingTile(tile: WorkTile, cell: Dp, stood: Boolean, modifier: Modifier = Modifier) {
    val shown = remember { Animatable(if (stood) 1f else 0f) }
    LaunchedEffect(shown) { shown.animateTo(1f, Motion.settle) }
    val scene = remember(tile.drawing) { tile.drawing.scene?.let(::sceneOf) }
    Box(
        modifier.testTag(waitTileTag(tile.id)).size(span(tile.size.cols, cell), span(tile.size.rows, cell)).graphicsLayer {
            alpha = shown.value.coerceIn(0f, 1f)
            scaleX = lerp(TILE_ARRIVES_FROM, 1f, shown.value)
            scaleY = scaleX
        }.clip(RoundedTile).background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        if (scene != null) SceneTile(scene, Modifier.fillMaxSize(), turnable = false)
    }
}

private fun Layout.spots(): Map<String, Spot> {
    val rowTall = row.maxOfOrNull { (it.place?.row ?: 0) + (it.place?.rows ?: 1) } ?: 0
    fun List<Widget>.at(under: Int?) = mapNotNull { widget ->
        val tile = widget.programTile ?: return@mapNotNull null
        tile to Spot(widget.place?.col ?: 0, widget.place?.row ?: 0, under)
    }
    return (row.at(under = null) + detail.at(under = rowTall)).toMap()
}

private fun firstFit(sizes: List<TileSize>): List<Spot> {
    val taken = mutableSetOf<Pair<Int, Int>>()
    return sizes.map { size ->
        fun cells(spot: Spot) = (spot.col until spot.col + size.cols).flatMap { col -> (spot.row until spot.row + size.rows).map { col to it } }
        val spot = generateSequence(0) { it + 1 }
            .flatMap { row -> (0..(GRID_COLUMNS - size.cols).coerceAtLeast(0)).asSequence().map { Spot(it, row) } }
            .first { cells(it).none(taken::contains) }
        spot.also { taken += cells(it) }
    }
}
