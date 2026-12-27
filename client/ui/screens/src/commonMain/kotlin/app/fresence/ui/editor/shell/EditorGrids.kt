package app.fresence.ui.editor.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.ui.editor.Carried
import app.fresence.ui.editor.Flying
import app.fresence.ui.editor.GRID_TAG
import app.fresence.ui.editor.GridCarry
import app.fresence.ui.editor.GridEditor
import app.fresence.ui.editor.GridEvents
import app.fresence.ui.editor.GridFrame
import app.fresence.ui.editor.GridLook
import app.fresence.ui.editor.GridTiles
import app.fresence.ui.editor.ReplacePrompt
import app.fresence.ui.editor.VisibleBounds
import app.fresence.ui.editor.carryPlan
import app.fresence.ui.editor.laidInWindow
import app.fresence.ui.editor.widgets
import app.fresence.ui.editor.withWidgets
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.editor_replace_pick
import app.fresence.ui.resources.editor_replace_pick_desktop
import app.fresence.uikit.Disclosed
import org.jetbrains.compose.resources.stringResource

private val DetailGap = 8.dp
internal val BelowGridsGap = 8.dp

@Composable
internal fun EditorGrids(work: EditorWork, modifier: Modifier = Modifier) = Column(modifier) {
    EditorGrid(work, GridKind.ROW)
    EditorGrid(work, GridKind.DETAIL, Modifier.padding(top = DetailGap))
}

@Composable
internal fun ReplaceOffer(work: EditorWork, modifier: Modifier = Modifier) {
    val selection = work.selection
    Disclosed(selection.pending, modifier, gap = BelowGridsGap) {
        val pick = if (work.env.platform.hasHover) Res.string.editor_replace_pick_desktop else Res.string.editor_replace_pick
        ReplacePrompt(stringResource(pick)) { selection.cancelPending() }
    }
}

@Composable
private fun EditorGrid(work: EditorWork, k: GridKind, modifier: Modifier = Modifier) {
    val shown = work.shown
    val place = work.place
    val stage = work.stage
    val gridsScroll = place.scroll
    val editing = work.editing
    val onBrowsing = work.browsing.set
    val previewing = work.frame.previewing
    val selection by rememberUpdatedState(work.selection)
    val drag by rememberUpdatedState(work.drag)
    val active = k == work.kind
    GridEditor(
        modifier = modifier.testTag("$GRID_TAG:$k").onGloballyPositioned { coords ->
            stage.gridFrames.putChanged(k, GridFrame(laid = coords.laidInWindow(), visible = VisibleBounds(coords.boundsInWindow())))
            place.gridWidth = coords.size.width
            place.grids?.let { place.tiles.putChanged(k, it.localBoundingBoxOf(coords, clipBounds = false)) }
        },
        tiles = GridTiles(
            widgets = shown.widgets(k),
            kind = k,
            selected = selection.selected.takeIf { active && !previewing },
            target = selection.cell.takeIf { active },
            replaceable = selection.pending?.let { p ->
                { i -> editing.fitting(p.addition.kind, editing.variantIn(p, k), i, k, p.addition.shape) != null }
            },
            errors = work.card.problems.filter { it.grid == k }.mapNotNull { problem ->
                if (problem.key == null) problem.index else shown.widgets(k).indexOfFirst { it.id == problem.key }.takeIf { it >= 0 }
            }.toSet(),
        ),
        look = GridLook(
            samples = work.samples.drawn,
            spread = work.arrival.grids[k.ordinal],
            contentScroll = { gridsScroll.value },
        ),
        carry = GridCarry(
            carried = work.carriedOver(k),
            flying = Flying(drag.flights.mapNotNull { it.landing?.slot }.filter { (grid) -> grid == k }.map { (_, id) -> id }.toSet(), drag.faces),
            held = drag.heldId,
        ),
        events = GridEvents(
            onReplace = { i -> selection.pending?.let { editing.add(it.addition, editing.variantIn(it, k), i, k) } },
            onSelect = {
                selection.activate(k)
                selection.select(it)
            },
            onChange = { editing.placeTiles(k, it) },
            onRestore = { tiles -> editing.edit(shown.withWidgets(k, tiles)) },
            onPushedOut = selection::offerUndo,
            onRemove = { editing.remove(k, it) },
            onEmptyCell = { col, row ->
                val waiting = selection.pending
                val next = (col to row).takeIf { !active || it != selection.cell }
                selection.activate(k)
                selection.select(null)
                selection.aim(k, next)
                if (waiting != null) editing.offer(waiting.addition, editing.variantIn(waiting, k), k) else onBrowsing(next != null)
            },
            onMoving = { id, on ->
                if (on) selection.activate(k)
                drag.moved(id, k, drag.pointer.value, on)
            },
            onResizing = { id, edge -> drag.resized(edge, id) },
            releasedOverSheet = drag::releasedOverSheet,
            onCarryTarget = { at, plan, made -> drag.over(k, at, plan, made) },
        ),
    )
}

private fun EditorWork.carriedOver(k: GridKind): Carried? = drag.across?.let { c ->
    Carried(
        shown.widgets(c.from).first { it.id == c.id },
        c.id.takeIf { c.from == k },
        landing = k == kind,
        base = shown,
        plan = { shown.carryPlan(c, k, it.col to it.row) },
        covered = drag::overSheet,
        pointer = { drag.pointer.value },
    )
} ?: drag.fetch?.takeIf { drag.fetchOver == k }?.let { f ->
    Carried(
        f.widget,
        null,
        landing = true,
        base = shown,
        plan = { editing.planAt(f.widget, f.shape, k, it.col, it.row) },
        drawn = false,
        pointer = { drag.pointer.value?.let(f::center) },
    )
}

private fun <K, V> MutableMap<K, V>.putChanged(key: K, value: V) {
    if (get(key) != value) put(key, value)
}
