package app.fresence.ui.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.offset
import app.fresence.card.geometry.GridKind
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.editor_sheet_collapse
import app.fresence.ui.resources.editor_sheet_expand
import app.fresence.ui.resources.push_out_removed
import app.fresence.ui.resources.settings_widgets
import app.fresence.ui.resources.tile_moved
import app.fresence.ui.resources.tile_remade
import app.fresence.ui.resources.tile_resized
import app.fresence.uikit.FilledTonalIconButton
import app.fresence.uikit.FingerDrag
import app.fresence.uikit.SheetHandle
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.fixedHeight
import app.fresence.uikit.onTap
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.SettleOffset
import app.fresence.uikit.theme.dockedSheetSurface
import fresence.content.v1.Widget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

internal val SheetItemGap = 12.dp
private val SheetCacheAhead = 480.dp
internal val SheetCollapsed = 48.dp
internal val SheetHeader = 28.dp
internal val SheetListEnd = 16.dp
private val SheetHandlePad = 12.dp
private val StripPad = 8.dp
private val StripTop = 18.dp
private val StripEnd = 10.dp
private val CompactTop = 9.dp
private val CompactHeader = 52.dp
private val StripHandlePad = 6.dp
private val SheetShadow = 6.dp
private val SheetFlingSpeedPerSecond = 125.dp

internal data class SheetLayout(val shown: Boolean, val height: Float, val pan: Float) {
    val place get() = Offset(height, pan)
}

internal val Offset.height get() = x

internal val Offset.pan get() = y

internal class SheetMove(val drawn: SettleOffset, private var swap: Any) {
    fun settle(place: Offset, velocity: Offset) = drawn.settle(place, velocity)

    fun reconcile(place: Offset, swap: Any, revealed: Boolean, dragged: Boolean) {
        if (swap != this.swap) {
            this.swap = swap
            if (revealed && !dragged) drawn.settle(place) else drawn.follow(place)
            return
        }
        if (place == drawn.target) return
        if (drawn.running && !dragged) drawn.settle(place) else drawn.follow(place)
    }
}

internal class GridShift(var offset: Float = 0f, var peek: Float = 0f)

internal data class SheetContent(val gallery: Boolean, val kind: GridKind, val index: Int?, val widget: Widget?)

internal class SheetPage(
    val title: String?,
    val close: () -> Unit,
    val items: LazyListScope.() -> Unit,
    val pinned: (@Composable () -> Unit)? = null,
    val wholeRow: (() -> Int?)? = null,
)

private val NoItems: LazyListScope.() -> Unit = {}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun EditorSheet(
    height: () -> Dp,
    collapsed: Boolean,
    page: SheetPage,
    state: EditorSheetState,
    live: Boolean,
    fingers: SheetFingers,
    lists: SheetLists,
    modifier: Modifier = Modifier,
    pushedOut: PushedOut? = null,
    onUndoPush: () -> Unit = {},
    strip: SheetStrip? = null,
    shown: Boolean = true,
) {
    val shownList = rememberShownList(lists, paged = page.pinned != null)
    val list = shownList.state
    val latestList by rememberUpdatedState(list)
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val density = LocalDensity.current
    val latestLive by rememberUpdatedState(live)
    val latestDismiss by rememberUpdatedState(page.close)
    val down = { dy: Float -> if (dy > 0) focus.clearFocus() }
    val still = rememberStillUnderPress()
    val listTouch = remember(state, list, density, still) { SheetListTouch(state, list, density, scope, still, { latestDismiss() }, down) }
    val headerHeight = { strip?.drawnHeader() ?: SheetHeader }
    val header by rememberUpdatedState(with(density) { (strip?.header ?: SheetHeader).roundToPx() })
    FitToList(state, shownList, page.wholeRow, shown, above = { header + shownList.pinned })
    Box(
        modifier.fillMaxWidth().fixedHeight(height).then(sheetPane(page.title, shown))
            .fingers(fingers, TouchSite.Sheet) {
                scope.launch(start = CoroutineStart.UNDISPATCHED) { latestList.stopScroll() }
            }
            .onTap(Unit) { },
    ) {
        Surface(
            Modifier.fillMaxSize(),
            shape = BottomSheetDefaults.ExpandedShape,
            color = MaterialTheme.colorScheme.dockedSheetSurface,
            tonalElevation = BottomSheetDefaults.Elevation,
            shadowElevation = SheetShadow,
        ) {
            CompositionLocalProvider(LocalBringIntoViewSpec provides still) {
                Column(Modifier.below(headerHeight)) {
                    Box(Modifier.fillMaxWidth().onSizeChanged { shownList.pinned = it.height }) { page.pinned?.invoke() }
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth().fingers(fingers, TouchSite.ItemList) { if (latestLive) state.catchFlight() }
                            .then(listTouch.modifier),
                        state = list,
                        contentPadding = PaddingValues(bottom = SheetListEnd + (strip?.barBelow ?: 0.dp)),
                        verticalArrangement = Arrangement.spacedBy(SheetItemGap),
                        content = if (shown) page.items else NoItems,
                    )
                }
            }
        }
        SheetHeadRow(strip, shown, collapsed, state, down, page.close, pushedOut, onUndoPush)
    }
}

@Stable
internal class SheetList(val state: LazyListState) {
    var fit by mutableStateOf<Float?>(null)
    var pinned by mutableIntStateOf(0)
}

@Stable
internal class SheetLists(val panel: SheetList) {
    var shown by mutableStateOf(panel)
    val fit get() = shown.fit ?: panel.fit

    fun forgetFit() {
        panel.fit = null
        shown.fit = null
    }
}

@Composable
internal fun rememberSheetLists(): SheetLists {
    val panel = rememberSheetList()
    return remember(panel) { SheetLists(panel) }
}

@Composable
private fun rememberShownList(lists: SheetLists, paged: Boolean): SheetList {
    val shown = if (paged) rememberSheetList() else lists.panel
    SideEffect { lists.shown = shown }
    return shown
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun rememberSheetList(): SheetList {
    val state = rememberLazyListState(LazyLayoutCacheWindow(ahead = SheetCacheAhead))
    return remember(state) { SheetList(state) }
}

@Composable
private fun FitToList(state: EditorSheetState, page: SheetList, row: (() -> Int?)?, shown: Boolean, above: () -> Int) {
    val list = page.state
    val visible by rememberUpdatedState(shown)
    val extra by rememberUpdatedState(above)
    val latest by rememberUpdatedState(row)
    val paged = row != null
    LaunchedEffect(list) {
        snapshotFlow {
            val info = list.layoutInfo
            val items = info.visibleItemsInfo
            items.lastOrNull()?.takeIf { items.first().index == 0 && list.firstVisibleItemScrollOffset == 0 && items.size == info.totalItemsCount }
                ?.let { it.offset + it.size + info.afterContentPadding + extra() }
        }.collect { end -> if (end != null && visible && state.stop != SheetStop.Tall && state.stop != SheetStop.Raised) page.fit = end.toFloat() }
    }
    LaunchedEffect(state, list, paged, shown) {
        if (!shown) return@LaunchedEffect
        if (!paged) return@LaunchedEffect state.lower()
        val bottom = snapshotFlow { latest?.invoke() }.filterNotNull().first()
        state.raise((extra() + bottom + list.layoutInfo.afterContentPadding).toFloat())
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun rememberStillUnderPress(): StillUnderPress {
    val platform = LocalBringIntoViewSpec.current
    return remember(platform) { StillUnderPress(platform) }
}

@OptIn(ExperimentalFoundationApi::class)
internal class StillUnderPress(private val platform: BringIntoViewSpec) : BringIntoViewSpec {
    var pressed = false
        private set

    val modifier = Modifier.pointerInput(this) {
        awaitEachGesture {
            awaitFirstDown(pass = PointerEventPass.Initial)
            pressed = true
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                } while (event.changes.any { it.pressed })
            } finally {
                pressed = false
            }
        }
    }

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        if (pressed) 0f else platform.calculateScrollDistance(offset, size, containerSize)
}

/** The finger on the sheet's list: only its drag moves the sheet. */
internal class SheetListTouch(
    private val sheet: EditorSheetState,
    private val list: LazyListState,
    density: Density,
    private val scope: CoroutineScope,
    private val still: StillUnderPress,
    private val onDismiss: () -> Unit,
    private val onPull: (Float) -> Unit,
) {
    private val speed = with(density) { SheetFlingSpeedPerSecond.toPx() }
    private val collapsedHeight = with(density) { SheetCollapsed.toPx() }
    private val ancestors = NestedScrollDispatcher()
    private val listAtTop get() = !list.canScrollBackward

    val modifier = still.modifier
        .pointerInput(this) {
            awaitPointerEventScope { while (true) follow() }
        }
        .nestedScroll(SheetPull(), ancestors)

    private suspend fun AwaitPointerEventScope.follow() {
        awaitFirstDown(pass = PointerEventPass.Initial)
        sheet.listDragged = false
        sheet.grab(sheet.lowest && listAtTop)
        val finger = FingerDrag()
        var lifted = false
        try {
            var event = currentEvent
            while (true) {
                finger.track(event, viewConfiguration.touchSlop, moving = list.isScrollInProgress)
                if (finger.dragged) sheet.listDragged = true
                if (event.changes.none { it.pressed }) break
                event = awaitPointerEvent(PointerEventPass.Initial)
            }
            lifted = true
        } finally {
            if (!lifted) sheet.endListDrag(speed)
        }
        scope.launch {
            snapshotFlow { list.isScrollInProgress }.first { !it }
            if (!still.pressed) sheet.endListDrag(speed)
        }
    }

    private inner class SheetPull : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            val consumed = Offset(0f, sheet.preScroll(available.y))
            // Compose web before 1.13 sees only post-scroll consumption, so a swipe spent on the sheet looks unhandled
            // and the browser takes the touch over after one move (CMP-10749).
            ancestors.dispatchPostScroll(consumed, Offset.Zero, source)
            return consumed
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            if (sheet.listDragged) onPull(available.y)
            return Offset(0f, sheet.postScroll(available.y))
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            val closes = sheet.endListPull(available.y, speed, collapsedHeight, listAtTop)
            val taken = sheet.preFling(available.y, speed)
            if (!closes) return Velocity(0f, taken)
            onDismiss()
            return Velocity(0f, available.y)
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            onPull(available.y)
            return Velocity(0f, sheet.postFling(available.y, speed))
        }
    }
}

@Composable
private fun sheetPane(title: String?, shown: Boolean): Modifier {
    if (!shown) return Modifier
    val pane = title ?: stringResource(Res.string.settings_widgets)
    return Modifier.semantics { paneTitle = pane }
}

@Composable
private fun SheetHeadRow(
    strip: SheetStrip?,
    shown: Boolean,
    collapsed: Boolean,
    state: EditorSheetState,
    down: (Float) -> Unit,
    onDismiss: () -> Unit,
    pushedOut: PushedOut?,
    onUndoPush: () -> Unit,
) {
    val density = LocalDensity.current
    val expands = collapsed && !state.flat
    val toggleLabel = if (shown) stringResource(if (expands) Res.string.editor_sheet_expand else Res.string.editor_sheet_collapse) else null
    val lower = { if (collapsed) onDismiss() else state.toggle(collapsed = false) }
    val latestLower by rememberUpdatedState(lower)
    val headerModifier = Modifier
        .fillMaxWidth()
        .fixedHeight { strip?.drawnHeader() ?: SheetHeader }
        .draggable(
            rememberDraggableState { dy ->
                down(dy)
                state.drag(dy)
            },
            Orientation.Vertical,
            enabled = shown,
            onDragStarted = { state.grab(collapsed) },
            onDragStopped = { velocity ->
                if (state.letGo(velocity, with(density) { SheetFlingSpeedPerSecond.toPx() }, with(density) { SheetCollapsed.toPx() })) onDismiss()
            },
        )
        .then(
            if (shown) {
                Modifier.onTap(state) { latestLower() }.semantics {
                    onClick(toggleLabel) {
                        if (expands) state.toggle(collapsed = true) else lower()
                        true
                    }
                }
            } else {
                Modifier
            },
        )
    if (strip == null) {
        Row(headerModifier, verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            SheetHandle(pad = SheetHandlePad)
            PushedOutUndo(pushedOut, onUndoPush, Modifier.weight(1f).wrapContentHeight(unbounded = true).padding(end = 4.dp))
        }
    } else {
        StripHeader(strip, { state.carry.shown.coerceIn(0f, 1f) }, pushedOut, onUndoPush, headerModifier)
    }
}

internal class SheetStrip(
    private val height: State<Dp>,
    val barBelow: Dp,
    val compact: Boolean,
    val progress: () -> Float,
    val ownsUndo: Boolean = true,
    val content: @Composable () -> Unit,
) {
    private val full get() = StripTop + height.value + StripEnd
    val rest get() = StripPad + height.value + StripPad + barBelow
    val header get() = if (compact) CompactHeader else full
    val lowest get() = header + barBelow

    fun drawnHeader(): Dp = lerp(full, CompactHeader, progress())
}

private fun Modifier.below(header: () -> Dp): Modifier = layout { measurable, constraints ->
    val top = header().roundToPx()
    val placeable = measurable.measure(constraints.offset(vertical = -top))
    layout(placeable.width, constraints.constrainHeight(placeable.height + top)) { placeable.place(0, top) }
}

@Composable
private fun StripHeader(strip: SheetStrip, open: () -> Float, pushedOut: PushedOut?, onUndoPush: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier) {
        SheetHandle(Modifier.align(Alignment.TopCenter).graphicsLayer { alpha = open() }, pad = StripHandlePad)
        Box(
            Modifier
                .fillMaxWidth()
                .offset { IntOffset(0, lerp(lerp(StripPad, StripTop, open()), CompactTop, strip.progress()).roundToPx()) }
                .wrapContentHeight(Alignment.Top, unbounded = true)
                .padding(horizontal = EditorPadding),
            contentAlignment = Alignment.Center,
        ) {
            strip.content()
            if (strip.ownsUndo) PushedOutUndo(pushedOut, onUndoPush, Modifier.align(Alignment.TopEnd).height(PacksSlotHeight))
        }
    }
}

internal class SheetFingers {
    var touch = SheetTouch()
}

/** Feeds the pointer events seen at [site] to [SheetTouch.on]; an outer site runs first, so an inner one overrides it. */
internal fun Modifier.fingers(fingers: SheetFingers, site: TouchSite, onEffect: (FingerEffect) -> Unit = {}): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val step = fingers.touch.on(site, event.changes.map { Finger(it.changedToDown(), it.pressed, it.previousPressed) })
            fingers.touch = step.touch
            step.effects.forEach { effect ->
                when (effect) {
                    FingerEffect.ConsumeDowns -> event.changes.forEach { if (it.changedToDown()) it.consume() }
                    FingerEffect.StopList, FingerEffect.CatchFlight -> onEffect(effect)
                }
            }
        }
    }
}

internal val UndoSize = 40.dp

@Composable
internal fun PushedOutUndo(pushedOut: PushedOut?, onUndo: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.semantics { liveRegion = LiveRegionMode.Polite }, contentAlignment = Alignment.CenterEnd) {
        AnimatedVisibility(pushedOut != null, enter = fadeIn(Motion.swapIn), exit = fadeOut(Motion.swapOut)) {
            var offered by remember { mutableStateOf(pushedOut) }
            pushedOut?.let { offered = it }
            val count = offered?.count ?: 0
            val said = when (offered?.change) {
                PlacedChange.RESIZED -> stringResource(Res.string.tile_resized)
                PlacedChange.MOVED -> stringResource(Res.string.tile_moved)
                PlacedChange.REMADE -> stringResource(Res.string.tile_remade)
                null -> pluralStringResource(Res.plurals.push_out_removed, count, count)
            }
            val undo = stringResource(Res.string.action_undo)
            Box(Modifier.semantics { contentDescription = said }) {
                Tooltip(undo) {
                    FilledTonalIconButton(onUndo, IconButtonDefaults.shapes(), Modifier.size(UndoSize)) {
                        Symbol("undo", contentDescription = undo, size = 20.dp)
                    }
                }
            }
        }
    }
}
