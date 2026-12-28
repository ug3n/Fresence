package app.fresence.ui.editor

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.fitsIn
import app.fresence.card.geometry.size
import app.fresence.card.tile.ValueShape
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import app.fresence.card.tile.source
import app.fresence.card.tile.withGridPlace
import app.fresence.model.PUSHED_PREFIX
import app.fresence.ui.factory.MadeTile
import app.fresence.ui.factory.TileArrival
import app.fresence.ui.factory.TileDrop
import app.fresence.ui.factory.remakable
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.SceneTile
import fresence.content.v1.TextTile
import fresence.content.v1.TileShape
import fresence.content.v1.Value
import fresence.content.v1.WeatherPlace
import fresence.content.v1.Widget
import fresence.local.v1.Command
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

internal class Addition(
    val kind: WidgetKind,
    val source: String?,
    val label: String?,
    val open: Boolean,
    val icon: String? = null,
    val command: Command? = null,
    val note: String? = null,
    val measure: MeasureTile? = null,
    val shape: ValueShape = builtinShape(source),
    val device: okio.ByteString? = null,
)

internal class Restyle(val index: Int, val widgets: List<Widget>) {
    val place: Place get() = widgets[index].gridPlace
}

private val Widget.variant get() = TileVariant(forms.firstOrNull(), gridPlace.size, source)

private fun Widget.holds(type: WidgetKind, source: String?) =
    kind == type && (type != WidgetKind.MEASURE || this.source == source) && (type != WidgetKind.SCENE || scene?.ref?.element == source)

private fun Place.overlapWith(o: Place): Int =
    maxOf(0, minOf(col + cols, o.col + o.cols) - maxOf(col, o.col)) * maxOf(0, minOf(row + rows, o.row + o.rows) - maxOf(row, o.row))

private fun Widget.restyled(form: Form?, shape: TileShape?): Widget =
    copy(forms = listOfNotNull(form), shape = shape ?: this.shape.takeIf { it != TileShape.TILE_SHAPE_HEART } ?: TileShape.TILE_SHAPE_UNSPECIFIED)
        .withOfferedShape()

private fun Widget.drawnBy(program: ElementRef): Widget {
    val kept = if (scene != null) this else Widget(id = id, place = place)
    return kept.copy(scene = SceneTile(ref = program))
}

internal class PendingAddition(val kind: GridKind, val addition: Addition, val variant: TileVariant)

private val PushUndoWindow = 6.seconds

@Stable
internal class EditorSelection(firstTab: GridKind, first: String? = null, private val onBrowsing: (Boolean) -> Unit) {
    var tab by mutableStateOf(firstTab)
        private set
    var selected by mutableStateOf(first)
        private set
    var cell by mutableStateOf<Pair<Int, Int>?>(null)
        private set
    var pending by mutableStateOf<PendingAddition?>(null)
        private set
    var landed by mutableStateOf<String?>(null)
        private set
    var pushedOut by mutableStateOf<PushedOut?>(null)
        private set

    fun select(next: String?) {
        selected = next
        cell = null
        pending = null
        landed = null
        onBrowsing(false)
    }

    fun activate(next: GridKind) {
        if (next == tab) return
        tab = next
        select(null)
    }

    fun aim(grid: GridKind, at: Pair<Int, Int>?) {
        tab = grid
        cell = at
    }

    fun replace(grid: GridKind, id: String?) {
        tab = grid
        cell = null
        pending = null
        if (id != null) selected = id
    }

    fun awaitRoom(addition: PendingAddition) {
        select(null)
        pending = addition
    }

    fun cancelPending() {
        pending = null
    }

    fun land(id: String?) {
        onBrowsing(true)
        landed = id
    }

    fun offerUndo(removed: PushedOut) {
        pushedOut = removed
    }

    fun closeUndo() {
        pushedOut = null
    }

    suspend fun closeUndoInTime() {
        delay(PushUndoWindow)
        closeUndo()
    }

    fun undo() {
        val removed = pushedOut ?: return
        closeUndo()
        removed.undo()
    }

    fun closeGallery() {
        onBrowsing(false)
        cell = null
        landed = null
    }
}

internal class CardEditing(
    val shown: Layout,
    val commands: List<Command>,
    val chessUser: String,
    val kind: GridKind,
    val selection: EditorSelection,
    val onEdit: (EditorEdit) -> Unit,
    val pushed: Map<String, Value> = emptyMap(),
    val weatherPlace: WeatherPlace? = null,
    private val device: () -> okio.ByteString?,
) {
    fun edit(after: Layout) = onEdit(EditorEdit.Tiles(shown, after))

    fun editGrid(grid: GridKind, next: List<Widget>) = edit(shown.withWidgets(grid, next))

    fun remove(grid: GridKind, index: Int) {
        val before = shown
        val tiles = before.widgets(grid)
        val removed = tiles.getOrNull(index)?.id ?: return
        val after = before.withWidgets(grid, tiles.removed(index))
        edit(after)
        selection.select(null)
        selection.offerUndo(
            PushedOut(1) {
                onEdit(EditorEdit.Tiles(after, before))
                selection.activate(grid)
                selection.select(removed)
            },
        )
    }

    fun placeTiles(grid: GridKind, next: List<Widget>) {
        val before = shown
        val after = before.withWidgets(grid, next)
        edit(after)
        if (after == before) return
        val chosen = selection.selected
        val was = before.widgets(grid).firstOrNull { it.id == chosen }?.gridPlace?.size
        val now = next.firstOrNull { it.id == chosen }?.gridPlace?.size
        val change = if (was == now) PlacedChange.MOVED else PlacedChange.RESIZED
        selection.offerUndo(PushedOut(0, change) { onEdit(EditorEdit.Tiles(after, before)) })
    }

    fun editCommands(next: List<Command>) = onEdit(EditorEdit.Commands(next))

    fun inert() = CardEditing(shown, commands, chessUser, kind, selection, {}, pushed, weatherPlace, device)

    fun shapeOf(source: String): ValueShape = pushed[source.removePrefix(PUSHED_PREFIX)]?.takeIf { source.startsWith(PUSHED_PREFIX) }?.shape
        ?: builtinShape(source)

    fun fitting(type: WidgetKind, variant: TileVariant, into: Int?, k: GridKind, shape: ValueShape = builtinShape(variant.source)): TileVariant? =
        fittingIn(shown, type, variant, into, k, selection.cell, shape)

    fun add(addition: Addition, variant: TileVariant, into: Int?, k: GridKind, makeRoom: Boolean = false, id: String = newTileId()): String? =
        buildPut(PutContext(shown, commands, device()), addition, variant, into, k, selection.cell, makeRoom, id)
            ?.also { added(it, addition, into, k) }
            ?.id

    private fun added(plan: DropPlan, addition: Addition, into: Int?, k: GridKind, write: () -> Unit = { edit(plan.layout) }) {
        write()
        val opened = plan.id.takeIf { addition.open }
        if (into != null) {
            selection.replace(k, opened)
        } else {
            selection.aim(k, null)
            selection.select(opened)
        }
        if (addition.command != null) editCommands(plan.commands)
        if (plan.pushed.isNotEmpty()) {
            val before = shown
            val after = plan.layout
            selection.offerUndo(PushedOut(plan.pushed.size) { onEdit(EditorEdit.Tiles(after, before)) })
        }
    }

    fun offer(addition: Addition, variant: TileVariant, k: GridKind = kind) {
        if (fitting(addition.kind, variant, null, k, addition.shape) != null) {
            add(addition, variant, null, k)
            return
        }
        selection.awaitRoom(PendingAddition(k, addition, variant))
    }

    fun offerAt(addition: Addition, variant: TileVariant, at: TileDrop?) {
        if (at == null) return offer(addition, variant)
        dropAt(addition, variant, at) { _, plan -> edit(plan.layout) }
    }

    /** A tile of the user's own goes on the card at once; the card is what waits for the account to take it. */
    fun placeOwn(made: MadeTile, at: TileDrop) {
        val ref = made.ref ?: return
        val addition = Addition(WidgetKind.SCENE, ref.element, null, open = false, device = ref.device)
        val variant = TileVariant(null, GridSize(made.look.size.cols, made.look.size.rows), ref.element)
        dropAt(addition, variant, at) { placed, _ -> onEdit(EditorEdit.Place(addition, placed, at, made)) }
    }

    private fun dropAt(addition: Addition, variant: TileVariant, at: TileDrop, write: (placed: TileVariant, plan: DropPlan) -> Unit) {
        val placed = variantIn(PendingAddition(kind, addition, variant), at.grid)
        val plan = putAt(PutContext(shown, commands, device()), addition, placed, at)
        if (plan?.restyled != null) {
            write(placed, plan)
            selection.replace(at.grid, null)
        } else {
            selection.aim(at.grid, at.col to at.row)
            if (plan != null) added(plan, addition, null, at.grid) { write(placed, plan) }
        }
        if (!addition.open) selection.land(plan?.id)
    }

    fun planAt(offered: Widget, shape: ValueShape, k: GridKind, col: Int, row: Int): DropPlan? {
        restyleAt(offered, k, col, row)?.let { return restyledPlan(shown, commands, k, it) }
        val own = offered.scene?.ref
        val source = own?.element ?: offered.source
        val addition = Addition(offered.kind, source, offered.label, open = false, shape = shape, device = own?.device)
        val variant = variantIn(PendingAddition(kind, addition, TileVariant(offered.forms.firstOrNull(), offered.gridPlace.size, source)), k)
        return buildPut(PutContext(shown, commands, device()), addition, variant, null, k, col to row, makeRoom = true, offered.id)
    }

    fun restyleAt(offered: Widget, k: GridKind, col: Int, row: Int): Restyle? {
        val source = offered.scene?.ref?.element ?: offered.source
        val variant = variantIn(PendingAddition(kind, Addition(offered.kind, source, null, open = false), offered.variant), k)
        return restyleOf(shown, offered.kind, source, variant, k, col, row)
    }

    fun receive(arrival: TileArrival, opens: Boolean = true) {
        val source = arrival.ref.element
        val size = GridSize(arrival.size.cols, arrival.size.rows)
        val before = shown
        if (arrival.from != null && update(arrival.from, arrival.ref, size)) {
            if (arrival.undoable) selection.offerUndo(PushedOut(0, PlacedChange.REMADE) { onEdit(EditorEdit.Tiles(shown, before)) })
            return
        }
        val addition = Addition(WidgetKind.SCENE, source, null, open = opens, device = arrival.ref.device)
        val variant = TileVariant(null, size, source)
        offer(addition, variant, if (size.rows > 1) GridKind.DETAIL else kind)
    }

    /** The widgets of a tile draw from where its version on the card does. */
    fun rebind(ref: ElementRef) {
        val after = GridKind.entries.fold(shown) { layout, grid ->
            layout.withWidgets(grid, layout.widgets(grid).map { if (it.scene?.ref?.element == ref.element) it.drawnBy(ref) else it })
        }
        if (after != shown) edit(after)
    }

    /** Closes what is open on the card, for a widget that has left it. */
    fun deselect() = selection.select(null)

    private fun update(from: String, ref: ElementRef, size: GridSize): Boolean {
        for (grid in GridKind.entries) {
            val list = shown.widgets(grid)
            val index = list.indexOfFirst { it.id == from && (it.remakable || it.scene?.ref?.element == ref.element) }
            if (index < 0) continue
            val next = list.resized(index, size, grid) ?: list
            editGrid(grid, next.mapIndexed { i, w -> if (i == index) w.drawnBy(ref) else w })
            selection.activate(grid)
            selection.select(from)
            return true
        }
        return false
    }

    fun variantIn(p: PendingAddition, k: GridKind): TileVariant {
        if (k == p.kind) return p.variant
        val a = p.addition
        if (a.kind == WidgetKind.SCENE) return p.variant.within(a.kind, k) ?: p.variant
        return offeredVariants(a.kind, formsOffered(a.kind, a.source, a.shape), k, a.source).firstOrNull { it.form == p.variant.form } ?: p.variant
    }
}

internal sealed interface DragSource {
    class Catalog(val addition: Addition, val variant: TileVariant, val id: String = newTileId()) : DragSource

    class Placed(val from: GridKind, val id: String) : DragSource
}

internal class DropPlan(
    val grid: GridKind,
    val lands: Place,
    val layout: Layout,
    val preview: Layout,
    val pushed: List<String>,
    val id: String,
    val variant: TileVariant?,
    val commands: List<Command>,
    val restyled: String? = null,
)

internal class PutContext(val shown: Layout, val commands: List<Command>, val device: okio.ByteString?)

private fun restyleOf(shown: Layout, type: WidgetKind, source: String?, variant: TileVariant, k: GridKind, col: Int, row: Int): Restyle? {
    val list = shown.widgets(k)
    val drop = Place(col = col, cols = variant.size.cols, row = row, rows = variant.size.rows)
    val index = list.indices.filter { list[it].holds(type, source) }.maxByOrNull { list[it].gridPlace.overlapWith(drop) }
        ?.takeIf { list[it].gridPlace.overlapWith(drop) > 0 } ?: return null
    val (form, size) = fittingIn(shown, type, variant, index, k, null, builtinShape(variant.source)) ?: return null
    val next = list.resized(index, size, k) ?: return null
    return Restyle(index, next.mapIndexed { i, w -> if (i == index) w.restyled(form, variant.shape) else w })
}

private fun restyledPlan(shown: Layout, commands: List<Command>, k: GridKind, restyle: Restyle): DropPlan {
    val layout = shown.withWidgets(k, restyle.widgets)
    val tile = restyle.widgets[restyle.index]
    return DropPlan(k, tile.gridPlace, layout, layout, emptyList(), tile.id, null, commands, restyled = tile.id)
}

/** A drop from outside the grid: it restyles the twin it lands on, or adds the tile and makes room for it. */
internal fun putAt(put: PutContext, addition: Addition, variant: TileVariant, at: TileDrop): DropPlan? =
    restyleOf(put.shown, addition.kind, addition.source, variant, at.grid, at.col, at.row)
        ?.let { restyledPlan(put.shown, put.commands, at.grid, it) }
        ?: buildPut(put, addition, variant, null, at.grid, at.col to at.row, makeRoom = true, at.id ?: newTileId())

internal fun dropPlan(
    shown: Layout,
    source: DragSource,
    over: GridKind,
    cell: Pair<Int, Int>,
    commands: List<Command> = emptyList(),
    device: okio.ByteString? = null,
): DropPlan? = when (source) {
    is DragSource.Catalog -> buildPut(PutContext(shown, commands, device), source.addition, source.variant, null, over, cell, makeRoom = true, source.id)
    is DragSource.Placed -> placedPlan(shown, source, over, cell, commands)
}

private fun placedPlan(shown: Layout, source: DragSource.Placed, over: GridKind, cell: Pair<Int, Int>, commands: List<Command>): DropPlan? {
    val from = shown.widgets(source.from)
    val index = from.indexOfFirst { it.id == source.id }.takeIf { it >= 0 } ?: return null
    val tile = from[index].gridPlace
    val place = tile.copy(col = cell.first, row = cell.second, rows = tile.rows.coerceAtMost(over.rows))
    if (source.from == over) {
        val next = from.moveOrSwap(index, place.col, place.row, over) ?: return null
        val layout = shown.withWidgets(over, next)
        return DropPlan(over, next.first { it.id == source.id }.gridPlace, layout, layout, emptyList(), source.id, null, commands)
    }
    val result = from.carriedAcross(index, shown.widgets(over), place, source.from, over) ?: return null
    val layout = shown.withWidgets(source.from, result.source).withWidgets(over, result.target)
    return DropPlan(over, place, layout, layout, emptyList(), source.id, null, commands)
}

private fun Addition.finishing(commands: List<Command>): (Widget) -> Widget? = { tile ->
    when {
        measure != null -> tile.copy(measure = measure)
        note != null -> tile.asNote(note)
        else -> tile.pointedAtCommandIn(commands)
    }
}

private fun Addition.commandsAfter(commands: List<Command>): List<Command> =
    command?.let { created -> commands.filterNot { it.id == created.id } + created } ?: commands

private fun replacePlan(put: PutContext, addition: Addition, variant: TileVariant, into: Int, k: GridKind, cell: Pair<Int, Int>?): DropPlan? {
    val next = addition.commandsAfter(put.commands)
    val list = put.shown.widgets(k)
    val (form, size) = fittingIn(put.shown, addition.kind, variant, into, k, cell, addition.shape) ?: return null
    val widgets = list
        .mapIndexed { i, w ->
            if (i != into) return@mapIndexed w
            val data = w.withData(addition.kind, addition.source, addition.shape, addition.label, addition.device ?: put.device) ?: return null
            val icon = addition.icon ?: newTileIcon(addition.kind, addition.source) ?: w.icon
            addition.finishing(next)(data.copy(forms = listOfNotNull(form), icon = icon).withComputerParts(size.cols)) ?: return null
        }
        .resized(into, size, k) ?: return null
    val layout = put.shown.withWidgets(k, widgets)
    val placed = widgets[into]
    return DropPlan(k, placed.gridPlace, layout, layout, emptyList(), placed.id, TileVariant(form, size, addition.source), next)
}

internal fun buildPut(
    put: PutContext,
    addition: Addition,
    variant: TileVariant,
    into: Int?,
    k: GridKind,
    cell: Pair<Int, Int>?,
    makeRoom: Boolean,
    id: String = newTileId(),
): DropPlan? {
    if (into != null) return replacePlan(put, addition, variant, into, k, cell)
    val next = addition.commandsAfter(put.commands)
    val landing = landing(addition.kind, variant, put.shown.widgets(k), k, cell, addition.shape, makeRoom) ?: return null
    val widget = newTile(addition.kind, addition.source, addition.shape, addition.label, addition.device ?: put.device)?.copy(id = id)
        ?.copy(forms = listOfNotNull(landing.variant.form), icon = (addition.icon ?: newTileIcon(addition.kind, addition.source)).orEmpty())
        ?.withGridPlace(landing.placement.place)
        ?.withComputerParts(landing.variant.size.cols)
        ?.let(addition.finishing(next)) ?: return null
    val preview = landing.placement.widgets + widget
    val pushed = preview.filter { !it.gridPlace.fitsIn(k) }.map { it.id }
    val committed = put.shown.withWidgets(k, preview.withoutPushedOut(k))
    return DropPlan(k, landing.placement.place, committed, put.shown.withWidgets(k, preview), pushed, id, landing.variant, next)
}

internal fun fittingIn(shown: Layout, type: WidgetKind, variant: TileVariant, into: Int?, k: GridKind, cell: Pair<Int, Int>?, shape: ValueShape): TileVariant? {
    val list = shown.widgets(k)
    if (into == null) return landing(type, variant, list, k, cell, shape)?.variant
    if (list[into].unknownFields.size > 0) return null
    return fallbackVariants(type, variant, k, shape).firstOrNull { list.resized(into, it.size, k) != null }
}

internal fun Layout.firstGridWithRoom(): GridKind =
    GridKind.entries.firstOrNull { k -> landing(WidgetKind.MEASURE, TileVariant(null, GridSize(1, 1)), widgets(k), k, null, builtinShape(null)) != null }
        ?: GridKind.ROW

internal fun Widget.asNote(text: String): Widget? = withKind(WidgetKind.TEXT)?.copy(forms = emptyList(), text = TextTile(text = text))

internal fun Widget.pointedAtCommandIn(commands: List<Command>): Widget {
    val tile = measure ?: return this
    val ref = tile.ref ?: return this
    return if (commands.any { it.id == ref.element }) copy(measure = tile.copy(ref = ref.copy(element = commandRef(ref.element)))) else this
}
