package app.fresence.ui.room.sticker

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import app.fresence.card.sticker.StickerPapers
import app.fresence.card.sticker.artMarks
import app.fresence.card.sticker.drawPaperBody
import app.fresence.card.sticker.inset
import app.fresence.card.sticker.paperShadow
import app.fresence.card.sticker.paperShadowAlpha
import app.fresence.card.sticker.stickerRim
import app.fresence.card.sticker.stickerShape
import app.fresence.card.sticker.stickerSquare
import app.fresence.card.sticker.tonedPaper
import app.fresence.ui.room.clip.flying
import app.fresence.ui.room.clip.slot
import app.fresence.ui.season.LocalSeason
import app.fresence.uikit.FrameAction
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.LayerBack
import app.fresence.uikit.LayerBackHandler
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.NoticeAnchor
import app.fresence.uikit.cancelledUp
import app.fresence.uikit.dragUntilUp
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.Stagger
import fresence.content.v1.Paper
import fresence.content.v1.StickerShape
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class PadPhase { PADS, DRAG, FLIGHT, CLOSING }

internal const val PAD_RESIST = 0.5f
internal const val PAD_TEAR_AT = 0.4f
private const val LIFT = 0.08f
private const val LIFT_HELD = 0.25f
private const val STACK_COPIES = 2
private const val STACK_MIX = 0.15f
private const val SCRIM_ALPHA = 0.6f
private const val POP_STAGGER_MS = 40
private const val POP_AFTER_TRAY_MS = 120
private const val FLIGHT_REST = 0.002f
private const val LANDED_PX = 0.5f
private const val TRAY_REST = 0.001f
private const val POP_FROM = 0.85f
private const val CROSSFADE_FROM = 0.5f
private val GrabDir = Offset(-0.6f, 0.8f)
private val PadTilts = listOf(-1.5f, 1.8f, -0.8f, 1.2f)
private val PadSize = 76.dp
private val StackBleed = 8.dp
private val StackStep = 3.5.dp
private val PadRowStep = 92.dp
private val TrayPadTop = 24.dp
private val TrayRowWidth = 336.dp
private val TrayMargin = 12.dp
private val DismissPull = 96.dp
private val CardCorner = 28.dp
private val ShapePapers = mapOf(
    StickerShape.STICKER_SHAPE_SNOWFLAKE to Paper.PAPER_BLUE,
    StickerShape.STICKER_SHAPE_STAR to Paper.PAPER_YELLOW,
    StickerShape.STICKER_SHAPE_BAUBLE to Paper.PAPER_PINK,
)

internal val TrayHeight = 144.dp

internal fun padTrayHeight(shapes: List<StickerShape>): Dp = if (shapes.isEmpty()) TrayHeight else TrayHeight + PadRowStep

internal class PadSheetSpec(val paper: Paper, val shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED) {
    val name: StringResource get() = ShapeNames[shape] ?: PaperNames.getValue(paper)
}

internal fun padSheets(shapes: List<StickerShape>): List<PadSheetSpec> =
    StickerPapers.map { PadSheetSpec(it) } + shapes.map { PadSheetSpec(ShapePapers[it] ?: Paper.PAPER_YELLOW, it) }

internal fun padTearDistance(padPx: Float, dpPx: Float): Float = PAD_TEAR_AT * max(1.5f * padPx, 120f * dpPx)

internal fun padPeel(pull: Float): Float = (1f - PAD_RESIST) * pull

internal fun padHold(free: Float): Float = PAD_RESIST + (1f - PAD_RESIST) * free

internal fun padCorner(paper: Paper, shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED): Offset =
    stickerRim(paper, shape).maxBy { it.x * GrabDir.x + it.y * GrabDir.y }

// The fold line has to start outside the silhouette, else the part that sticks out past the grab tip stays folded down to the last pixel of peel.
internal fun DrawScope.drawPadFold(rim: List<Offset>, grab: Offset, pull: Offset, peel: Float, back: Color, shape: Shape, content: () -> Unit) {
    fun reach(p: Offset) = -(p.x * pull.x + p.y * pull.y)
    val tip = Offset(grab.x * size.width, grab.y * size.height)
    val far = rim.maxOf { reach(Offset(it.x * size.width, it.y * size.height)) }
    val edge = tip - pull * (far - reach(tip))
    drawFolded(edge + pull * max(peel, 0f), back, shape, edge, content)
}

fun padSheetTag(index: Int): String = "sticker_pad_sheet_$index"

internal fun padTilt(index: Int): Float = PadTilts[index % PadTilts.size]

@Stable
internal class StickerPad(
    val draft: StickerDraft,
    private val scope: CoroutineScope,
    private val density: Density,
    private val motion: MotionScheme,
    private val haptics: Haptics,
    private val shapes: List<StickerShape> = emptyList(),
    dims: Boolean = true,
) {
    private val d = density.density
    val sheets = padSheets(shapes)
    val tray = padTrayHeight(shapes)
    var area by mutableStateOf(Size.Zero)
    var origin by mutableStateOf(Offset.Zero)
    var inset by mutableIntStateOf(0)
    var phase by mutableStateOf(PadPhase.PADS)
    var active by mutableIntStateOf(-1)
    var torn by mutableStateOf(false)
    private var path by mutableStateOf<Pair<Rect, Rect>?>(null)
    val flying: Boolean get() = path != null
    private var pull by mutableFloatStateOf(0f)
    private var drift by mutableFloatStateOf(0f)
    var foldDir by mutableStateOf(Offset(0f, -1f))
        private set
    private var kicked by mutableIntStateOf(-1)
    val menuFade = Animatable(0f)
    val dim = Animatable(if (dims) 1f else 0f)
    private val pops = Stagger(POP_AFTER_TRAY_MS.toLong(), POP_STAGGER_MS.toLong())
    val trayIn = Animatable(0f)
    val trayOut = Animatable(0f)
    val back = LayerBack.carry(
        value = { trayShift },
        velocity = { -trayIn.velocity * trayHeight },
        take = { scope.launch(start = CoroutineStart.UNDISPATCHED) { trayIn.snapTo(1f) } },
    )
    val peel = Animatable(0f)
    val held = Animatable(Offset.Zero, Offset.VectorConverter)
    val free = Animatable(0f)
    val tilt = Animatable(0f)
    val kick = Animatable(0f)
    val flight = Animatable(0f, visibilityThreshold = FLIGHT_REST)

    val moving: Boolean get() = pops.moving || trayIn.isRunning || trayOut.isRunning || peel.isRunning || held.isRunning || free.isRunning || flight.isRunning

    fun dp(value: Float) = value * d

    val curl: Float get() = peel.value

    val tearPx: Float get() = padTearDistance(dp(PadSize.value), d)

    val trayHeight: Float get() = dp(tray.value) + inset

    val trayTop: Float get() = area.height - trayHeight

    private val carryShift: Float
        get() = if (back.active || back.moving || back.closing) back.value else (1f - trayIn.value) * trayHeight

    val trayShift: Float get() = carryShift + trayOut.value * (trayHeight + dp(TrayPadTop.value))

    private val backDim: Float get() = 1f - (carryShift / trayHeight.coerceAtLeast(1f)).coerceIn(0f, 1f)

    fun pad(i: Int): Rect {
        val side = dp(PadSize.value)
        val row = min(area.width - 2 * dp(TrayMargin.value), dp(TrayRowWidth.value))
        val gap = (row - StickerPapers.size * side) / (StickerPapers.size - 1)
        val second = i >= StickerPapers.size
        val column = if (second) i - StickerPapers.size else i
        val count = if (second) shapes.size else StickerPapers.size
        val left = area.width / 2f + (column - (count - 1) / 2f) * (side + gap) - side / 2f
        val top = trayTop + dp(TrayPadTop.value) + if (second) dp(PadRowStep.value) else 0f
        return Rect(Offset(left, top), Size(side, side))
    }

    fun kickOf(i: Int) = if (kicked == i) kick.value else 0f

    fun open() {
        scope.launch { menuFade.animateTo(1f, motion.fastEffectsSpec()) }
        scope.launch { trayIn.animateTo(1f, Motion.panel(TRAY_REST)) }
        scope.launch { pops.play(sheets.size, withFrameMillis { it }, motion.fastEffectsSpec(), motion.fastSpatialSpec()) }
    }

    fun padAt(at: Offset): Int? = sheets.indices.firstOrNull { pad(it).inflate(dp(4f)).contains(at) && pops.rise(it) > 0.9f }

    fun begin(i: Int) {
        active = i
        phase = PadPhase.DRAG
        torn = false
        path = null
        pull = 0f
        drift = 0f
        kicked = i
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            tilt.snapTo(padTilt(i))
            kick.snapTo(0f)
            peel.snapTo(0f)
            held.snapTo(Offset.Zero)
            free.snapTo(0f)
            flight.snapTo(0f)
        }
    }

    fun drag(from: Offset, to: Offset) {
        pull = max(0f, from.y - to.y)
        drift = to.x - from.x
        val finger = Offset(drift, -pull)
        if (finger.getDistance() > 1f) foldDir = finger / finger.getDistance()
        scope.launch(start = CoroutineStart.UNDISPATCHED) { held.snapTo(finger) }
        if (torn) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            peel.snapTo(padPeel(finger.getDistance()))
        }
        if (pull >= tearPx) tear()
    }

    private fun tear() {
        torn = true
        haptics.play(Haptic.STICKER_PEEL_TICK)
        scope.launch {
            launch { free.animateTo(1f, Motion.settle) }
            launch { peel.animateTo(0f, Motion.settle) }
            launch { tilt.animateTo(0f, Motion.settle) }
        }
    }

    fun tap(i: Int): Boolean {
        if (phase != PadPhase.PADS) return false
        begin(i)
        end(tap = true)
        return true
    }

    fun end(tap: Boolean) {
        if (tap && !torn) tear()
        if (torn) fly() else reStick()
    }

    private fun reStick() {
        scope.launch {
            coroutineScope {
                launch {
                    kick.snapTo(-1.4f)
                    kick.animateTo(0f, Motion.bouncyPart())
                }
                launch { held.animateTo(Offset.Zero, motion.fastSpatialSpec()) }
                peel.animateTo(0f, Motion.bouncyPart())
            }
            kicked = -1
            active = -1
            phase = PadPhase.PADS
        }
    }

    private fun fly() {
        val index = active
        phase = PadPhase.FLIGHT
        scope.launch {
            val from = freeRect()
            draft.keep()
            draft.paper = sheets[index].paper
            draft.shape = sheets[index].shape
            draft.handoff.takeFlight()
            val target = snapshotFlow { draft.handoff.slot }.filterNotNull().first()
            path = from to target.translate(-origin)
            coroutineScope {
                launch { flight.animateTo(1f, Motion.panel(FLIGHT_REST)) }
            }
            snapshotFlow { draft.handoff.slotLift() <= dp(LANDED_PX) && curl <= 0f }.first { it }
            draft.handoff.landed()
        }
    }

    fun putBack(): Job? {
        val index = sheets.indexOfFirst { it.paper == draft.paper && it.shape == draft.shape }
        val from = draft.handoff.slot ?: return null
        restore()
        active = index
        phase = PadPhase.FLIGHT
        path = pad(index) to from.translate(-origin)
        draft.handoff.shelve()
        return scope.launch(start = CoroutineStart.UNDISPATCHED) {
            peel.snapTo(0f)
            held.snapTo(Offset.Zero)
            free.snapTo(0f)
            tilt.snapTo(0f)
            flight.snapTo(1f)
            flight.animateTo(0f, Motion.panel(FLIGHT_REST)) { launch(start = CoroutineStart.UNDISPATCHED) { tilt.snapTo(padTilt(index) * (1f - value)) } }
            restore()
            ready()
        }
    }

    fun restore() {
        draft.handoff.onPad()
        path = null
        torn = false
        active = -1
        kicked = -1
    }

    fun ready() {
        phase = PadPhase.PADS
    }

    fun dismiss(onClose: () -> Unit) {
        if (phase != PadPhase.PADS) return
        phase = PadPhase.CLOSING
        if (back.active || back.moving) {
            back.close(trayHeight)
            return
        }
        scope.launch {
            coroutineScope {
                launch { dim.animateTo(0f, motion.defaultEffectsSpec()) }
                trayOut.animateTo(1f, Motion.panel(TRAY_REST))
            }
            onClose()
        }
    }

    private fun freeRect(): Rect {
        val base = pad(active)
        val stuck = (held.value.getDistance() / tearPx).coerceIn(0f, 1f)
        val lift = 1f + LIFT * (LIFT_HELD * stuck * (1f - free.value) + free.value)
        val center = base.center + held.value * padHold(free.value)
        return Rect(center - Offset(base.width * lift / 2f, base.height * lift / 2f), Size(base.width * lift, base.height * lift))
    }

    fun sheetRect(): Rect = path?.let { (from, to) -> lerp(from, to, flight.value) } ?: freeRect()

    val landingSize: Size get() = path?.second?.size ?: Size.Zero

    fun popScale(i: Int): Float = lerp(POP_FROM, 1f, pops.rise(i))

    fun popAlpha(i: Int, resting: Boolean = false): Float = pops.alpha(i) * if (resting) 1f else 1f - editorShown(draft.handoff.rise.value)

    val handingOver: Boolean get() = draft.handoff.scrimShare.value < 1f

    private fun padShare(): Float {
        val editor = draft.handoff.scrimShare.value
        return if (editor >= 1f) 1f else (1f - (1f - SCRIM_ALPHA) / (1f - SCRIM_ALPHA * editor)) / SCRIM_ALPHA
    }

    fun scrimOutside(): Float {
        val live = 1f - SCRIM_ALPHA * (1f - menuFade.value)
        return (1f - (1f - SCRIM_ALPHA) / live) * dim.value * backDim * padShare()
    }

    fun scrimCard(): Float = SCRIM_ALPHA * menuFade.value * dim.value * backDim * padShare()
}

@Composable
fun BoxScope.StickerPadStage(
    draft: StickerDraft,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    warmup: suspend () -> Unit = ::warmStickerEditorStrings,
    dims: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val motion = MaterialTheme.motionScheme
    val haptics = rememberHaptics()
    val shapes = LocalSeason.current?.shapes.orEmpty()
    val pad = remember(draft) { StickerPad(draft, scope, density, motion, haptics, shapes, dims) }
    val close by rememberUpdatedState(onClose)
    val currentWarmup by rememberUpdatedState(warmup)
    val bottom = WindowInsets.safeDrawingWithoutKeyboard.getBottom(density)
    SideEffect { pad.inset = bottom }
    LaunchedEffect(pad) { pad.open() }
    LaunchedEffect(Unit) { currentWarmup() }
    MarkFrames(FrameAction.STICKER_PAD) { pad.moving }
    LayerBackHandler(
        pad.back,
        open = pad.phase == PadPhase.PADS,
        travel = { pad.trayHeight },
        action = FrameAction.STICKER_PAD,
        onCommit = { _, _ -> pad.phase = PadPhase.CLOSING },
        closed = { close() },
    )
    DisposableEffect(pad) {
        draft.handoff.attachPad(pad)
        onDispose { draft.handoff.detachPad(pad) }
    }
    val reveal = draft.handoff.padReveal?.takeUnless { draft.handoff.torn }
    // Resting draws check `resting` first: a read of state the editor commit changes re-renders these full-screen alpha layers.
    PadScrim(
        draft,
        pad,
        modifier.graphicsLayer {
            alpha = if (pad.handingOver) 1f else reveal?.invoke() ?: 1f
            compositingStrategy = CompositingStrategy.ModulateAlpha
        },
        resting = reveal != null,
    )
    if (reveal != null) {
        // The alpha layer clips to the tray band, so the resting pads must stay inside the tray.
        Box(
            Modifier.align(Alignment.BottomCenter).layout { measurable, constraints ->
                val band = pad.trayHeight.roundToInt().coerceAtMost(constraints.maxHeight)
                val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, band))
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }.graphicsLayer { alpha = reveal() }.clearAndSetSemantics {},
        ) {
            PadTray(pad)
            Box(Modifier.offset { IntOffset(0, pad.trayHeight.roundToInt() - pad.area.height.roundToInt()) }) {
                pad.sheets.indices.forEach { PadStack(pad, it, resting = true) }
                pad.sheets.indices.forEach { PadSheet(pad, it, Modifier.zIndex(1f), resting = true) }
            }
        }
    } else {
        if (draft.handoff.stage == StickerStage.PAD) PadTray(pad)
        if (!draft.handoff.covered) {
            pad.sheets.indices.forEach { PadStack(pad, it) }
            pad.sheets.indices.forEach { PadSheet(pad, it, Modifier.zIndex(if (pad.active == it) 2f else 1f)) }
        }
    }
    if (draft.handoff.stage == StickerStage.PAD) {
        Box(Modifier.matchParentSize().pointerInput(pad) { awaitEachGesture { gesture(pad) { close() } } })
    }
}

private suspend fun AwaitPointerEventScope.gesture(pad: StickerPad, onClose: () -> Unit) {
    val down = awaitFirstDown(requireUnconsumed = false)
    down.consume()
    val index = pad.padAt(down.position)?.takeIf { pad.phase == PadPhase.PADS }
    if (index != null) tear(pad, index, down) else outside(pad, down, onClose)
}

private suspend fun AwaitPointerEventScope.tear(pad: StickerPad, index: Int, down: PointerInputChange) {
    pad.begin(index)
    var moved = false
    val cancelled = dragUntilUp(down) { change ->
        if (!moved && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
        if (moved) pad.drag(down.position, change.position)
    }
    pad.end(tap = !moved && !cancelled)
}

private suspend fun AwaitPointerEventScope.outside(pad: StickerPad, down: PointerInputChange, onClose: () -> Unit) {
    var last = down.position
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
        if (change.cancelledUp) return
        change.consume()
        last = change.position
        if (!change.pressed) break
    }
    val tap = (last - down.position).getDistance() <= viewConfiguration.touchSlop && down.position.y < pad.trayTop
    val swipedDown = last.y - down.position.y >= DismissPull.toPx()
    if (tap || swipedDown) pad.dismiss(onClose)
}

@Composable
private fun BoxScope.PadScrim(draft: StickerDraft, pad: StickerPad, modifier: Modifier = Modifier, resting: Boolean = false) {
    val scrim = MaterialTheme.colorScheme.scrim
    Canvas(
        modifier.matchParentSize().onSizeChanged { pad.area = Size(it.width.toFloat(), it.height.toFloat()) }
            .onGloballyPositioned { pad.origin = it.positionInRoot() },
    ) {
        if (!resting && draft.handoff.stage == StickerStage.EDITOR && !draft.handoff.torn && !pad.handingOver) return@Canvas
        val card = draft.card?.takeIf { it.isAttached }?.boundsInRoot()?.translate(-pad.origin)
        if (card == null) {
            drawRect(scrim.copy(alpha = pad.scrimCard()))
            return@Canvas
        }
        val hole = Path().apply { addRoundRect(RoundRect(card, CornerRadius(CardCorner.toPx()))) }
        clipPath(hole, ClipOp.Difference) { drawRect(scrim.copy(alpha = pad.scrimOutside())) }
        clipPath(hole) { drawRect(scrim.copy(alpha = pad.scrimCard())) }
    }
}

@Composable
private fun BoxScope.PadTray(pad: StickerPad) {
    val colors = MaterialTheme.colorScheme
    val inset = with(LocalDensity.current) { pad.inset.toDp() }
    val tray = Modifier.align(Alignment.BottomCenter).widthIn(max = EditorMaxWidth).fillMaxWidth().height(pad.tray + inset)
    NoticeAnchor(tray.graphicsLayer { translationY = pad.trayShift }) {
        Box(Modifier.fillMaxSize().testTag("sticker-pad-tray").background(colors.surfaceContainer, SheetShape)) {
            DragHandle()
        }
    }
}

@Composable
private fun PadStack(pad: StickerPad, i: Int, resting: Boolean = false) {
    val sheet = pad.sheets[i]
    val paper = tonedPaper(sheet.paper)
    val surface = MaterialTheme.colorScheme.surface
    val shape = stickerShape(sheet.paper, sheet.shape)
    val name = stringResource(sheet.name)
    Box(
        Modifier.zIndex(1f).offset { pad.pad(i).topLeft.let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }.size(PadSize)
            .semantics {
                contentDescription = name
                role = Role.Button
                onClick { pad.tap(i) }
            }
            .layout { measurable, _ ->
                val own = PadSize.roundToPx()
                val layer = (PadSize + StackBleed).roundToPx()
                val placeable = measurable.measure(Constraints.fixed(layer, layer))
                layout(own, own) { placeable.place(0, 0) }
            }
            .graphicsLayer {
                transformOrigin = TransformOrigin(PadSize.toPx() / 2f / size.width, PadSize.toPx() / 2f / size.height)
                translationY = pad.trayShift
                scaleX = pad.popScale(i)
                scaleY = pad.popScale(i)
                alpha = pad.popAlpha(i, resting)
                rotationZ = padTilt(i)
            }.drawBehind {
                val side = Size(PadSize.toPx(), PadSize.toPx())
                val outline = Path().apply { addOutline(shape.createOutline(side, layoutDirection, this@drawBehind)) }
                val top = if (!resting && pad.active == i && !pad.draft.handoff.shelving) 0 else 1
                for (k in STACK_COPIES downTo top) {
                    val at = StackStep.toPx() * k
                    translate(at, at) { drawPath(outline, lerp(paper, surface, STACK_MIX * k)) }
                }
            },
    )
}

@Composable
private fun PadSheet(pad: StickerPad, i: Int, modifier: Modifier = Modifier, resting: Boolean = false) {
    val sheet = pad.sheets[i]
    val paper = tonedPaper(sheet.paper)
    val scrim = MaterialTheme.colorScheme.scrim
    val shape = stickerShape(sheet.paper, sheet.shape)
    val back = lerp(paper, scrim, 0.14f)
    val corner = remember(sheet) { padCorner(sheet.paper, sheet.shape) }
    val rim = remember(sheet) { stickerRim(sheet.paper, sheet.shape) }
    val marks = if (!resting && pad.active == i && pad.draft.handoff.shelving) artMarks(pad.draft.art()) else null
    fun curl() = if (!resting && pad.active == i) pad.curl else 0f
    fun landing() = if (!resting && pad.active == i) pad.flight.value.coerceIn(0f, 1f) else 0f
    val flat by remember(pad, i, resting) { derivedStateOf { !resting && pad.active == i && pad.flying && pad.curl <= 0f } }
    Box(
        modifier.offset { pad.pad(i).topLeft.let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }.size(PadSize).graphicsLayer {
            if (!resting && pad.active == i) {
                val rect = pad.sheetRect()
                val placed = pad.pad(i).topLeft.let { Offset(it.x.roundToInt().toFloat(), it.y.roundToInt().toFloat()) }
                val scale = rect.width / size.width
                translationX = rect.center.x - placed.x - size.width / 2f
                translationY = rect.center.y - placed.y - size.height / 2f
                scaleX = scale
                scaleY = scale
                rotationZ = pad.tilt.value + pad.kickOf(i)
            } else {
                translationY = pad.trayShift
                scaleX = pad.popScale(i)
                scaleY = pad.popScale(i)
                alpha = pad.popAlpha(i, resting)
                rotationZ = padTilt(i)
            }
        }.then(
            if (flat) {
                Modifier
            } else {
                Modifier.drawBehind {
                    drawPadFold(rim, corner, pad.foldDir, curl(), back, shape) { drawPaperBody(shape, paper) {} }
                }
            },
        ).testTag(padSheetTag(i)),
    ) {
        if (flat) FlatSheet(pad, shape, paper, marks, { landing() })
    }
}

// The shadow is the editor paper's own (StickerPaper), cast at the landing size, so the paper takes over unchanged.
@Composable
private fun BoxScope.FlatSheet(pad: StickerPad, shape: Shape, paper: Color, marks: (DrawScope.(Rect) -> Unit)?, landing: () -> Float) {
    val shadow = paperShadowAlpha()
    Box(
        Modifier.matchParentSize().layout { measurable, constraints ->
            val drawn = pad.landingSize
            val w = drawn.width.roundToInt().coerceAtLeast(1)
            val h = drawn.height.roundToInt().coerceAtLeast(1)
            val placeable = measurable.measure(Constraints.fixed(w, h))
            layout(constraints.maxWidth, constraints.maxHeight) {
                placeable.placeWithLayer(0, 0) {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = constraints.maxWidth / w.toFloat()
                    scaleY = constraints.maxHeight / h.toFloat()
                }
            }
        },
    ) {
        Canvas(Modifier.matchParentSize().paperShadow(shape) { shadow * landing() }) { drawPaperBody(shape, paper) {} }
        if (marks != null) {
            Canvas(
                Modifier.matchParentSize().graphicsLayer {
                    alpha = shelvedInk(landing())
                    compositingStrategy = CompositingStrategy.Offscreen
                },
            ) { marks(stickerSquare(size.width, size.height).inset()) }
        }
    }
}

internal fun shelvedInk(flight: Float): Float = ((flight - 0.5f) / 0.5f).coerceIn(0f, 1f)

internal fun editorShown(rise: Float): Float = ((rise - CROSSFADE_FROM) / (1f - CROSSFADE_FROM)).coerceIn(0f, 1f)
