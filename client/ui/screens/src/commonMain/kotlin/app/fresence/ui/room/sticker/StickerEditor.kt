package app.fresence.ui.room.sticker

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import app.fresence.card.sticker.STICKER_INSET
import app.fresence.card.sticker.StickerPaper
import app.fresence.card.sticker.drawStroke
import app.fresence.card.sticker.paperInk
import app.fresence.card.sticker.paperShadow
import app.fresence.card.sticker.paperShadowAlpha
import app.fresence.card.sticker.stickerShape
import app.fresence.model.GridPoint
import app.fresence.model.STICKER_GRID
import app.fresence.model.Stroke
import app.fresence.model.StrokeGrid
import app.fresence.ui.input.SystemGestureExclusionLimit
import app.fresence.ui.input.excludeSystemGestures
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.sticker_eraser
import app.fresence.ui.resources.sticker_full
import app.fresence.ui.resources.sticker_ink_black
import app.fresence.ui.resources.sticker_ink_blue
import app.fresence.ui.resources.sticker_ink_green
import app.fresence.ui.resources.sticker_ink_red
import app.fresence.ui.resources.sticker_line_width
import app.fresence.ui.resources.sticker_next_paper
import app.fresence.ui.resources.sticker_paper_blue
import app.fresence.ui.resources.sticker_paper_green
import app.fresence.ui.resources.sticker_paper_pink
import app.fresence.ui.resources.sticker_paper_yellow
import app.fresence.ui.resources.sticker_pen
import app.fresence.ui.resources.sticker_remove_text
import app.fresence.ui.resources.sticker_resume
import app.fresence.ui.resources.sticker_shape_bauble
import app.fresence.ui.resources.sticker_shape_snowflake
import app.fresence.ui.resources.sticker_shape_star
import app.fresence.ui.resources.sticker_stick
import app.fresence.ui.resources.sticker_text
import app.fresence.ui.resources.sticker_text_hint
import app.fresence.ui.resources.sticker_turn_text
import app.fresence.ui.resources.sticker_width_broad
import app.fresence.ui.resources.sticker_width_fine
import app.fresence.ui.resources.sticker_width_medium
import app.fresence.ui.room.clip.fill
import app.fresence.ui.room.clip.flying
import app.fresence.ui.room.clip.ink
import app.fresence.ui.room.clip.slot
import app.fresence.ui.season.LocalSeason
import app.fresence.uikit.FrameAction
import app.fresence.uikit.Haptic
import app.fresence.uikit.LayerBack
import app.fresence.uikit.LayerBackHandler
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.NoticeSlot
import app.fresence.uikit.awaitDrawn
import app.fresence.uikit.awaitUntil
import app.fresence.uikit.cancelledUp
import app.fresence.uikit.dragUntilUp
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.resources.loadString
import app.fresence.uikit.safeDrawingAboveKeyboard
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.Settle
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerShape
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private const val SCRIM_ALPHA = 0.6f
private const val SHEET_REST_PX = 0.5f
private val SheetLayoutLimit = 40.milliseconds
private const val SHEET_RISE_REST = 0.0005f
private const val RELEASE_LEAD_SECONDS = 1f / 60f
internal val EditorMaxWidth = 480.dp
internal val SheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
private val SheetTop = 8.dp
private val HandleZone = 24.dp
private val HandleWidth = 32.dp
private val HandleHeight = 4.dp
private val DismissDistance = 96.dp
private val TopInset: WindowInsets
    @Composable get() = WindowInsets.safeDrawingWithoutKeyboard.only(WindowInsetsSides.Top)

internal val InkNames = mapOf(
    Ink.INK_BLACK to Res.string.sticker_ink_black,
    Ink.INK_BLUE to Res.string.sticker_ink_blue,
    Ink.INK_RED to Res.string.sticker_ink_red,
    Ink.INK_GREEN to Res.string.sticker_ink_green,
)

internal val PaperNames = mapOf(
    Paper.PAPER_YELLOW to Res.string.sticker_paper_yellow,
    Paper.PAPER_PINK to Res.string.sticker_paper_pink,
    Paper.PAPER_BLUE to Res.string.sticker_paper_blue,
    Paper.PAPER_GREEN to Res.string.sticker_paper_green,
)

internal val ShapeNames = mapOf(
    StickerShape.STICKER_SHAPE_SNOWFLAKE to Res.string.sticker_shape_snowflake,
    StickerShape.STICKER_SHAPE_STAR to Res.string.sticker_shape_star,
    StickerShape.STICKER_SHAPE_BAUBLE to Res.string.sticker_shape_bauble,
)

internal val WidthNames = listOf(Res.string.sticker_width_fine, Res.string.sticker_width_medium, Res.string.sticker_width_broad)

private val EditorStrings = listOf(
    Res.string.sticker_full,
    Res.string.action_undo,
    Res.string.sticker_pen,
    Res.string.sticker_eraser,
    Res.string.sticker_text,
    Res.string.sticker_stick,
    Res.string.sticker_text_hint,
    Res.string.sticker_resume,
    Res.string.sticker_next_paper,
    Res.string.sticker_line_width,
    Res.string.sticker_remove_text,
    Res.string.sticker_turn_text,
) + WidthNames + InkNames.values + PaperNames.values + ShapeNames.values

suspend fun warmStickerEditorStrings() = withContext(Dispatchers.Default) {
    EditorStrings.forEach { loadString(it) }
}

internal fun Offset.toGrid(side: Float, within: IntRange = StrokeGrid): GridPoint {
    val inset = side * STICKER_INSET
    val span = side - 2 * inset
    return GridPoint(
        ((x - inset) / span * STICKER_GRID).roundToInt().coerceIn(within),
        ((y - inset) / span * STICKER_GRID).roundToInt().coerceIn(within),
    )
}

@Composable
fun BoxScope.StickerDraftLayers(
    draft: StickerDraft,
    onStick: suspend (StickerDraft, Sticker) -> Boolean,
    onClose: () -> Unit,
    warmup: suspend () -> Unit = ::warmStickerEditorStrings,
    desktop: Boolean = false,
) {
    val haptics = rememberHaptics()
    val stick: suspend (StickerDraft, Sticker) -> Boolean = { from, sticker ->
        onStick(from, sticker).also { sent -> if (!sent) haptics.play(Haptic.SEND_FAILED) }
    }
    if (draft.inPlace) {
        StickerPlaceEditor(draft, stick, onClose)
        return
    }
    if (!draft.handoff.fromPad) {
        StickerPhoneEditor(draft, stick, onClose)
        return
    }
    StickerPadStage(draft, onClose, warmup = warmup, dims = !desktop)
    if (draft.handoff.stage == StickerStage.EDITOR || draft.handoff.editorClosing) StickerEditorOverlay(draft, stick, onClose, desktop = desktop)
}

@Composable
fun BoxScope.StickerEditorOverlay(
    draft: StickerDraft,
    onStick: suspend (StickerDraft, Sticker) -> Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    desktop: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val motion = MaterialTheme.motionScheme
    val flight = remember(draft) { Flight(scope, density, motion.fastEffectsSpec()) }
    val haptics = rememberHaptics()
    val stick by rememberUpdatedState(onStick)
    var origin by remember { mutableStateOf(Offset.Zero) }
    var sheetHeight by remember { mutableFloatStateOf(0f) }
    val sheetDrop = remember { Settle(0f, scope, Motion.panel(SHEET_REST_PX)) }
    val handoff = draft.handoff
    val rise = handoff.rise
    val back = remember(draft) { LayerBack() }
    fun revealed() = (back.value / sheetHeight.coerceAtLeast(1f)).coerceIn(0f, 1f)
    fun dropped() = if (handoff.pad == null) (sheetDrop.value / sheetHeight.coerceAtLeast(1f)).coerceIn(0f, 1f) else 0f
    LaunchedEffect(handoff.torn) { handoff.scrimShare.animateTo(if (handoff.torn) 0f else 1f, motion.defaultEffectsSpec()) }
    DisposableEffect(back) {
        if (handoff.fromPad) handoff.reportReveal { revealed() }
        onDispose { handoff.reportReveal(null) }
    }
    var closingRise by remember { mutableFloatStateOf(1f) }
    fun drawnRise() = if (back.closing) closingRise else rise.value
    var leaving by remember { mutableStateOf(false) }
    var pulling by remember { mutableStateOf(false) }
    MarkFrames(FrameAction.EDITOR_SHEET) { pulling || sheetDrop.running || rise.isRunning }
    val colors = MaterialTheme.colorScheme
    val trayHeight = with(density) { padTrayHeight(LocalSeason.current?.shapes.orEmpty()).toPx() } + WindowInsets.safeDrawingWithoutKeyboard.getBottom(density)
    fun hidden(height: Float) = (1f - drawnRise()) * (height - trayHeight).coerceAtLeast(0f)
    fun controls() = editorShown(drawnRise())
    SideEffect { handoff.reportLift { sheetDrop.value + hidden(sheetHeight) + back.value } }
    LaunchedEffect(rise) {
        if (rise.value < 1f) {
            awaitUntil(SheetLayoutLimit) { sheetHeight > 0f }
            awaitDrawn()
            rise.animateTo(1f, Motion.panel(SHEET_RISE_REST))
        }
    }
    fun carried() {
        if (handoff.fromPad) handoff.closingEditor(false) else onClose()
    }
    fun restorePad() {
        handoff.pad?.restore()
        handoff.pad?.ready()
    }
    fun slideCommit() {
        leaving = true
        closingRise = rise.value
        if (handoff.fromPad) {
            handoff.closingEditor(true)
            restorePad()
            scope.launch(start = CoroutineStart.UNDISPATCHED) { rise.snapTo(0f) }
            handoff.backToPad()
        }
    }
    fun leave(velocity: Float?) {
        if (handoff.torn || leaving) return
        val pad = handoff.pad
        if (pad == null) {
            if (velocity == null) {
                slideCommit()
                back.close(sheetHeight)
            } else {
                scope.launch {
                    if (sheetDrop.settleTo(sheetHeight, velocity).arrived) onClose()
                }
            }
            return
        }
        leaving = true
        handoff.reportReveal(null)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (pad.putBack() == null) restorePad()
            if (velocity == null) sheetDrop.settle(0f) else sheetDrop.settle(0f, velocity)
            rise.animateTo(0f, Motion.panel(SHEET_RISE_REST))
            sheetDrop.await()
            handoff.backToPad()
        }
    }
    LayerBackHandler(
        back,
        open = !leaving,
        travel = { sheetHeight },
        action = FrameAction.EDITOR_SHEET,
        canClose = { !handoff.torn },
        onCommit = { _, _ -> slideCommit() },
        closed = { carried() },
    )
    flight.card = { draft.card?.takeIf { it.isAttached }?.let { Rect(it.positionInRoot(), it.size.toSize()) }?.translate(-origin) }
    flight.stack = draft.stack
    fun send() {
        val sticker = draft.sticker()
        draft.flying = true
        flight.release(stickerTilt(draft.stack), onContact = {
            haptics.play(Haptic.STICKER_LANDED)
        }) { stick(draft, sticker).also { draft.flying = it } }
    }
    Box(
        modifier.matchParentSize().onGloballyPositioned { origin = it.positionInRoot() }
            .drawBehind {
                if (!desktop) {
                    drawRect(colors.scrim, alpha = SCRIM_ALPHA * flight.chrome.value * (1f - revealed()) * handoff.scrimShare.value * (1f - dropped()))
                }
            }.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { leave(null) },
    )
    Box(
        Modifier.matchParentSize().windowInsetsPadding(TopInset).graphicsLayer { alpha = flight.chrome.value },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            Modifier.widthIn(max = EditorMaxWidth).fillMaxWidth().padding(top = SheetTop).onSizeChanged { sheetHeight = it.height.toFloat() }
                .graphicsLayer { translationY = sheetDrop.value + hidden(size.height) + back.value }.testTag("sticker-editor-sheet"),
            shape = SheetShape,
            color = colors.surfaceContainerLow,
        ) {
            Column(
                Modifier.drawBehind { drawRect(colors.surfaceContainer, alpha = 1f - drawnRise()) }
                    .windowInsetsPadding(WindowInsets.safeDrawingAboveKeyboard.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
            ) {
                Column(
                    Modifier.draggable(
                        rememberDraggableState { delta -> sheetDrop.follow((sheetDrop.value + delta).coerceAtLeast(0f)) },
                        Orientation.Vertical,
                        onDragStarted = {
                            sheetDrop.stop()
                            pulling = true
                        },
                        onDragStopped = { velocity ->
                            val dismiss = sheetDrop.project(velocity) > with(density) { DismissDistance.toPx() }
                            sheetDrop.follow((sheetDrop.value + velocity * RELEASE_LEAD_SECONDS).coerceAtLeast(0f))
                            if (dismiss) {
                                leave(velocity)
                            } else {
                                sheetDrop.settle(0f, velocity)
                            }
                            pulling = false
                        },
                    ),
                ) {
                    DragHandle()
                }
                NoticeSlot(top = 0.dp, bottom = 8.dp)
                Column(
                    Modifier.weight(1f, fill = false).fillMaxWidth().padding(horizontal = 12.dp).graphicsLayer { alpha = controls() },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.weight(1f, fill = false).aspectRatio(1f).onGloballyPositioned {
                            if (rise.isRunning) return@onGloballyPositioned
                            val lift = handoff.slotLift()
                            val rest = Rect(it.positionInRoot(), it.size.toSize()).translate(0f, -lift)
                            handoff.reportSlot(rest)
                            flight.slot = rest.translate(-origin)
                        }.testTag("sticker-canvas").excludeSystemGestures(Density::strokeBand)
                            .drawsOn(draft),
                    ) {
                        if (!flight.lifted && !handoff.torn && !handoff.shelving) DraftPaper(draft, Modifier.matchParentSize().testTag("sticker-paper"))
                    }
                    StickStrip(draft, desktop) { if (!leaving && draft.settle()) send() }
                }
                Box(Modifier.fillMaxWidth().graphicsLayer { alpha = controls() }) { Toolbar(draft) }
            }
        }
    }
    if (flight.lifted) FlyingPaper(draft, flight)
}

@Composable
internal fun FlyingPaper(draft: StickerDraft, flight: Flight) {
    val drawn = remember { flight.slot.size }
    val shadow = paperShadowAlpha()
    NotePaper(
        draft.art(),
        Modifier.offset { flight.rect.topLeft.let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }
            .graphicsLayer {
                rotationZ = flight.tilt.value
                scaleX = flight.lift.value
                scaleY = flight.lift.value
            }.paperShadow(stickerShape(draft.paper, draft.shape)) { shadow }
            .layout { measurable, _ ->
                val shown = flight.rect.size
                val placeable = measurable.measure(Constraints.fixed(drawn.width.roundToInt().coerceAtLeast(1), drawn.height.roundToInt().coerceAtLeast(1)))
                layout(shown.width.roundToInt(), shown.height.roundToInt()) {
                    placeable.placeWithLayer(0, 0) {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = shown.width / placeable.width
                        scaleY = shown.height / placeable.height
                    }
                }
            },
    )
}

@Composable
internal fun DragHandle() {
    Box(Modifier.fillMaxWidth().height(HandleZone).testTag("sticker-handle"), contentAlignment = Alignment.Center) {
        Box(Modifier.size(HandleWidth, HandleHeight).background(MaterialTheme.colorScheme.outlineVariant, CircleShape))
    }
}

internal fun Density.strokeBand(canvas: Size): Rect {
    val band = minOf(canvas.height, SystemGestureExclusionLimit.toPx())
    val top = (canvas.height - band) / 2
    return Rect(0f, top, canvas.width, top + band)
}

internal fun Modifier.drawsOn(draft: StickerDraft, open: Boolean = true): Modifier = pointerInput(draft, open) {
    if (open) awaitEachGesture { draw(draft, size.width.toFloat()) }
}

internal suspend fun AwaitPointerEventScope.draw(draft: StickerDraft, side: Float) {
    val down = awaitFirstDown()
    down.consume()
    if (draft.handoff.torn) return
    when (draft.tool) {
        StickerTool.PEN -> {
            if (draft.full) return
            val points = mutableListOf(down.position.toGrid(side))
            var cancelled = false
            draft.line = points.toList()
            try {
                cancelled = dragUntilUp(down) { change ->
                    points += change.position.toGrid(side)
                    draft.line = points.toList()
                }
            } finally {
                draft.line = null
            }
            if (!cancelled) draft.addStroke(points)
        }
        StickerTool.ERASER -> {
            var erased = draft.erase(down.position.toGrid(side))
            var cancelled = false
            try {
                cancelled = dragUntilUp(down) { change -> erased = draft.erase(change.position.toGrid(side)) || erased }
            } finally {
                draft.endErase()
            }
            if (cancelled && erased) draft.undo()
        }
        StickerTool.TEXT -> while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return
            if (!change.pressed) {
                if (change.cancelledUp) return
                draft.commitText()
                draft.typing = TextDraft(change.position.toGrid(side, 0..STICKER_GRID), "")
                return
            }
        }
    }
}

@Composable
internal fun DraftPaper(draft: StickerDraft, modifier: Modifier = Modifier) {
    val line = draft.line
    val ink = paperInk(draft.ink, draft.paper)
    val shape = stickerShape(draft.paper, draft.shape)
    StickerPaper(draft.art(), modifier) { square ->
        if (line != null) {
            clipPath(Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@StickerPaper)) }) {
                drawStroke(Stroke(draft.width, line), ink, square, square.width / STICKER_GRID)
            }
        }
    }
}
