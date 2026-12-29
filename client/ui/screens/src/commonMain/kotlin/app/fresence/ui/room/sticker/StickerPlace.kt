package app.fresence.ui.room.sticker

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import app.fresence.card.sticker.StickerArt
import app.fresence.card.sticker.StickerInks
import app.fresence.card.sticker.StickerPaper
import app.fresence.card.sticker.StickerPapers
import app.fresence.card.sticker.rememberWordsLayout
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_redo
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.sticker_eraser
import app.fresence.ui.resources.sticker_pen
import app.fresence.ui.room.clip.fill
import app.fresence.ui.room.clip.flying
import app.fresence.ui.room.clip.on
import app.fresence.ui.room.clip.slot
import app.fresence.ui.room.label
import app.fresence.ui.season.LocalSeason
import app.fresence.uikit.BackHandler
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.handCursor
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.returnsFocus
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Sticker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

const val PLACE_PAPER_TAG = "sticker-place-paper"
const val PLACE_DIM_TAG = "sticker-place-dim"

private const val DIM_ALPHA = 0.5f
private const val PAPER_TILT = -2f
private const val FILL_FROM = 0.9f
private const val TURN_DIP = 0.06f
private const val TURN_CAMERA = 12f
private const val TOOLS_FROM = 0.6f
private const val CARET_ON_MS = 530
private const val ACTION_FROM = 0.9f
private const val TOOL_OFF_ALPHA = 0.38f
private val PlacePaper = 180.dp
private val PaperLeft = 120.dp
private val PaperUp = 216.dp
private val PlaceArc = 48.dp
private val PlaceMargin = 16.dp
private val ToolsGap = 12.dp
private val KindSide = 40.dp
private val KindSheet = 28.dp
private val KindPicked = 30.dp
private val KindRing = 2.dp
private val KindRingMax = 44.dp
private val TouchAround = 24.dp

private enum class PlacePhase { OPENING, OPEN, STICKING, CANCELLING }

@Stable
private class Placing(
    private val scope: CoroutineScope,
    private val draft: StickerDraft,
    private val density: Density,
    private val haptics: Haptics,
    private val effects: FiniteAnimationSpec<Float>,
) {
    val over = draft.continued
    var phase by mutableStateOf(PlacePhase.OPENING)
    private var coversViewer by mutableStateOf(false)
    val fill = Animatable(if (over == null) 0f else 1f)
    val grow = Animatable(0f)
    private val press = Animatable(1f)
    val turn = Animatable(0f)
    var picked by mutableStateOf<PaperKind?>(null)
    private var home by mutableStateOf<Rect?>(null)
    var origin by mutableStateOf(Offset.Zero)
    var area by mutableStateOf(Size.Zero)
    var tools by mutableStateOf(Size.Zero)
    private var turning: Job? = null

    init {
        if (over != null) draft.arrival = { if (coversViewer) 1f else grow.value }
    }

    val paperPx: Float = over?.from?.width ?: with(density) { PlacePaper.toPx() }
    val paperSide = with(density) { paperPx.toDp() }
    val sticking: Boolean get() = phase == PlacePhase.STICKING
    val open: Boolean get() = phase == PlacePhase.OPEN

    private fun slot(): Rect? = draft.card?.takeIf { it.isAttached }?.let { Rect(it.positionInRoot(), it.size.toSize()) }
        ?.let { stickerSlot(it, density, draft.stack + 1) }?.translate(-origin)

    private fun viewed(): Rect? = over?.from?.translate(-origin)

    fun centre(): Offset {
        val from = viewed()
        if (from != null) return if (area == Size.Zero) from.center else with(density) { placeWithin(from.center, paperPx, area, tools) }
        return home?.let { density.placeCentre(it, area, tools) } ?: Offset(area.width / 2, area.height / 2)
    }

    fun GraphicsLayerScope.placePaper() {
        val g = grow.value
        val inViewer = viewed()?.takeUnless { sticking }
        val from = inViewer ?: slot() ?: home ?: Rect(centre(), Size(paperPx, paperPx))
        val arc = if (inViewer == null) PlaceArc.toPx() * sin(PI.toFloat() * g.coerceIn(0f, 1f)) else 0f
        val at = lerp(from.center, centre(), g) - Offset(0f, arc)
        val lift = if (sticking) press.value else g
        val scale = lerp(from.width, paperPx, g) / paperPx * (1f + (LAND_LIFT - 1f) * lift) * lerp(FILL_FROM, 1f, fill.value)
        translationX = at.x - centre().x
        translationY = at.y - centre().y
        scaleX = scale
        scaleY = scale
        rotationZ = lerp(over?.tilt?.takeIf { inViewer != null } ?: stickerTilt(draft.stack), PAPER_TILT, g)
        alpha = fill.value.coerceIn(0f, 1f)
    }

    suspend fun appear() {
        draft.pickTool(StickerTool.PEN)
        snapshotFlow { area }.first { it != Size.Zero }
        home = viewed() ?: slot()
        fill.animateTo(1f, effects)
        grow.animateTo(1f, Motion.panel(Motion.RestFraction))
        phase = PlacePhase.OPEN
    }

    fun cancel(close: () -> Unit) {
        if (phase != PlacePhase.OPENING && !open) return
        phase = PlacePhase.CANCELLING
        coversViewer = false
        scope.launch {
            grow.animateTo(0f, Motion.panel(Motion.RestFraction))
            if (over == null) fill.animateTo(0f, effects)
            draft.keep()
            close()
        }
    }

    fun send(stick: suspend (StickerDraft, Sticker) -> Boolean) {
        if (!open || !draft.hasContent) return
        val sticker = draft.sticker()
        draft.flying = true
        phase = PlacePhase.STICKING
        coversViewer = over != null
        val nowhereToLand = over != null && slot() == null
        scope.launch {
            if (nowhereToLand) fill.animateTo(0f, effects) else land()
            val sent = stick(draft, sticker)
            draft.flying = sent
            if (!sent) {
                phase = PlacePhase.OPENING
                if (nowhereToLand) fill.animateTo(1f, effects)
                grow.animateTo(1f, Motion.panel(Motion.RestFraction))
                phase = PlacePhase.OPEN
            }
        }
    }

    private suspend fun land() {
        press.snapTo(1f)
        grow.animateTo(0f, Motion.paperLand)
        haptics.play(Haptic.STICKER_LANDED)
        press.animateTo(0f, LandPress)
    }

    val dim: Float
        get() = when {
            over == null -> DIM_ALPHA * grow.value
            coversViewer -> OVER_DIM * grow.value * fill.value
            else -> veilOverViewer(grow.value)
        }.coerceIn(0f, 1f)
    val toolsGone: Boolean by derivedStateOf { sticking && grow.value <= TOOLS_FROM }

    fun pick(sheet: PaperKind) {
        if (!open || (draft.paper == sheet.paper && draft.shape == sheet.shape && picked == null)) return
        turning?.cancel()
        picked = sheet
        turning = scope.launch {
            var swapped = false
            turn.snapTo(0f)
            turn.animateTo(1f, Motion.paperTurn) {
                if (!swapped && value >= 0.5f) {
                    swapped = true
                    draft.paper = sheet.paper
                    draft.shape = sheet.shape
                }
            }
            turn.snapTo(0f)
            picked = null
        }
    }
}

internal fun Density.placeCentre(home: Rect, area: Size, tools: Size): Offset {
    val paper = PlacePaper.toPx()
    val margin = PlaceMargin.toPx()
    val below = paper / 2 + ToolsGap.toPx() + tools.height
    val x = home.center.x - PaperLeft.toPx()
    val above = home.center.y - PaperUp.toPx()
    val under = home.bottom + margin + paper / 2
    val y = if (above - paper / 2 < margin && under + below <= area.height - margin) under else above
    return placeWithin(Offset(x, y), paper, area, tools)
}

private fun Density.placeWithin(at: Offset, paper: Float, area: Size, tools: Size): Offset {
    val margin = PlaceMargin.toPx()
    val half = maxOf(paper, tools.width) / 2
    val below = paper / 2 + ToolsGap.toPx() + tools.height
    return Offset(
        at.x.coerceIn(margin + half, (area.width - margin - half).coerceAtLeast(margin + half)),
        at.y.coerceIn(margin + paper / 2, (area.height - margin - below).coerceAtLeast(margin + paper / 2)),
    )
}

@Composable
internal fun BoxScope.StickerPlaceEditor(draft: StickerDraft, onStick: suspend (StickerDraft, Sticker) -> Boolean, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val effects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val haptics = rememberHaptics()
    val scrim = MaterialTheme.colorScheme.scrim
    val stick by rememberUpdatedState(onStick)
    val close by rememberUpdatedState(onClose)
    val placing = remember(draft) { Placing(scope, draft, density, haptics, effects) }
    val over = placing.over
    val shapes = LocalSeason.current?.shapes.orEmpty()
    val sheets = remember(shapes) { paperKinds(shapes) }
    fun cancel() = placing.cancel { close() }
    fun send() = placing.send { from, sticker -> stick(from, sticker) }
    LaunchedEffect(placing) { placing.appear() }
    val open = placing.open
    val layout = rememberWordsLayout()
    val words = remember(draft, layout) { draft.words.also { it.layout = layout } }
    val field = remember(draft) { PaperField(draft) }
    val writing = draft.tool == StickerTool.TEXT
    LaunchedEffect(open) { if (open) draft.field.requestFocus() }
    BackHandler(placing.phase == PlacePhase.OPENING || open, onBack = { cancel() })
    Box(
        Modifier.matchParentSize().onGloballyPositioned {
            placing.origin = it.positionInRoot()
            placing.area = it.size.toSize()
        }.then(if (placing.sticking) Modifier else Modifier.returnsFocus(draft.field) { placing.open })
            .onPreviewKeyEvent { draft.takesKey(it) { send() } },
    ) {
        Box(
            Modifier.matchParentSize().testTag(PLACE_DIM_TAG).drawBehind { drawRect(scrim, alpha = placing.dim) }
                .dismisses(over != null || !placing.sticking) { cancel() },
        )
        Box(
            Modifier.offset { (placing.centre() - Offset(placing.paperPx / 2, placing.paperPx / 2)).round() }.size(placing.paperSide)
                .graphicsLayer { with(placing) { placePaper() } }.testTag(PLACE_PAPER_TAG),
        ) {
            Box(
                Modifier.matchParentSize().graphicsLayer {
                    val t = placing.turn.value
                    rotationY = if (t < 0.5f) 180f * t else 180f * (1f - t)
                    cameraDistance = TURN_CAMERA * this.density
                    val dip = 1f - TURN_DIP * sin(PI.toFloat() * t)
                    scaleX = dip
                    scaleY = dip
                }.then(if (placing.sticking || writing) Modifier else Modifier.mousePen(draft, haptics, open)),
            ) {
                DraftPaper(draft, Modifier.matchParentSize())
                if (open && writing && !words.picked) PaperCaret(draft, field.typed.selection.end)
                if (open && !writing) InkCursor(draft, Modifier.matchParentSize())
            }
            if (open && writing) WordsArea(draft, placing.paperSide) { cancel() }
            FullNote(draft, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
        }
        BasicTextField(
            value = field.typed,
            onValueChange = { next ->
                if (!writing && next.text != words.typed) draft.pickTool(StickerTool.TEXT)
                field.change(next)
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { words.picked = words.typed.isNotBlank() }),
            modifier = Modifier.size(1.dp).alpha(0f).focusRequester(draft.field).testTag("sticker-place-field"),
        )
        if (over != null && !placing.toolsGone) OnTitle(over.by, Modifier.abovePaper(placing).risingIn(placing))
        if (!placing.toolsGone) {
            Column(
                Modifier.offset {
                    val c = placing.centre()
                    IntOffset((c.x - placing.tools.width / 2).roundToInt(), (c.y + placing.paperPx / 2 + ToolsGap.toPx()).roundToInt())
                }.onSizeChanged { placing.tools = it.toSize() }.risingIn(placing),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (over == null) {
                    KindStrip(sheets, placing.picked ?: sheets.firstOrNull { it.paper == draft.paper && it.shape == draft.shape }, { placing.pick(it) }) {
                        InkStrip(draft)
                    }
                } else {
                    ToolPill { InkStrip(draft) }
                }
                PlaceTools(draft) { send() }
            }
        }
    }
}

private fun Modifier.risingIn(placing: Placing) = graphicsLayer {
    val shown = ((placing.grow.value - TOOLS_FROM) / (1f - TOOLS_FROM)).coerceIn(0f, 1f)
    alpha = shown * placing.fill.value.coerceIn(0f, 1f)
    translationY = (1f - shown) * ToolsGap.toPx()
}

private fun Modifier.abovePaper(placing: Placing) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) {
        val c = placing.centre()
        val above = c.y - placing.paperPx / 2 - ToolsGap.toPx() - placeable.height
        placeable.place((c.x - placeable.width / 2).roundToInt(), above.roundToInt().coerceAtLeast(0))
    }
}

private fun Modifier.dismisses(live: Boolean, onDismiss: () -> Unit): Modifier = if (live) {
    clickable(interactionSource = null, indication = null, onClick = onDismiss)
} else {
    this
}

@Composable
private fun PlaceTools(draft: StickerDraft, onStick: () -> Unit) {
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        fun toggle(tool: StickerTool) = draft.pickTool(if (draft.tool == tool) StickerTool.TEXT else tool)
        ToolButton("undo", Res.string.action_undo, enabled = draft.canUndo, onClick = draft::undo)
        Spacer(Modifier.width(8.dp))
        ToolButton("redo", Res.string.action_redo, enabled = draft.canRedo, onClick = draft::redo)
        Spacer(Modifier.width(12.dp))
        ToolButton("draw", Res.string.sticker_pen, draft.tool == StickerTool.PEN) { toggle(StickerTool.PEN) }
        Spacer(Modifier.width(8.dp))
        ToolButton("ink_eraser", Res.string.sticker_eraser, draft.tool == StickerTool.ERASER) { toggle(StickerTool.ERASER) }
        Spacer(Modifier.width(12.dp))
        StickSlot(draft, onStick, draft::restoreKept)
    }
}

@Composable
private fun StickSlot(draft: StickerDraft, onStick: () -> Unit, onRestore: () -> Unit) {
    val motion = MaterialTheme.motionScheme
    val shown = fadeIn(motion.fastEffectsSpec()) + scaleIn(Motion.panel(Motion.RestFraction), ACTION_FROM)
    val hidden = fadeOut(motion.fastEffectsSpec()) + scaleOut(Motion.panel(Motion.RestFraction), ACTION_FROM)
    val restoring = !draft.hasContent && draft.kept != null
    AnimatedContent(restoring, transitionSpec = { shown togetherWith hidden }, contentAlignment = Alignment.Center) { offer ->
        if (offer) RestoreButton(onRestore) else StickButton(draft, onStick)
    }
}

@Composable
internal fun caretBlink(): State<Float> = rememberInfiniteTransition().animateFloat(
    1f,
    0f,
    infiniteRepeatable(
        keyframes {
            durationMillis = CARET_ON_MS * 2
            1f at CARET_ON_MS - 1
            0f at CARET_ON_MS
        },
    ),
)

@Composable
private fun BoxScope.WordsArea(draft: StickerDraft, paper: Dp, onOutside: () -> Unit) {
    val density = LocalDensity.current
    val outside by rememberUpdatedState(onOutside)
    val side = with(density) { paper.toPx() }
    val area = with(density) { (paper + TouchAround * 2).toPx() }
    val touch = remember(side, area, density) { PaperTouch(Rect(Offset(area / 2, area / 2), side / 2), density) }
    Box(
        Modifier.align(Alignment.Center).requiredSize(paper + TouchAround * 2).pointerInput(draft, touch) {
            awaitEachGesture { touchWords(draft, touch) { if (!tapped(draft, it) && it == PaperSpot.OUTSIDE) outside() } }
        },
    ) {
        if (draft.words.picked) PickedFrame(draft, touch)
    }
}

@Composable
private fun KindStrip(sheets: List<PaperKind>, picked: PaperKind?, onPick: (PaperKind) -> Unit, inks: @Composable () -> Unit) {
    ToolPill {
        sheets.forEachIndexed { i, sheet ->
            if (i == StickerPapers.size) StripDivider()
            val chosen = sheet === picked
            Tooltip(stringResource(sheet.name)) {
                KindSwatch(sheet, chosen, if (chosen) KindPicked else KindSheet, { onPick(sheet) }, Modifier.size(KindSide))
            }
        }
        StripDivider()
        inks()
    }
}

@Composable
internal fun KindSwatch(sheet: PaperKind, chosen: Boolean, paper: Dp, onPick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val name = stringResource(sheet.name)
    Box(
        modifier.drawBehind {
            val ring = minOf(size.minDimension, KindRingMax.toPx())
            if (chosen) drawCircle(colors.primary, (ring - KindRing.toPx()) / 2, style = Stroke(KindRing.toPx()))
        }.clip(CircleShape).handCursor().clickable(role = Role.RadioButton, onClick = onPick)
            .semantics {
                contentDescription = name
                selected = chosen
            },
        contentAlignment = Alignment.Center,
    ) {
        StickerPaper(StickerArt(sheet.paper, emptyList(), sheet.shape), Modifier.size(paper), described = false)
    }
}

@Composable
private fun ToolPill(content: @Composable () -> Unit) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 3.dp) {
        Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) { content() }
    }
}

@Composable
internal fun StripDivider() = Box(Modifier.padding(horizontal = 4.dp).size(1.dp, 24.dp).background(MaterialTheme.colorScheme.outlineVariant))

@Composable
private fun InkStrip(draft: StickerDraft) {
    Row(Modifier.graphicsLayer { alpha = if (draft.tool == StickerTool.ERASER) INKS_DIMMED else 1f }) {
        StickerInks.forEach { InkDot(draft, it) }
    }
}

@Composable
private fun ToolButton(symbol: String, label: StringResource, on: Boolean? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val name = stringResource(label)
    Tooltip(name) {
        Surface(
            onClick = onClick,
            modifier = Modifier.size(48.dp).semantics {
                role = if (on == null) Role.Button else Role.Checkbox
                if (on != null) selected = on
            },
            enabled = enabled,
            shape = CircleShape,
            color = if (on == true) colors.primaryContainer else colors.surfaceContainerHighest,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Symbol(symbol, Modifier.alpha(if (enabled) 1f else TOOL_OFF_ALPHA), size = 24.dp, contentDescription = name)
            }
        }
    }
}

private fun Offset.round() = IntOffset(x.roundToInt(), y.roundToInt())
