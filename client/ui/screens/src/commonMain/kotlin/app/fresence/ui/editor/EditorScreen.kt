package app.fresence.ui.editor

import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.cellSize
import app.fresence.card.motion.LocalLoopTimes
import app.fresence.card.motion.LoopTimes
import app.fresence.card.tile.LocalShakes
import app.fresence.card.tile.Shakes
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import app.fresence.card.tile.source
import app.fresence.card.tile.sourceName
import app.fresence.model.ClientError
import app.fresence.model.PersonCardView
import app.fresence.model.PlaceSearch
import app.fresence.model.WidgetView
import app.fresence.ui.factory.EditorTiles
import app.fresence.ui.factory.MadeTile
import app.fresence.ui.factory.madeName
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.Platform
import app.fresence.ui.rememberSpreadState
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.editor_gallery_title
import app.fresence.ui.resources.editor_replace_pick
import app.fresence.ui.resources.editor_replace_pick_desktop
import app.fresence.ui.rooms.MediaFiles
import app.fresence.ui.season.Season
import app.fresence.uikit.BackHandler
import app.fresence.uikit.Disclosed
import app.fresence.uikit.FrameAction
import app.fresence.uikit.LayerBackHandler
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.NoticeAnchor
import app.fresence.uikit.frameStepSeconds
import app.fresence.uikit.onTap
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.rememberSettle
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.steadyKeyboard
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Layout
import fresence.content.v1.Value
import fresence.content.v1.WeatherPlace
import fresence.content.v1.Widget
import fresence.local.v1.Command
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.datetime.toLocalDateTime
import okio.ByteString
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

private val DetailGap = 8.dp
private val BelowGridsGap = 8.dp
private val PushUndoWindow = 6.seconds
private val SheetGap = 8.dp
private val SheetPeekMin = 160.dp
private val SheetDragClearance = 40.dp
private val AutoScrollEdge = 72.dp
private val AutoScrollSpeed = 640.dp
internal val EditorPadding = 16.dp
private val NoItems: LazyListScope.() -> Unit = {}

@Stable
internal data class EditorCard(
    val layout: Layout,
    val commands: List<Command>,
    val chessUser: String,
    val stepsSource: Boolean = false,
    val pushed: Map<String, Value> = emptyMap(),
    val device: ByteString? = null,
    val problems: List<TileProblem> = emptyList(),
    val refusal: ClientError? = null,
    val placing: List<MadeTile> = emptyList(),
    val weatherPlace: WeatherPlace? = null,
)

internal fun EditorUi.card(shown: Layout) = EditorCard(shown, commands, chessUser, stepsSource, pushed, device, problems, refusal, placing, weatherPlace)

@Stable
internal data class EditorEnv(
    val platform: Platform,
    val keys: KeyAccess? = null,
    val lookups: EditorLookups? = null,
    val kept: () -> PersonCardView? = { null },
    val own: () -> OwnReadings = { OwnReadings() },
    val tiles: EditorTiles? = null,
    val media: MediaFiles? = null,
)

internal class EditorLookups(val flights: FlightLookup, val places: PlaceSearch)

@Stable
internal data class EditorFrame(
    val onPacks: (() -> Unit)?,
    val quick: (@Composable () -> QuickPacks?)?,
    val previewing: Boolean = false,
    val ownCard: Boolean = false,
    val onUseMain: () -> Unit = {},
    val top: (@Composable () -> Unit)? = null,
    val header: (@Composable () -> Unit)? = null,
)

@Composable
@Suppress("ktlint:compose:parameter-naming")
internal fun Editor(
    card: EditorCard,
    env: EditorEnv,
    frame: EditorFrame,
    browsing: Boolean,
    onBrowsing: (Boolean) -> Unit,
    onEdit: (EditorEdit) -> Unit,
    layoutClass: LayoutClass = LayoutClass.PHONE,
    scope: Any = Unit,
) {
    val (layout, commands, chessUser, stepsSource, pushed, device, problems, refusal) = card
    val (platform, keys, _, kept, own) = env
    val (onPacks, quick, previewing, ownCard, onUseMain, top, header) = frame
    val shown = remember(layout) { layout.fitted() }
    val builtin = platform.builtinSources
    val clock = LocalNow.current
    val openedAt = remember { Snapshot.withoutReadObservation { clock.value } }
    val zone = LocalZone.current
    val sampled = remember(openedAt, pushed, device) { sampleElements(openedAt).withPushed(pushed, device, openedAt) }
    val drawn = rememberDrawnSamples(sampled, env, layout, card.placing, openedAt)
    val latestOnBrowsing by rememberUpdatedState(onBrowsing)
    val selection by rememberUpdatedState(remember(scope) { EditorSelection(shown.firstGridWithRoom()) { latestOnBrowsing(it) } })
    val animations = rememberCoroutineScope()
    val stage = rememberEditorStage()
    val sheetState = stage.sheetState
    val drag by rememberUpdatedState(remember(scope) { EditorDrag(selection, animations, stage) })
    var gridWidth by remember { mutableStateOf<Int?>(null) }
    val pushedOut = selection.pushedOut
    if (pushedOut != null) {
        LaunchedEffect(pushedOut) {
            delay(PushUndoWindow)
            selection.closeUndo()
        }
    }
    val kind = selection.tab
    val widgets = shown.widgets(kind)
    val index = selection.selected?.let { id -> widgets.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
    val editing = CardEditing(shown, commands, chessUser, kind, selection, onEdit, pushed, card.weatherPlace) { own().newBatteryDevice }
    var rootCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val fingers = remember { SheetFingers() }
    var gridsCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val gridsLocal = remember { mutableStateMapOf<GridKind, Rect>() }
    var gridsHeight by remember { mutableFloatStateOf(0f) }
    val gridsScroll = rememberScrollState()
    LaunchedEffect(scope) { gridsScroll.scrollTo(0) }
    val haptics = rememberHaptics()
    val plan = remember { GridSpreadPlan(GridKind.entries.map { shown.widgets(it).size }, lead = BAR_STEPS) }
    val shownParts = rememberSpreadState(plan.total + PACKS_STEPS)
    val spreads = remember { plan.spreads(shownParts) }
    val barShown = remember { derivedStateOf { shownParts.value >= BAR_STEPS } }
    val packsShown = remember { derivedStateOf { shownParts.value >= plan.total + PACKS_STEPS } }
    val firstRowShown = remember { derivedStateOf { barShown.value && spreads.first().tiles(0) } }
    HoldPage(firstRowShown)
    val wide = widePane(layoutClass)
    val latestShown by rememberUpdatedState(shown)
    val density = LocalDensity.current

    LaunchedEffect(drag) { drag.carryAcrossOnHover(haptics) }

    val lift = remember(drag) { drag.lift(haptics) }

    val galleryOpen = browsing && selection.pending == null
    val keyboard = remember { FocusRequester() }
    if (platform.hasHover) LaunchedEffect(selection.selected) { if (selection.selected != null) keyboard.requestFocus() }
    val tileKeys = Modifier.focusRequester(keyboard).onKeyEvent { event ->
        val delete = event.type == KeyEventType.KeyDown && (event.key == Key.Delete || event.key == Key.Backspace)
        if (!delete || index == null || selection.selected == null || previewing || drag.lifting || drag.dragging) return@onKeyEvent false
        editing.remove(kind, index)
        true
    }.focusable()

    @Composable
    fun Grid(k: GridKind, modifier: Modifier = Modifier) {
        val active = k == kind
        GridEditor(
            modifier = modifier.testTag("$GRID_TAG:$k").onGloballyPositioned { coords ->
                stage.gridFrames.putChanged(k, GridFrame(laid = coords.laidInWindow(), visible = VisibleBounds(coords.boundsInWindow())))
                gridWidth = coords.size.width
                gridsCoords?.let { gridsLocal.putChanged(k, it.localBoundingBoxOf(coords, clipBounds = false)) }
            },
            tiles = GridTiles(
                widgets = shown.widgets(k),
                kind = k,
                selected = selection.selected.takeIf { active && !previewing },
                target = selection.cell.takeIf { active },
                replaceable = selection.pending?.let { p ->
                    { i -> editing.fitting(p.addition.kind, editing.variantIn(p, k), i, k, p.addition.shape) != null }
                },
                errors = problems.filter { it.grid == k }.mapNotNull { problem ->
                    if (problem.key == null) problem.index else shown.widgets(k).indexOfFirst { it.id == problem.key }.takeIf { it >= 0 }
                }.toSet(),
            ),
            look = GridLook(
                samples = drawn,
                spread = spreads[k.ordinal],
                contentScroll = { gridsScroll.value },
            ),
            carry = GridCarry(
                carried = drag.across?.let { c ->
                    Carried(
                        shown.widgets(c.from).first { it.id == c.id },
                        c.id.takeIf { c.from == k },
                        landing = active,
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
                },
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
                onCarryTarget = { place, plan, made -> drag.over(k, place, plan, made) },
            ),
        )
    }

    val dragging = drag.dragging
    val carrying = drag.carrying
    LaunchedEffect(carrying) {
        if (!carrying) return@LaunchedEffect
        val edge = with(density) { AutoScrollEdge.toPx() }
        val speed = with(density) { AutoScrollSpeed.toPx() }
        scrollAtEdges(gridsScroll, edge, speed, { stage.area }) { drag.pointer.value?.let { stage.coords?.windowToLocal(it)?.y } }
    }
    val chosenPlace = index?.takeIf { selection.pending == null }?.let { widgets[it].gridPlace }
        ?: selection.cell?.let { (col, row) -> Place(col, 1, row, 1) }
        ?: selection.landed?.takeIf { galleryOpen }?.let { landed -> widgets.firstOrNull { it.id == landed }?.gridPlace }
    val frozen = stage.seen.takeIf { previewing }
    val selectedPlace = if (frozen != null) frozen.place else chosenPlace
    val tile = selectedPlace?.let { place ->
        gridsLocal[kind]?.let { with(density) { selectionBounds(it, place).translate(0f, -gridsScroll.value.toFloat()) } }
    }
    var fit by remember { mutableStateOf<Float?>(null) }
    val stripHeight = remember { mutableStateOf(PacksSlotHeight) }
    val tileChosen = index != null && selection.pending == null && !galleryOpen
    val tileOpen = frozen?.tileOpen ?: tileChosen
    val compact = animateFloatAsState(if (tileOpen) 1f else 0f, Motion.panel(Motion.RestFraction))
    val compactShown = { compact.value.coerceIn(0f, 1f) }
    val undoRoom = animateFloatAsState(
        if (pushedOut != null) 1f else 0f,
        if (pushedOut != null) Motion.panel(Motion.RestFraction) else Motion.afterSwapOut(Motion.panel(Motion.RestFraction)),
    )
    val strip = onPacks?.takeIf { wide == null }?.let { open ->
        SheetStrip(stripHeight, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(), tileOpen, compactShown) {
            PackStrip(
                packsShown,
                quick,
                onPacks = open,
                onQuickPick = { selection.select(null) },
                ownCard,
                onUseMain,
                compactShown,
                undoRoom::value,
                Modifier.onSizeChanged { stripHeight.value = with(density) { it.height.toDp() } },
            )
        }
    }
    val geometry = with(density) {
        val peekMin = (SheetPeekMin + (strip?.let { it.lowest - SheetHeader } ?: 0.dp)).toPx()
        val anchors = SheetAnchors(stage.area, gridsHeight, peekMin = peekMin, collapsed = (strip?.lowest ?: SheetCollapsed).toPx(), fit = fit)
        SheetGeometry(stage.area, gridsHeight, tile, gap = SheetGap.toPx(), anchors)
    }
    SideEffect { sheetState.place(geometry.anchors) }
    val peekOpen = galleryOpen || selectedPlace != null
    var peek by remember(peekOpen) { mutableFloatStateOf(0f) }
    val shownShift = stage.shift
    val leavingPeek = remember(peekOpen) { shownShift.peek }
    val anchor = remember(selectedPlace, kind) { GridShift(shownShift.offset, shownShift.peek) }
    val settledHeight = sheetState.height(geometry.anchors)
    val settled = SheetLayout(
        shown = galleryOpen || tile != null || wide != null,
        height = settledHeight,
        pan = geometry.pan(settledHeight, gridsScroll.value.toFloat(), anchor.offset, anchor.peek)?.takeIf { wide == null } ?: 0f,
    )
    LaunchedEffect(settled.shown) {
        if (!settled.shown) {
            sheetState.reset()
            fit = null
        }
    }
    val focus = LocalFocusManager.current
    val hold = drag.hold
    val sheet = hold?.let { SheetLayout(it.shown, it.height ?: settled.height, it.pan) } ?: settled
    val content = SheetContent(galleryOpen || (wide != null && index == null), kind, index, index?.let(widgets::get))
    val live = sheet.shown && !dragging && !previewing
    val picture = SheetPicture(chosenPlace, tileChosen, sheet, content, editing)
    val last = stage.seen.takeUnless { live } ?: picture
    SideEffect { stage.composed(picture, previewing, live, docked = wide == null, restsOn = geometry.anchors.takeIf { hold == null }) }
    val shownSheet = if (hold != null) sheet else last.sheet
    val shownContent = last.content
    val shownKind = shownContent.kind
    val sheetEditing = if (live) editing else last.editing.inert()
    val shownWidgets = sheetEditing.shown.widgets(shownKind)
    val revealGoal = if (sheet.shown) 1f else 0f
    val carry = sheetState.carry
    LaunchedEffect(revealGoal) { carry.reveal(revealGoal) }
    val sheetVisible by remember(sheet.shown) { derivedStateOf { sheet.shown || carry.shown > 0f } }
    val drawnSheet = rememberSettle(shownSheet.place, Motion.panel(Offset.VisibilityThreshold))
    val swap = Triple(shownContent, live, selectedPlace.takeIf { live })
    val move = remember { SheetMove(drawnSheet, swap) }
    val dragged = live && hold == null && sheetState.moving
    SideEffect { move.reconcile(shownSheet.place, swap, revealed = Snapshot.withoutReadObservation { carry.shown } > 0f, dragged) }
    val shownIndex = shownContent.index?.takeIf { shownWidgets.getOrNull(it) == shownContent.widget }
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

    val collapsed = sheet.height <= geometry.anchors.collapsed + 1f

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
    LaunchedEffect(carrying) {
        if (!carrying) return@LaunchedEffect
        if (drag.lifting) focus.clearFocus()
        snapshotFlow { nearSheet() }.first { it }
        sinkUnderCarry()
    }
    fun cancelReorder() = drag.cancelReorder(latestShown, haptics)

    val sheetOpen = wide == null && settled.shown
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
    BackHandler(drag.lifting, onBack = drag::cancelLift)
    BackHandler(drag.reordering, onBack = { cancelReorder() })
    val gallery = if (!shownContent.gallery && wide == null) {
        null
    } else {
        remember(commands, stepsSource, pushed, device, builtin, shownKind, shownIndex != null, keys != null) {
            gallery(
                builtin,
                commands,
                stepsSource,
                shownKind,
                platform.commandShell,
                integrations = keys != null,
                season = Season.NEW_YEAR.covers(platform.seasonDate ?: openedAt.toLocalDateTime(zone).date),
            ).withPushed(pushed, device, shownKind)
                .let { it.copy(values = it.values.takeIf { shownIndex != null }.orEmpty()) }
        }
    }
    env.tiles?.let { OwnTilesOnCard(it.card, editing) }
    val sheetTitle = when {
        shownContent.gallery -> null
        shownIndex != null -> shownWidgets[shownIndex].let { w ->
            w.label.takeIf { it.isNotEmpty() }
                ?: env.tiles?.madeName(w)
                ?: w.source?.let { commandOf(it) ?: it }?.let { sheetEditing.shown.valueName(it) ?: sourceName(it) }
                ?: stringResource(w.kind.galleryLabel)
        }
        else -> null
    }
    val cardCell = gridWidth?.let { with(density) { cellSize(it.toDp()) } }
    val paneQueue = rememberThumbnailQueue(packsShown).takeIf { wide != null }
    val shownGallery = gallery?.let { rememberShownGallery(it, env.tiles, sheetEditing::placeOwn, openedAt, lift, cardCell, paneQueue) }
    val tilePreview: (Widget) -> WidgetView = { drawn.view(it, kept(), clock.value) }
    val panelRoom = with(density) { geometry.anchors.open.toDp() } -
        (strip?.header ?: SheetHeader) - SheetListEnd - (strip?.barBelow ?: 0.dp)
    val sheetItems: LazyListScope.() -> Unit = {
        editorSheetContent(
            sheetEditing, env, { clock.value }, zone, selection, shownGallery, shownKind, shownIndex, problems, refusal, tilePreview, panelRoom,
        )
    }

    val tileItems: LazyListScope.() -> Unit = {
        editorSheetContent(
            sheetEditing, env, { clock.value }, zone, selection, null, shownKind, shownIndex, problems, refusal, tilePreview, null, cardCell,
        )
        if (shownIndex == null) item("select_tile") { SelectTileHint(Modifier.fillParentMaxHeight(0.8f)) }
    }
    val galleryItems: LazyListScope.() -> Unit = {
        editorSheetContent(sheetEditing, env, { clock.value }, zone, selection, shownGallery, shownKind, null, problems, refusal, tilePreview, null)
    }
    val settingsWidth = wide?.let { settingsPaneWidth(layoutClass, it) }
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val sideInset = if (wide != null && settingsWidth != null) {
        paneBlockInset(windowWidth, settingsWidth, editorWidth(layoutClass), wide)
    } else {
        0.dp
    }
    val jerks = LocalShakes.current.jerks
    CompositionLocalProvider(LocalShakes provides remember(jerks) { Shakes(jerks, byTouch = false) }, LocalLoopTimes provides remember { LoopTimes() }) {
        Box(
            Modifier
                .fillMaxSize()
                .then(if (platform.hasHover) tileKeys else Modifier)
                .fingers(fingers, TouchSite.Editor)
                .onPlaced { rootCoords = it }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val carrying = drag.lifting
                            val down = event.changes.firstOrNull { it.pressed }
                            val last = drag.pointer.value
                            drag.pointer.value = down?.let { rootCoords?.localToWindow(it.position) }
                            drag.pointer.value?.let { drag.lastPointer = it }
                            if (down == null) {
                                if (event.changes.any { it.isConsumed }) drag.cancelLift()
                                drag.release(last, latestShown, haptics, onEdit)
                            } else {
                                drag.pointer.value?.let(drag::moveLift)
                            }
                            if (carrying) event.changes.forEach { it.consume() }
                        }
                    }
                },
        ) {
            Box(Modifier.fillMaxSize().fingers(fingers, TouchSite.Backdrop).onTap(Unit) { selection.select(null) })
            Box(Modifier.fillMaxSize().padding(start = sideInset + (settingsWidth ?: 0.dp), end = sideInset + (wide ?: 0.dp)), Alignment.TopCenter) {
                Column(
                    Modifier
                        .widthIn(max = editorWidth(layoutClass))
                        .fillMaxSize()
                        .windowInsetsPadding(TopAppBarDefaults.windowInsets.only(WindowInsetsSides.Top))
                        .onPlaced { stage.coords = it },
                ) {
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clipToBounds()
                            .windowInsetsPadding(steadyKeyboard())
                            .onSizeChanged { stage.area = it.height.toFloat() }
                            .onTap(Unit) { selection.select(null) },
                    ) {
                        Column(
                            Modifier
                                .offset {
                                    val shownPeek = when {
                                        wide != null -> 0f
                                        hold != null -> hold.peek
                                        peekOpen -> peek.coerceIn(peekRange())
                                        else -> leavingPeek * carry.shown
                                    }
                                    shownShift.offset = sheet.pan + shownPeek
                                    shownShift.peek = shownPeek
                                    IntOffset(0, -(pan() + shownPeek).roundToInt())
                                }
                                .scrollable(peekScroll, Orientation.Vertical, enabled = wide == null && sheet.shown && !dragging, reverseDirection = true)
                                .then(if (wide != null) Modifier.fillMaxHeight() else Modifier)
                                .verticalScroll(gridsScroll, enabled = (wide != null || !sheet.shown) && !dragging)
                                .padding(bottom = strip?.rest ?: 0.dp)
                                .onPlaced { gridsCoords = it }
                                .onSizeChanged { gridsHeight = it.height.toFloat() }
                                .padding(bottom = SheetGap),
                        ) {
                            top?.let { Box(Modifier.padding(top = if (wide != null) PaneBarTop else 0.dp)) { TopSlot(barShown, it) } }
                            if (wide != null) Spacer(Modifier.weight(1f))
                            header?.let { Box(Modifier.padding(horizontal = EditorPadding)) { it() } }
                            Column(Modifier.padding(horizontal = EditorPadding)) {
                                Column {
                                    Grid(GridKind.ROW)
                                    Grid(GridKind.DETAIL, Modifier.padding(top = DetailGap))
                                }
                                Disclosed(onPacks?.takeIf { wide != null }, Modifier.align(Alignment.CenterHorizontally), gap = BelowGridsGap) {
                                    PacksRow(packsShown, quick, it, ownCard, onUseMain)
                                }
                                Disclosed(selection.pending, gap = BelowGridsGap) {
                                    val pick = if (platform.hasHover) Res.string.editor_replace_pick_desktop else Res.string.editor_replace_pick
                                    ReplacePrompt(stringResource(pick)) { selection.cancelPending() }
                                }
                            }
                            if (wide != null) Spacer(Modifier.weight(1f))
                        }
                        if (wide == null && (sheetVisible || strip != null)) {
                            NoticeAnchor(
                                Modifier.align(Alignment.BottomCenter).graphicsLayer {
                                    carry.travel = size.height - (strip?.rest ?: 0.dp).toPx()
                                    translationY = (1 - carry.shown) * carry.travel
                                },
                            ) {
                                EditorSheet(
                                    { with(density) { sheetHeight().toDp() }.coerceAtLeast(strip?.lowest ?: 0.dp) },
                                    collapsed,
                                    sheetTitle,
                                    sheetState,
                                    live,
                                    onDismiss = { selection.select(null) },
                                    fingers = fingers,
                                    pushedOut = pushedOut,
                                    onUndoPush = selection::undo,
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
            if (wide != null && settingsWidth != null) {
                EditorPane(
                    sheetTitle,
                    shownContent.copy(widget = null),
                    { selection.select(null) }.takeIf { index != null },
                    Modifier.align(Alignment.TopStart).padding(start = sideInset + PaneMargin).width(settingsWidth - PaneMargin),
                    pushedOut,
                    selection::undo,
                    tileItems,
                )
                EditorPane(
                    stringResource(Res.string.editor_gallery_title),
                    "gallery",
                    null,
                    Modifier.align(Alignment.TopEnd).padding(end = sideInset).width(wide).onPlaced { stage.galleryPane = it },
                    null,
                    {},
                    galleryItems,
                )
            }
            CarryOverlay(drag, shownGallery?.samples?.elements ?: sampled, shown)
        }
    }
}

internal suspend fun scrollAtEdges(scroll: ScrollState, edge: Float, speed: Float, area: () -> Float, pointerY: () -> Float?) {
    var previous = withFrameNanos { it }
    while (true) {
        val frame = withFrameNanos { it }
        val seconds = frameStepSeconds(previous, frame)
        previous = frame
        val y = pointerY() ?: continue
        val height = area()
        val push = when {
            y < edge -> -(1f - y.coerceAtLeast(0f) / edge)
            y > height - edge -> 1f - (height - y).coerceAtLeast(0f) / edge
            else -> 0f
        }
        scroll.dispatchRawDelta(push * speed * seconds)
    }
}

internal fun paneBlockInset(window: Dp, settings: Dp, editor: Dp, gallery: Dp): Dp = ((window - settings - editor - gallery) / 2).coerceAtLeast(0.dp)

private fun <K, V> MutableMap<K, V>.putChanged(key: K, value: V) {
    if (get(key) != value) put(key, value)
}
