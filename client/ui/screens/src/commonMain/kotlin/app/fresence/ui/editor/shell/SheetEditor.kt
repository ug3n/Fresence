package app.fresence.ui.editor.shell

import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.fresence.ui.editor.DragSource
import app.fresence.ui.editor.EditorPadding
import app.fresence.ui.editor.EditorPhase
import app.fresence.ui.editor.EditorSheet
import app.fresence.ui.editor.GridShift
import app.fresence.ui.editor.PackStrip
import app.fresence.ui.editor.PacksSlotHeight
import app.fresence.ui.editor.PhaseEvent
import app.fresence.ui.editor.SheetAnchors
import app.fresence.ui.editor.SheetCollapsed
import app.fresence.ui.editor.SheetContent
import app.fresence.ui.editor.SheetGap
import app.fresence.ui.editor.SheetGeometry
import app.fresence.ui.editor.SheetHeader
import app.fresence.ui.editor.SheetLayout
import app.fresence.ui.editor.SheetListEnd
import app.fresence.ui.editor.SheetMove
import app.fresence.ui.editor.SheetPicture
import app.fresence.ui.editor.SheetStop
import app.fresence.ui.editor.SheetStrip
import app.fresence.ui.editor.TopSlot
import app.fresence.ui.editor.height
import app.fresence.ui.editor.pan
import app.fresence.ui.editor.selectionBounds
import app.fresence.uikit.BackHandler
import app.fresence.uikit.FrameAction
import app.fresence.uikit.LayerBackHandler
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.NoticeAnchor
import app.fresence.uikit.rememberSettle
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

private val SheetPeekMin = 160.dp
private val SheetDragClearance = 40.dp
private val NoItems: LazyListScope.() -> Unit = {}

@Composable
internal fun SheetEditor(work: EditorWork, width: Dp) {
    val stage = work.stage
    val place = work.place
    val sheetState = stage.sheetState
    val gridsScroll = place.scroll
    val selection by rememberUpdatedState(work.selection)
    val drag by rememberUpdatedState(work.drag)
    val index = work.index
    val galleryOpen = work.galleryOpen
    val previewing = work.frame.previewing
    val dragging = drag.dragging
    val density = LocalDensity.current
    val frozen = stage.seen.takeIf { previewing }
    val selectedPlace = if (frozen != null) frozen.place else work.chosenPlace
    val tile = selectedPlace?.let { at ->
        place.tiles[work.kind]?.let { with(density) { selectionBounds(it, at).translate(0f, -gridsScroll.value.toFloat()) } }
    }
    var fit by remember { mutableStateOf<Float?>(null) }
    val strip = sheetStrip(work, tileOpen = frozen?.tileOpen ?: work.tileChosen)
    val geometry = with(density) {
        val peekMin = (SheetPeekMin + (strip?.let { it.lowest - SheetHeader } ?: 0.dp)).toPx()
        val anchors = SheetAnchors(stage.area, place.height, peekMin = peekMin, collapsed = (strip?.lowest ?: SheetCollapsed).toPx(), fit = fit)
        SheetGeometry(stage.area, place.height, tile, gap = SheetGap.toPx(), anchors)
    }
    SideEffect { sheetState.place(geometry.anchors) }
    val peekOpen = galleryOpen || selectedPlace != null
    var peek by remember(peekOpen) { mutableFloatStateOf(0f) }
    val shownShift = stage.shift
    val leavingPeek = remember(peekOpen) { shownShift.peek }
    val anchor = remember(selectedPlace, work.kind) { GridShift(shownShift.offset, shownShift.peek) }
    val settledHeight = sheetState.height(geometry.anchors)
    val settled = SheetLayout(
        shown = galleryOpen || tile != null,
        height = settledHeight,
        pan = geometry.pan(settledHeight, gridsScroll.value.toFloat(), anchor.offset, anchor.peek) ?: 0f,
    )
    LaunchedEffect(settled.shown) {
        if (!settled.shown) {
            sheetState.reset()
            fit = null
        }
    }
    val hold = drag.hold
    val sheet = hold?.let { SheetLayout(it.shown, it.height ?: settled.height, it.pan) } ?: settled
    val content = SheetContent(galleryOpen, work.kind, index, index?.let(work.widgets::get))
    val live = sheet.shown && !dragging && !previewing
    val picture = SheetPicture(work.chosenPlace, work.tileChosen, sheet, content, work.editing)
    val last = stage.seen.takeUnless { live } ?: picture
    SideEffect { stage.composed(picture, previewing, live, docked = true, restsOn = geometry.anchors.takeIf { hold == null }) }
    val shownSheet = if (hold != null) sheet else last.sheet
    val revealGoal = if (sheet.shown) 1f else 0f
    val carry = sheetState.carry
    LaunchedEffect(revealGoal) { carry.reveal(revealGoal) }
    val sheetVisible by remember(sheet.shown) { derivedStateOf { sheet.shown || carry.shown > 0f } }
    val drawnSheet = rememberSettle(shownSheet.place, Motion.panel(Offset.VisibilityThreshold))
    val swap = Triple(last.content, live, selectedPlace.takeIf { live })
    val move = remember { SheetMove(drawnSheet, swap) }
    val dragged = live && hold == null && sheetState.moving
    SideEffect { move.reconcile(shownSheet.place, swap, revealed = Snapshot.withoutReadObservation { carry.shown } > 0f, dragged) }
    val clearance = with(density) { SheetDragClearance.toPx() }
    val sheetMoving by rememberUpdatedState { sheetState.moving || drawnSheet.running || carry.moving }
    MarkFrames(FrameAction.EDITOR_SHEET) { sheetMoving() }
    val sheetHeight = { move.drawn.value.height }
    val pan = { move.drawn.value.pan * carry.shown }
    val peekRange = { geometry.peekRange(gridsScroll.value.toFloat(), pan(), sheetHeight(), anchor.peek) }
    val peekScroll = rememberScrollableState { dy ->
        val before = peek
        peek = (peek + dy).coerceIn(peekRange())
        peek - before
    }

    val nearSheet by rememberUpdatedState {
        val now = drag.phase as? EditorPhase.Carrying
        val y = drag.pointer.value?.let { stage.coords?.windowToLocal(it)?.y }
        val top = stage.area - sheet.height
        when {
            now == null || y == null || now.held.stop == null -> false
            now.source is DragSource.Catalog -> y < top
            else -> y > top - clearance
        }
    }
    val sinkUnderCarry by rememberUpdatedState {
        val to = geometry.carry(sheet.height, gridsScroll.value.toFloat(), shownShift.offset)
        if (to < sheet.height) {
            anchor.offset = shownShift.offset
            anchor.peek = shownShift.peek
            drag.step(PhaseEvent.NearSheet(to))
            move.settle(Offset(to, sheet.pan), move.drawn.velocity)
        }
    }
    val carrying = drag.carrying
    LaunchedEffect(carrying) {
        if (!carrying) return@LaunchedEffect
        snapshotFlow { nearSheet() }.first { it }
        sinkUnderCarry()
    }

    val sheetOpen = settled.shown
    BackHandler(!sheetOpen && (index != null || selection.cell != null || selection.pending != null)) { selection.select(null) }
    BackHandler(!sheetOpen && galleryOpen, onBack = selection::closeGallery)
    SideEffect { if (sheetOpen) carry.keep() }
    LayerBackHandler(
        carry.back,
        open = sheetOpen,
        travel = { carry.travel },
        action = FrameAction.EDITOR_SHEET,
        onCommit = { _, _ -> if (galleryOpen) selection.closeGallery() else selection.select(null) },
    )
    CarryBack(work)
    val items = rememberPanelItems(work, last.content, if (live) work.editing else last.editing.inert(), galleryShown = last.content.gallery, queue = null)
    val room = with(density) { geometry.anchors.open.toDp() } - (strip?.header ?: SheetHeader) - SheetListEnd - (strip?.barBelow ?: 0.dp)
    val sheetItems: LazyListScope.() -> Unit = { with(items) { sheet(room) } }
    EditorRoot(work, items.samples) {
        Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
            CardColumn(work, width) {
                Column(
                    Modifier
                        .offset {
                            val shownPeek = when {
                                hold != null -> hold.peek
                                peekOpen -> peek.coerceIn(peekRange())
                                else -> leavingPeek * carry.shown
                            }
                            shownShift.offset = sheet.pan + shownPeek
                            shownShift.peek = shownPeek
                            IntOffset(0, -(pan() + shownPeek).roundToInt())
                        }
                        .scrollable(peekScroll, Orientation.Vertical, enabled = sheet.shown && !dragging, reverseDirection = true)
                        .verticalScroll(gridsScroll, enabled = !sheet.shown && !dragging)
                        .padding(bottom = strip?.rest ?: 0.dp)
                        .gridsPlaced(place),
                ) {
                    work.frame.top?.let { TopSlot(work.arrival.bar) { it(false) } }
                    work.frame.header?.let { Box(Modifier.padding(horizontal = EditorPadding)) { it() } }
                    Column(Modifier.padding(horizontal = EditorPadding)) {
                        EditorGrids(work)
                        ReplaceOffer(work)
                    }
                }
                if (sheetVisible || strip != null) {
                    NoticeAnchor(
                        Modifier.align(Alignment.BottomCenter).graphicsLayer {
                            carry.travel = size.height - (strip?.rest ?: 0.dp).toPx()
                            translationY = (1 - carry.shown) * carry.travel
                        },
                    ) {
                        EditorSheet(
                            { with(density) { sheetHeight().toDp() }.coerceAtLeast(strip?.lowest ?: 0.dp) },
                            sheet.height <= geometry.anchors.collapsed + 1f,
                            items.title,
                            sheetState,
                            live,
                            onDismiss = { selection.select(null) },
                            fingers = place.fingers,
                            pushedOut = work.frame.undo.pill,
                            onUndoPush = work.frame.undo.take,
                            onFit = { if (sheetVisible && sheetState.stop != SheetStop.Tall) fit = it },
                            strip = strip,
                            shown = sheetVisible,
                            content = if (sheetVisible) sheetItems else NoItems,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun sheetStrip(work: EditorWork, tileOpen: Boolean): SheetStrip? {
    val density = LocalDensity.current
    val height = remember { mutableStateOf(PacksSlotHeight) }
    val compact = animateFloatAsState(if (tileOpen) 1f else 0f, Motion.panel(Motion.RestFraction))
    val compactShown = { compact.value.coerceIn(0f, 1f) }
    val pushedOut = work.frame.undo.pill
    val undoRoom = animateFloatAsState(
        if (pushedOut != null) 1f else 0f,
        if (pushedOut != null) Motion.panel(Motion.RestFraction) else Motion.afterSwapOut(Motion.panel(Motion.RestFraction)),
    )
    val frame = work.frame
    val open = frame.onPacks ?: return null
    val selection by rememberUpdatedState(work.selection)
    return SheetStrip(height, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(), tileOpen, compactShown) {
        PackStrip(
            work.arrival.packs,
            frame.quick,
            onPacks = open,
            onQuickPick = { selection.select(null) },
            frame.ownCard,
            frame.onUseMain,
            compactShown,
            undoRoom::value,
            Modifier.onSizeChanged { height.value = with(density) { it.height.toDp() } },
        )
    }
}
