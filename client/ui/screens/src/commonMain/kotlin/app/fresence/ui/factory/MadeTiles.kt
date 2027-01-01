package app.fresence.ui.factory

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TilePreview
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileWishView
import app.fresence.model.scene.ownTileRef
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_remove
import app.fresence.ui.resources.factory_remove_note
import app.fresence.ui.resources.factory_remove_title
import app.fresence.ui.resources.factory_remove_unnamed
import app.fresence.uikit.ConfirmDialog
import app.fresence.uikit.Symbol
import app.fresence.uikit.attempt
import app.fresence.uikit.pressable
import fresence.content.v1.ElementRef
import fresence.content.v1.Scene
import fresence.content.v1.TileArt
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.runningFold
import org.jetbrains.compose.resources.stringResource

internal const val ASKED_TILE_TAG = "asked_tile"
internal val MadeTileSize = TileSize(2, 2)
private val OwnCellShape = RoundedCornerShape(22.dp)

data class MadeTile(
    val name: String,
    val look: TileLook,
    val drawings: Map<TileSize, Scene>,
    val ref: ElementRef? = null,
    val lookOf: String? = null,
    val art: Map<TileSize, TileArt> = emptyMap(),
    val programName: String? = null,
) {
    internal fun draws(widget: Widget) = drawings.isNotEmpty() && widget.ownTileRef?.element == TILE_PREFIX + look.tile
}

/** `current` holds the sizes drawn of the newest look so far, `held` the last drawing of every size. */
internal class TileSketches(val current: Map<TileSize, TilePreview> = emptyMap(), val held: Map<TileSize, TilePreview> = emptyMap())

internal fun CustomTiles.tileSketches(looks: Flow<TileLook>): Flow<TileSketches> =
    tilePreviews(looks).runningFold(TileSketches()) { last, now -> TileSketches(now, last.held + now) }.drop(1)

private fun CustomTile.madeLook() = TileLook(id, versions.last().number.takeIf { setup == null }, MadeTileSize, state = null, setup = setup ?: TileSetup())

@Composable
internal fun CustomTiles.agentRun() = tileAgentHost?.run?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }

/** The tiles that have a version, each drawn by its own program; one still being drawn for the first time is not made yet. */
@Composable
fun rememberMadeTiles(tiles: CustomTiles): List<MadeTile> {
    val view by tiles.view.collectAsStateWithLifecycle()
    val run by tiles.agentRun()
    val made = view.tiles.filter { it.versions.isNotEmpty() && !it.firstDrawnBy(run) }
    return made.sortedByDescending { it.versions.first().putAt }.map { tile ->
        key(tile.id) { rememberMadeTile(tiles, tile) }
    }
}

@Composable
internal fun rememberMadeTile(tiles: CustomTiles, tile: CustomTile): MadeTile {
    val look = tile.madeLook()
    val sketches by remember(tiles, look) { tiles.tileSketches(flowOf(look)) }.collectAsStateWithLifecycle(TileSketches())
    val placed by produceState<Pair<ElementRef, String?>?>(null, tiles, look, tile.versions) {
        value = attempt { tiles.tileRef(look) to tiles.programName(look) }.getOrNull()
    }
    val drawings = sketches.held.mapNotNull { (size, preview) -> preview.scene?.let { size to it } }.toMap()
    val lookOf = sketches.held.values.firstNotNullOfOrNull { it.lookOf }
    return MadeTile(tile.name, look, drawings, placed?.first, lookOf, sketches.art(), placed?.second)
}

internal fun TileSketches.art(): Map<TileSize, TileArt> = held.mapNotNull { (size, preview) -> preview.art?.let { size to it } }.toMap()

/** A request that has no version yet, for a tile or, with `card`, for a whole card; `drawing` while an agent is at it. */
class AskedTile(val tile: String, val wish: TileWishView, val card: Boolean = false, val drawing: Boolean = false)

/** The requests for cards come first. A tile on the card is a tile, with a version of its own or without one. */
@Composable
fun rememberAskedTiles(tiles: CustomTiles, cards: CustomCards): List<AskedTile> {
    val view by tiles.view.collectAsStateWithLifecycle()
    val wholes by cards.cards.collectAsStateWithLifecycle()
    val run by tiles.agentRun()
    val asked = wholes.filter { it.layout == null }.mapNotNull { card -> card.wish?.let { AskedTile(card.id, it, card = true) } }
    return asked + view.tiles.mapNotNull { tile ->
        val drawn = tile.firstDrawnBy(run)
        val wish = tile.wish ?: TileWishView.Working(tile.name).takeIf { drawn }
        wish?.takeIf { drawn || tile.versions.isEmpty() && tile.setup == null }
            ?.let { AskedTile(tile.id, it, drawing = drawn) }
    }
}

/** The place the tile of a request will take. */
@Composable
internal fun AskedCell(asked: AskedTile, size: DpSize, corner: Dp, onClick: (() -> Unit)?, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val working = asked.wish is TileWishView.Working
    val shape = if (asked.drawing) RoundedCornerShape(corner) else OwnCellShape
    OwnCell(asked.wish.text, size, colors.surfaceContainerHighest, onClick, modifier.testTag(ASKED_TILE_TAG), OfferActions(onRemove), shape) { cookie ->
        if (asked.drawing) {
            Box(Modifier.matchParentSize().waitingPlate(corner))
            return@OwnCell
        }
        WorkShape(working, cookie)
        if (!working) Cookie(cookie, colors.secondaryContainer)
        val icon = when (asked.wish) {
            is TileWishView.Working, is TileWishView.Improving -> "draw"
            is TileWishView.Failed -> "error"
            is TileWishView.Waiting, is TileWishView.Planned, is TileWishView.Asked -> "hourglass_top"
        }
        Symbol(icon, size = cookie * 0.46f, tint = if (working) colors.onPrimary else colors.onSecondaryContainer)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Cookie(size: Dp, color: Color) = Box(Modifier.size(size).background(color, MaterialShapes.Cookie9Sided.toShape()))

/** A square like the drawing of a made tile, with the same caption; `size` is the room of the cell. */
@Composable
private fun OwnCell(
    label: String,
    size: DpSize,
    plate: Color,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    actions: OfferActions? = null,
    shape: Shape = OwnCellShape,
    figure: @Composable BoxScope.(Dp) -> Unit,
) {
    val touches = remember { MutableInteractionSource() }
    val side = min(size.width, size.height)
    val press = onClick?.let { Modifier.pressable(onClickLabel = label, interactionSource = touches, indication = null, onClick = it) }
    Column(modifier.width(side).then(press ?: Modifier)) {
        Box(
            Modifier.size(side).clip(shape).background(plate).indication(touches, LocalIndication.current),
            Alignment.Center,
        ) { figure(side * 0.56f) }
        OfferCaption(label, side, actions)
    }
}

/** Asks before a tile goes for good, here and on the card. */
@Composable
internal fun RemoveTileDialog(name: String, onRemove: () -> Unit, onDismiss: () -> Unit) {
    var confirmed by remember { mutableStateOf(false) }
    if (!confirmed) {
        ConfirmDialog(
            if (name.isEmpty()) stringResource(Res.string.factory_remove_unnamed) else stringResource(Res.string.factory_remove_title, name),
            stringResource(Res.string.factory_remove_note),
            stringResource(Res.string.action_remove),
            onConfirm = { confirmed = true },
            onDismiss = { if (!confirmed) onDismiss() },
        )
    } else {
        val remove by rememberUpdatedState(onRemove)
        val close by rememberUpdatedState(onDismiss)
        // A refusal raised while the dialog is up binds to the dialog's notice host and leaves with it.
        LaunchedEffect(Unit) {
            remove()
            close()
        }
    }
}
