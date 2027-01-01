package app.fresence.ui.editor.shell

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.tile.gridPlace
import app.fresence.ui.editor.BAR_STEPS
import app.fresence.ui.editor.CardEditing
import app.fresence.ui.editor.DrawnSamples
import app.fresence.ui.editor.EditorCard
import app.fresence.ui.editor.EditorDrag
import app.fresence.ui.editor.EditorEdit
import app.fresence.ui.editor.EditorEnv
import app.fresence.ui.editor.EditorFrame
import app.fresence.ui.editor.EditorOpening
import app.fresence.ui.editor.EditorSelection
import app.fresence.ui.editor.EditorStage
import app.fresence.ui.editor.GridSpreadPlan
import app.fresence.ui.editor.HoldPage
import app.fresence.ui.editor.PACKS_STEPS
import app.fresence.ui.editor.SampleElements
import app.fresence.ui.editor.SheetFingers
import app.fresence.ui.editor.UndoOffer
import app.fresence.ui.editor.fitted
import app.fresence.ui.editor.rememberDrawnSamples
import app.fresence.ui.editor.rememberEditorStage
import app.fresence.ui.editor.sampleElements
import app.fresence.ui.editor.widgets
import app.fresence.ui.editor.withPushed
import app.fresence.ui.rememberSpreadState
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.rememberHaptics
import fresence.content.v1.Layout
import fresence.content.v1.Widget
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import androidx.compose.runtime.State as ComposeState

@Stable
internal class CardPlace(val scroll: ScrollState) {
    var root by mutableStateOf<LayoutCoordinates?>(null)
    var grids by mutableStateOf<LayoutCoordinates?>(null)
    var gridWidth by mutableStateOf<Int?>(null)
    var height by mutableFloatStateOf(0f)
    val tiles = mutableStateMapOf<GridKind, Rect>()
    val fingers = SheetFingers()
}

@Stable
internal class CardArrival(plan: GridSpreadPlan, shown: ComposeState<Int>) {
    val grids = plan.spreads(shown)
    val bar = derivedStateOf { shown.value >= BAR_STEPS }
    val packs = derivedStateOf { shown.value >= plan.total + PACKS_STEPS }
    val firstRow = derivedStateOf { bar.value && grids.first().tiles(0) }
}

internal class EditorMoment(val clock: ComposeState<Instant>, val openedAt: Instant, val zone: TimeZone)

internal class EditorSamples(val sampled: SampleElements, val drawn: DrawnSamples)

/** What both shells of the editor share: the card, its selection and drag, and where the card stands. */
internal class EditorWork(
    val card: EditorCard,
    val env: EditorEnv,
    val frame: EditorFrame,
    val browsing: Browsing,
    val editing: CardEditing,
    val drag: EditorDrag,
    val stage: EditorStage,
    val place: CardPlace,
    val arrival: CardArrival,
    val moment: EditorMoment,
    val samples: EditorSamples,
    val canvases: EditorDrawn,
) {
    val shown: Layout get() = editing.shown
    val kind: GridKind = editing.kind
    val selection: EditorSelection = editing.selection
    val widgets: List<Widget> = shown.widgets(kind)
    val index: Int? = selection.selected?.let { id -> widgets.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
    val galleryOpen: Boolean = browsing.on && selection.pending == null
    val chosenPlace: Place? = index?.takeIf { selection.pending == null }?.let { widgets[it].gridPlace }
        ?: selection.cell?.let { (col, row) -> Place(col, 1, row, 1) }
        ?: selection.landed?.takeIf { galleryOpen }?.let { landed -> widgets.firstOrNull { it.id == landed }?.gridPlace }
    val tileChosen: Boolean = index != null && selection.pending == null && !galleryOpen
}

internal class Browsing(val on: Boolean, val set: (Boolean) -> Unit)

private val PushUndoWindow = 6.seconds

@Composable
private fun UndoLapse(undo: UndoOffer) {
    val timed = undo.timed ?: return
    val lapse by rememberUpdatedState(undo.lapse)
    LaunchedEffect(timed) {
        delay(PushUndoWindow)
        lapse(timed)
    }
}

@Composable
internal fun rememberEditorWork(
    card: EditorCard,
    env: EditorEnv,
    frame: EditorFrame,
    browsing: Browsing,
    onEdit: (EditorEdit) -> Unit,
    scope: Any,
    opening: EditorOpening,
): EditorWork {
    val shown = remember(card.layout) { card.layout.fitted() }
    val clock = LocalNow.current
    val openedAt = remember { Snapshot.withoutReadObservation { clock.value } }
    val sampled = remember(openedAt, card.pushed, card.device) { sampleElements(openedAt).withPushed(card.pushed, card.device, openedAt) }
    val drawn = rememberDrawnSamples(sampled, env, card.layout, card.placing, openedAt)
    val latestOnBrowsing by rememberUpdatedState(browsing.set)
    val selection = remember(scope, opening) { opening.selectionIn(shown) { latestOnBrowsing(it) } }
    val animations = rememberCoroutineScope()
    val stage = rememberEditorStage()
    val drag = remember(scope, opening) { EditorDrag(selection, animations, stage) }
    UndoLapse(frame.undo)
    val haptics = rememberHaptics()
    LaunchedEffect(drag) { drag.carryAcrossOnHover(haptics) }
    val scroll = rememberScrollState()
    val place = remember { CardPlace(scroll) }
    val arrival = rememberCardArrival(shown)
    HoldPage(arrival.firstRow)
    val editing = CardEditing(shown, card.commands, card.chessUser, selection.tab, selection, onEdit, card.pushed, card.weatherPlace) {
        env.own().newBatteryDevice
    }
    val moment = EditorMoment(clock, openedAt, LocalZone.current)
    val canvases = remember { EditorDrawn() }
    SideEffect {
        canvases.newer = drawn.made
        canvases.missing = drawn.missing
    }
    return EditorWork(card, env, frame, browsing, editing, drag, stage, place, arrival, moment, EditorSamples(sampled, drawn), canvases)
}

@Composable
private fun rememberCardArrival(shown: Layout): CardArrival {
    val plan = remember { GridSpreadPlan(GridKind.entries.map { shown.widgets(it).size }, lead = BAR_STEPS) }
    val parts = rememberSpreadState(plan.total + PACKS_STEPS)
    return remember { CardArrival(plan, parts) }
}
