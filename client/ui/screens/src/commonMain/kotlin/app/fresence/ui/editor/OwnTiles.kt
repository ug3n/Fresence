package app.fresence.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.geometry.GridKind
import app.fresence.card.media.LocalMediaFetch
import app.fresence.card.tile.WidgetTile
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import app.fresence.card.tile.newestPost
import app.fresence.card.tile.postId
import app.fresence.card.tile.showsSeries
import app.fresence.card.tile.withGridPlace
import app.fresence.model.PersonCardView
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.sceneElement
import app.fresence.model.scene.size
import app.fresence.model.toWire
import app.fresence.ui.factory.AskMiddle
import app.fresence.ui.factory.AskState
import app.fresence.ui.factory.AskedCell
import app.fresence.ui.factory.AskedTile
import app.fresence.ui.factory.CardTiles
import app.fresence.ui.factory.EditorTiles
import app.fresence.ui.factory.MadeTile
import app.fresence.ui.factory.OldTiles
import app.fresence.ui.factory.Remade
import app.fresence.ui.factory.RemoveTileDialog
import app.fresence.ui.factory.TileDrop
import app.fresence.ui.factory.TileSlots
import app.fresence.ui.factory.TileStandIns
import app.fresence.ui.factory.agentRun
import app.fresence.ui.factory.askedOn
import app.fresence.ui.factory.atWork
import app.fresence.ui.factory.isAsked
import app.fresence.ui.factory.isOver
import app.fresence.ui.factory.ownTile
import app.fresence.ui.factory.remakable
import app.fresence.ui.factory.rememberAskedTiles
import app.fresence.ui.factory.rememberMadeTiles
import app.fresence.ui.factory.rememberTileStandIns
import app.fresence.ui.factory.starter
import app.fresence.ui.factory.tileSize
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.editor_values
import app.fresence.ui.rooms.MediaFiles
import app.fresence.uikit.LocalRunner
import fresence.content.v1.Layout
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

internal data class OwnTileView(val view: WidgetView, val file: String?, val unavailable: Boolean)

/** The samples the editor draws from; a tile being placed or tuned is drawn from them before the card has it. */
@Stable
internal class DrawnSamples(
    val elements: SampleElements,
    val made: List<MadeTile>,
    private val own: () -> OwnReadings,
    private val media: MediaFiles? = null,
    val missing: List<MadeTile> = emptyList(),
) {
    fun onCard(widget: Widget, now: Instant): OwnTileView {
        val view = ownView(widget, now) ?: editorTileView(widget, elements, now)
        val post = view.newestPost()?.postId
        return OwnTileView(view, post?.let { media?.file(it) }, post != null && media?.unavailable(post) == true)
    }

    fun view(widget: Widget, kept: PersonCardView?, now: Instant): WidgetView {
        val onTheCard = kept?.let { it.row + it.detail }.orEmpty().any { it.widget.id == widget.id }
        val postWouldHideTheFace = widget.kind.showsSeries
        return if (onTheCard && !postWouldHideTheFace) onCard(widget, now).view else editorTileView(widget, elements, now)
    }

    private fun ownView(widget: Widget, now: Instant): WidgetView? {
        if (made.any { it.draws(widget) }) return null
        val resolved = own().resolveAlone(widget, now) ?: return null
        if (missing.any { it.draws(widget) && widget.tileSize in it.drawings } && widget.tileSize !in resolved.sceneDrawings()) return null
        return resolved.copy(widget = resolved.widget.copy(place = widget.place)).takeIf { widget.drawsAsOnCard(resolved) }
    }
}

@Composable
internal fun OnCardTile(widget: Widget, samples: DrawnSamples, minute: () -> Instant, selected: Boolean, modifier: Modifier = Modifier) {
    val now by rememberUpdatedState(minute)
    val drawing by remember(widget, samples) {
        derivedStateOf(structuralEqualityPolicy()) { samples.onCard(widget, now()) }
    }
    val fetch = LocalMediaFetch.current.copy(photoUnavailable = drawing.unavailable, clipUnavailable = drawing.unavailable)
    CompositionLocalProvider(LocalMediaFetch provides fetch) {
        WidgetTile(
            drawing.view,
            photoFile = drawing.file,
            clipFile = drawing.file,
            dimmed = false,
            modifier,
            sampleBackdrop = widget.showsSampleBackdrop,
            showExpiry = false,
            emptyMedia = selected && widget.kind.showsSeries && drawing.view.newestPost() == null,
        )
    }
}

@Composable
internal fun rememberDrawnSamples(sampled: SampleElements, env: EditorEnv, layout: Layout, placing: List<MadeTile>, openedAt: Instant): DrawnSamples {
    val standIns = env.tiles?.let { tiles ->
        rememberTileStandIns(
            tiles.card,
            layout.row + layout.detail,
            drawnHere = { it.program != null || it.scene?.ref?.device == env.own().currentDevice?.bytes },
            held = { env.own().resolveAlone(it, openedAt)?.sceneDrawings().orEmpty() },
        )
    } ?: TileStandIns()
    return remember(sampled, placing, standIns, env.media) {
        val made = placing + standIns.newer
        DrawnSamples(sampled.withTiles(standIns.missing + made, openedAt), made, env.own, env.media, standIns.missing)
    }
}

private fun OwnReadings.resolveAlone(widget: Widget, now: Instant): WidgetView? =
    resolve(Layout(detail = listOf(widget.withGridPlace(widget.gridPlace.copy(col = 0, row = 0)))), now).detail.singleOrNull()

private fun WidgetView.sceneDrawings(): Map<TileSize, Scene> = (state as? WidgetState.Shown)?.elements?.values
    ?.firstNotNullOfOrNull { it.element.scene }?.drawings.orEmpty()
    .mapNotNull { drawing -> drawing.scene?.let { drawing.size to it } }
    .toMap()

internal fun SampleElements.withTiles(made: List<MadeTile>, now: Instant): SampleElements = made.fold(this) { samples, tile ->
    val drawings = tile.drawings.map { (size, scene) -> SceneDrawing(cols = size.cols, rows = size.rows, scene = scene, observed_at = now.toWire()) }
    sceneElement(tile.look.tile, drawings)?.let { samples.withElement(it, now) } ?: samples
}

internal fun List<AskedTile>.besides(field: AskMiddle): List<AskedTile> {
    val planned = (field as? AskMiddle.Planned)?.request?.id
    return filterNot { it.tile == planned || it.tile == field.atWork?.id && !it.drawing }
}

internal class LeadCell(val key: String, val draw: @Composable (DpSize, Dp, Modifier) -> Unit)

/** The first group of the gallery: the requests that have no tile yet and the tiles that do. */
class YourTiles internal constructor(
    val own: EditorTiles,
    val made: List<MadeTile>,
    private val asked: List<AskedTile>,
    internal val onPlace: (MadeTile, TileDrop) -> Unit,
    internal val onAdd: (MadeTile) -> Unit,
    internal val slots: TileSlots? = null,
    internal val old: List<CustomTile> = emptyList(),
    internal val isAsked: (CustomTile) -> Boolean = { false },
    internal val onAgain: (CustomTile) -> Unit = {},
) {
    internal val hasCells: Boolean get() = made.isNotEmpty() || asked.isNotEmpty()
    internal val isEmpty: Boolean get() = !hasCells && old.isEmpty()

    internal fun lead(): List<LeadCell> = asked.map { one ->
        LeadCell(one.tile) { size, corner, modifier ->
            AskedCell(one, size, corner, own.goOn?.let { { it(one.tile) } }, { remove(one) }, modifier)
        }
    }

    private fun remove(asked: AskedTile) = if (asked.card) own.card.takeBack(asked.tile) else own.card.askToRemove(asked.tile, asked.wish.text)
}

@Composable
internal fun WithOldTiles(yours: YourTiles, only: GallerySection?, inPane: Boolean, grid: @Composable () -> Unit) = Column {
    grid()
    if (yours.old.isEmpty()) return@Column
    val inset = if (inPane) PaneGroupInset else GalleryPadding
    Column(Modifier.padding(horizontal = inset, vertical = GroupGap / 2)) {
        if (only == null && !yours.hasCells) GroupTitle(stringResource(Res.string.editor_values), MADE_ICON)
        OldTiles(yours.old, yours.isAsked, yours.onAgain)
    }
}

@Composable
internal fun rememberShownGallery(
    gallery: Gallery,
    tiles: EditorTiles?,
    onPlace: (MadeTile, TileDrop) -> Unit,
    openedAt: Instant,
    lift: TileLift,
    cardCell: Dp?,
    queue: ThumbnailQueue?,
    slots: TileSlots? = null,
): ShownGallery {
    val plain = rememberGallerySamples(gallery)
    val runner = LocalRunner.current
    val field = tiles?.field?.middle?.collectAsStateWithLifecycle()?.value ?: AskMiddle.Own
    val yours = tiles?.let {
        val asked = rememberAskedTiles(it.card.tiles, it.card.cards).besides(field)
        val view by it.card.tiles.view.collectAsStateWithLifecycle()
        val old = view.tiles.filter(CustomTile::old)
        val run by it.card.tiles.agentRun()
        val starter = it.field?.agents?.drawers?.collectAsStateWithLifecycle()?.value?.starter()
        val starting = it.field?.startingRequests?.collectAsStateWithLifecycle()?.value.orEmpty()
        val made = rememberMadeTiles(it.card.tiles).filterNot { one -> old.any { tile -> tile.id == one.look.tile } }
        YourTiles(
            it,
            made,
            asked,
            onPlace,
            slots = slots,
            old = old,
            isAsked = { tile -> tile.isAsked(run, tile.id in starting, starter != null) },
            onAgain = { tile ->
                it.field?.let { ask -> runner.runOnce("tile-again-${tile.id}", { ask.makeAgain(tile, starter?.id) }) }
            },
            onAdd = { one -> runner.runOnce("tile-place-${one.look.tile}", { it.card.place(one, approvedLines = emptyList()) }) },
        )
    }
    val made = yours?.made.orEmpty()
    val samples = remember(plain, made) { GallerySamples(plain.note, plain.elements.withTiles(made, openedAt)) }
    return ShownGallery(gallery, samples, lift, cardCell, yours?.takeUnless { it.isEmpty }, queue)
}

/** What was asked of a tile of the card gets on the card once it is drawn. */
@Composable
internal fun PlaceRemade(field: AskState, card: CardTiles, editing: CardEditing) {
    val ready by remember(field) { field.remade }.collectAsStateWithLifecycle(emptyList())
    val here = ready.askedOn(card.open())
    PlaceVersions(here.filterIsInstance<Remade.Version>(), field, card, editing)
    PlaceWidgets(here.filterIsInstance<Remade.Widget>(), field, card, editing)
    PlaceMadeAgain(card)
    ChooseForField(field, editing)
}

/** No [EditorEdit.Version]: Undo would put the old format back. */
@Composable
private fun PlaceMadeAgain(card: CardTiles) {
    val view by card.tiles.view.collectAsStateWithLifecycle()
    val run by card.tiles.agentRun()
    val runner = LocalRunner.current
    view.tiles.filter { it.remadeNotPlaced && it.wish.isOver(it.id, run as? TileRun.Drawing) }.forEach { one ->
        key(one.id) {
            LaunchedEffect(one.id) {
                runner.runOnce("tile-place-${one.id}", { card.putNewest(one.id) })
            }
        }
    }
}

@Composable
private fun ChooseForField(field: AskState, editing: CardEditing) {
    val tile = field.toChoose ?: return
    LaunchedEffect(tile) {
        val found = GridKind.entries.firstNotNullOfOrNull { grid ->
            editing.shown.widgets(grid).firstOrNull { it.ownTile == tile }?.let { grid to it.id }
        }
        if (found != null) {
            field.chose(null)
            editing.selection.activate(found.first)
            editing.selection.select(found.second)
        }
        field.chosenForField(tile)
    }
}

@Composable
private fun PlaceVersions(ready: List<Remade.Version>, field: AskState, card: CardTiles, editing: CardEditing) {
    val runner = LocalRunner.current
    ready.forEach { one ->
        key(one.tile) {
            LaunchedEffect(one) {
                runner.runOnce("tile-place-${one.tile}", {
                    val put = card.putNewest(one.tile)
                    if (put != null) editing.onEdit(EditorEdit.Version(put))
                    field.placed(one)
                })
            }
        }
    }
}

@Composable
private fun PlaceWidgets(ready: List<Remade.Widget>, field: AskState, card: CardTiles, editing: CardEditing) {
    if (ready.isEmpty()) return
    val made = rememberMadeTiles(card.tiles)
    val runner = LocalRunner.current
    ready.forEach { one ->
        val widget = (editing.shown.row + editing.shown.detail).firstOrNull { it.id == one.widget && it.remakable } ?: return@forEach
        val tile = made.firstOrNull { it.look.tile == one.tile } ?: return@forEach
        key(one.tile) {
            LaunchedEffect(one) {
                runner.runOnce("tile-place-${one.tile}", {
                    card.place(
                        MadeTile(tile.name, tile.look.copy(size = widget.tileSize), tile.drawings, art = tile.art),
                        approvedLines = emptyList(),
                        from = widget.id,
                        undoable = true,
                    )
                    field.placed(one)
                })
            }
        }
    }
}

/** Puts the tiles the Factory hands over on the card, lets go of the removed ones and asks before a removal. */
@Composable
internal fun OwnTilesOnCard(card: CardTiles, editing: CardEditing, opens: Boolean) {
    val arrival = card.arrival
    LaunchedEffect(arrival) {
        if (arrival == null) return@LaunchedEffect
        val taken = editing.receive(arrival, opens)
        if (!taken) card.wentBeside(arrival)
        card.arrived(arrival)
    }
    val removed = card.removed
    LaunchedEffect(removed) {
        if (removed == null) return@LaunchedEffect
        editing.deselect()
        card.left(removed)
    }
    val runner = LocalRunner.current
    card.removal?.let { asked ->
        val remove = { runner.runOnce("tile-remove-${asked.tile}", { card.remove(asked.tile) }) }
        RemoveTileDialog(asked.name, remove, card::keepTile)
    }
}
