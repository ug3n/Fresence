package app.fresence.ui.factory

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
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
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.WorkTile
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_card_draws
import app.fresence.ui.resources.factory_card_leave
import app.fresence.ui.resources.factory_card_leave_after
import app.fresence.ui.resources.factory_card_reads
import app.fresence.ui.resources.factory_card_silent
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Layout
import fresence.content.v1.SceneDrawing
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.stringResource

private val LINE_FIGURE = 32.dp
private val BETWEEN_GRIDS = 25.dp
private const val TILE_CORNER_SHARE = 0.3f
private const val ROW_THRESHOLD = 0.01f
private const val TILE_ARRIVES_FROM = 0.7f

internal const val WAIT_FIGURE_TAG = "card-wait-figure"

internal fun waitTileTag(tile: String) = "card-wait-tile-$tile"

private enum class CardStand { FIGURE, PLATE, DONE }

private val FactoryPage.stand: CardStand?
    get() = when (this) {
        is FactoryPage.CardAsk -> when {
            wish == null -> null
            wish.work?.tiles.isNullOrEmpty() -> CardStand.FIGURE
            else -> CardStand.PLATE
        }

        is FactoryPage.CardDone -> if (wish?.work == null) CardStand.DONE else CardStand.PLATE

        is FactoryPage.Connecting, is FactoryPage.FirstRequest, is FactoryPage.Chat, is FactoryPage.Handoff, is FactoryPage.Stage -> null
    }

internal val FactoryPage.onPlate: Boolean get() = stand == CardStand.PLATE

/** The next page draws the figure or the plate of this one and moves it to its own place. */
internal fun FactoryPage.handsOverTo(next: FactoryPage): Boolean = when (stand) {
    CardStand.FIGURE -> next.stand == CardStand.PLATE
    CardStand.PLATE -> next.stand == CardStand.DONE
    CardStand.DONE -> next.stand == CardStand.PLATE
    null -> false
}

/** What a page of a card took over from the page before it. */
@Stable
internal class CardArrival(landing: Landing, page: FactoryPage) {
    private val before = landing.last?.takeIf { it.handsOverTo(page) }
    private val fromFigure = before?.stand == CardStand.FIGURE
    val figure = landing.center.takeIf { fromFigure }
    val figureSide = landing.side
    val plate = landing.plate.takeIf { before != null && !fromFigure }
    val tiles = (before as? FactoryPage.CardAsk)?.wish?.work?.tiles.orEmpty()
    private val progress = Animatable(if (before == null) 1f else 0f)
    val value: Float get() = progress.value
    val shown: Float get() = value.coerceIn(0f, 1f)

    suspend fun play() {
        progress.animateTo(1f, Motion.settle)
    }
}

/** The page change a card page takes part in; `leaves` once the next page draws its figure or plate. */
internal class CardHandover(val landing: Landing, val leaves: Boolean, val pictures: CardPictures)

internal class CardPlate(val arrival: CardArrival, private val drawn: @Composable (Modifier) -> Unit) {
    @Composable
    fun Stand(modifier: Modifier = Modifier) = drawn(modifier)
}

internal fun Modifier.fadesInWith(arrival: CardArrival) = graphicsLayer { alpha = arrival.shown }

@Composable
internal fun CardPlatePage(page: FactoryPage, text: String, wide: Boolean, handover: CardHandover, events: FactoryEvents, correcting: Boolean = false) {
    val landing = handover.landing
    val arrival = remember { CardArrival(landing, page) }
    LaunchedEffect(arrival) { arrival.play() }
    val done = page as? FactoryPage.CardDone
    val wish = if (page is FactoryPage.CardAsk) page.wish else done?.wish
    val waits = page.onPlate
    val tiles = if (waits && done == null) wish?.work?.tiles.orEmpty() else arrival.tiles
    val plate = CardPlate(arrival) { modifier ->
        Plate(modifier.carriedPlate(landing, arrival, handover.leaves)) {
            PlateTiles(done?.card, done?.drawings.orEmpty(), tiles, { arrival.value }, handover.pictures)
        }
    }
    if (waits && wish != null) {
        CardWaitPage(wish, wide, events, plate)
    } else if (done != null) {
        CardDonePage(done, text, wide, events, plate, correcting)
    }
}

@Composable
private fun Modifier.carriedPlate(landing: Landing, arrival: CardArrival, leaves: Boolean): Modifier {
    var place by remember { mutableStateOf(arrival.plate ?: Offset.Zero) }
    return onPlaced {
        place = it.positionInRoot()
        if (!leaves) landing.plate = place
    }.graphicsLayer {
        val from = arrival.plate
        val left = 1f - arrival.value
        if (from != null) {
            translationX = (from.x - place.x) * left
            translationY = (from.y - place.y) * left
        }
        alpha = when {
            leaves -> 0f
            from == null -> arrival.shown
            else -> 1f
        }
    }
}

@Composable
private fun CardWaitPage(wish: FirstWish, wide: Boolean, events: FactoryEvents, plate: CardPlate) {
    val arrival = plate.arrival
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        FactoryBar(events.onBack, Modifier.fadesInWith(arrival), onConnection = events.onConnection, onTour = events.onTour)
        Magnified(Modifier.fillMaxWidth().weight(1f)) {
            BoxWithConstraints {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).fillMaxWidth().heightIn(min = maxHeight).padding(horizontal = 16.dp),
                    Arrangement.Center,
                    Alignment.CenterHorizontally,
                ) {
                    plate.Stand(Modifier.widthIn(max = FULL_CARD_WIDTH).fillMaxWidth())
                    WaitLine(wish, arrival)
                    if (wide) WaitSteps(wish.line, events, Modifier.fadesInWith(arrival).padding(top = 24.dp, bottom = 16.dp))
                }
            }
        }
        if (!wide) WaitSteps(wish.line, events, Modifier.fadesInWith(arrival).padding(16.dp))
    }
}

@Composable
private fun WaitLine(wish: FirstWish, arrival: CardArrival) {
    val words = Modifier.graphicsLayer { alpha = late(arrival.value) }
    Row(Modifier.padding(top = 24.dp, bottom = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        LineFigure(Modifier.shrinksFrom(arrival))
        Swapped(wish.said(), "wait", words.weight(1f, fill = false)) { Text(it, style = MaterialTheme.typography.titleLarge) }
    }
    wish.work?.let { work ->
        Swapped(work.leave(), "waitNote", words) {
            Text(
                it,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun LineFigure(modifier: Modifier = Modifier) = Box(modifier.testTag(WAIT_FIGURE_TAG).size(LINE_FIGURE), Alignment.Center) {
    WorkShape(working = true, LINE_FIGURE * FIGURE_OVER_SIDE)
    Symbol("draw", size = LINE_FIGURE * ICON_SHARE, tint = MaterialTheme.colorScheme.onPrimary)
}

@Composable
private fun Modifier.shrinksFrom(arrival: CardArrival): Modifier {
    val from = arrival.figure ?: return graphicsLayer { alpha = arrival.shown }
    var place by remember { mutableStateOf(from) }
    return onPlaced { place = it.centerInRoot }.graphicsLayer {
        val left = 1f - arrival.value
        translationX = (from.x - place.x) * left
        translationY = (from.y - place.y) * left
        scaleX = lerp(arrival.figureSide / LINE_FIGURE.toPx(), 1f, arrival.value)
        scaleY = scaleX
    }
}

@Composable
private fun WaitSteps(line: FactoryLine, events: FactoryEvents, modifier: Modifier = Modifier) {
    Row(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        if (line is FactoryLine.Drawing && line.silent) SaidButton(events)
        TakeBack(line, events)
    }
}

@Composable
internal fun FirstWish.said(): String = when (val stage = work?.stage) {
    CardStage.Reading -> stringResource(Res.string.factory_card_reads)
    is CardStage.Drawing -> stringResource(Res.string.factory_card_draws, stage.done)
    is CardStage.Silent -> stringResource(Res.string.factory_card_silent, stage.agent, stage.minutes)
    CardStage.Started, null -> line.said()
}

@Composable
internal fun CardWork.leave(): String =
    if (minutes == 0) stringResource(Res.string.factory_card_leave) else stringResource(Res.string.factory_card_leave_after, minutes)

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
        }.clip(RoundedCornerShape(cell * TILE_CORNER_SHARE)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        if (scene != null) SceneTile(scene, Modifier.fillMaxSize(), turnable = false)
    }
}

private fun Layout.spots(): Map<String, Spot> {
    val rowTall = row.maxOfOrNull { (it.place?.row ?: 0) + (it.place?.rows ?: 1) } ?: 0
    fun List<Widget>.at(under: Int?) = mapNotNull { widget ->
        val tile = widget.scene?.ref?.element?.takeIf { it.startsWith(TILE_PREFIX) }?.removePrefix(TILE_PREFIX) ?: return@mapNotNull null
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
