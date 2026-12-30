package app.fresence.ui.room.sticker

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import app.fresence.card.sticker.STICKER_INSET
import app.fresence.card.sticker.inkColor
import app.fresence.card.sticker.paperInk
import app.fresence.card.sticker.rememberWordsLayout
import app.fresence.ui.input.excludeSystemGestures
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.exchange_step
import app.fresence.ui.resources.sticker_full
import app.fresence.ui.resources.sticker_on_title
import app.fresence.ui.resources.sticker_pen
import app.fresence.ui.resources.sticker_remove_text
import app.fresence.ui.resources.sticker_text
import app.fresence.ui.resources.sticker_turn_text
import app.fresence.uikit.BackHandler
import app.fresence.uikit.FrameAction
import app.fresence.uikit.Haptic
import app.fresence.uikit.LayerBack
import app.fresence.uikit.LayerBackHandler
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.NoticeSlot
import app.fresence.uikit.Symbol
import app.fresence.uikit.awaitDrawn
import app.fresence.uikit.fingerTaps
import app.fresence.uikit.leaveOnDone
import app.fresence.uikit.pressable
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.safeDrawingAboveKeyboard
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.PaperKnob
import app.fresence.uikit.theme.Settle
import app.fresence.uikit.theme.SettleValue
import fresence.content.v1.Ink
import fresence.content.v1.Sticker
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

const val PHONE_FIELD_TAG = "sticker-field"
internal const val CARET_TAG = "sticker-caret"
const val PHONE_KNOB_TAG = "sticker-knob"

private const val DIM = 0.6f
internal const val OVER_DIM = 0.8f
private val WrittenPaper = 250.dp
private val DrawnPaper = 304.dp
private val PaperMargin = 12.dp
private val TitleRoom = 48.dp
private val RiseFrom = 24.dp
private val CaretWidth = 2.dp
private val FrameLine = 1.5.dp
private val FrameCorner = 12.dp
private val FrameDash = 6.dp
private val FrameGap = 4.dp
private val ButtonGap = 8.dp

private class EditorFocus(private val field: FocusRequester, private val focus: FocusManager, private val keyboard: SoftwareKeyboardController?) {
    fun type() {
        field.requestFocus()
        keyboard?.show()
    }

    fun rest() {
        focus.clearFocus()
        keyboard?.hide()
    }
}

internal fun veilOverViewer(shown: Float, editor: Float = OVER_DIM): Float {
    val clear = shown.coerceIn(0f, 1f)
    val together = lerp(VEIL_ALPHA, editor, clear)
    return (1f - (1f - together) / (1f - VEIL_ALPHA * (1f - clear))).coerceIn(0f, 1f)
}

@Stable
private class PhoneStage(private val draft: StickerDraft, val flight: Flight, private val progress: SettleValue) {
    val over = draft.continued
    val back = if (over == null) LayerBack() else LayerBack.scrub({ progress.value }, { progress.velocity }, progress::stop) { 1f - BACK_REACH * it }
    var area by mutableStateOf(Rect.Zero)
    var leaving by mutableStateOf(false)
    private val papers = mutableStateMapOf<Mechanic, LayoutCoordinates>()
    private val paper: LayoutCoordinates? get() = papers[draft.mechanic]

    init {
        draft.arrival = { shown }
    }

    val live: Boolean get() = !leaving && !flight.lifted
    val arriving: Boolean get() = progress.running
    val shown: Float get() = if (over != null && back.active) back.value else progress.value
    private val clear: Float get() = shown.coerceIn(0f, 1f)
    val visible: Float get() = clear * flight.chrome.value

    fun veil(asking: Float): Float {
        if (over == null) return lerp(DIM, VEIL_ALPHA, asking) * visible * (1f - (back.value / area.height.coerceAtLeast(1f)).coerceIn(0f, 1f))
        return veilOverViewer(clear, lerp(OVER_DIM, VEIL_ALPHA, asking)) * flight.chrome.value
    }

    val sheet: Modifier = if (over != null) {
        Modifier
    } else {
        Modifier.graphicsLayer {
            alpha = visible
            translationY = back.value + (1f - shown) * RiseFrom.toPx()
        }
    }

    val chrome: Modifier = if (over == null) {
        Modifier
    } else {
        Modifier.graphicsLayer {
            alpha = visible
            translationY = (1f - shown) * RiseFrom.toPx()
        }
    }

    val arrives: Modifier = if (over == null) {
        Modifier
    } else {
        Modifier.graphicsLayer {
            val to = rectOf(paper) ?: return@graphicsLayer
            val at = between(over, to)
            scaleX = at.width / to.width
            scaleY = scaleX
            translationX = at.center.x - to.center.x
            translationY = at.center.y - to.center.y
            rotationZ = over.tilt * (1f - shown)
        }
    }

    private fun between(over: Continued, paper: Rect): Rect = lerp(over.from.translate(-area.topLeft), paper, shown)

    private fun rectOf(place: LayoutCoordinates?): Rect? {
        val at = place?.takeIf { it.isAttached && it.size.width > 0 } ?: return null
        return Rect(at.positionInRoot() - area.topLeft, at.size.toSize())
    }

    fun placed(on: Mechanic, at: LayoutCoordinates) {
        papers[on] = at
        if (flight.lifted) rectOf(paper)?.let { flight.slot = it }
    }

    fun aim() {
        flight.card = { rectOf(draft.card) }
        flight.stack = draft.stack
    }

    fun leave(focus: EditorFocus) {
        if (!live) return
        leaving = true
        focus.rest()
        if (over == null) back.close(area.height)
    }

    fun arrive() {
        if (!leaving) progress.settle(1f)
    }

    fun released(at: Float, speed: Float) {
        if (over == null) return
        progress.follow(at)
        progress.settle(if (leaving) 0f else 1f, speed)
    }

    suspend fun returned() {
        if (progress.running && progress.target == 0f) progress.await() else progress.settleTo(0f)
    }

    fun send(focus: EditorFocus, onContact: () -> Unit, stick: suspend (StickerDraft, Sticker) -> Boolean) {
        if (!live || !draft.canStick) return
        draft.words.picked = false
        val slot = rectOf(paper) ?: return
        flight.slot = if (over == null) slot else between(over, slot)
        val sticker = draft.toStick()
        draft.flying = true
        focus.rest()
        flight.release(stickerTilt(draft.stack), onContact = onContact) {
            stick(draft, sticker).also { draft.flying = it }
        }
    }
}

@Composable
private fun rememberPhoneStage(draft: StickerDraft): PhoneStage {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val spec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    return remember(draft) { PhoneStage(draft, Flight(scope, density, spec), Settle(0f, scope, Motion.panel(Motion.RestFraction))) }.also { it.aim() }
}

@Composable
internal fun BoxScope.StickerPhoneEditor(draft: StickerDraft, onStick: suspend (StickerDraft, Sticker) -> Boolean, onClose: () -> Unit) {
    val stage = rememberPhoneStage(draft)
    val haptics = rememberHaptics()
    val stick by rememberUpdatedState(onStick)
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val focus = remember(draft, focusManager, keyboard) { EditorFocus(draft.field, focusManager, keyboard) }
    val scrim = MaterialTheme.colorScheme.scrim
    val filming = remember(draft) { AskFilming() }
    val asking = animateFloatAsState(if (draft.mechanic == Mechanic.EXCHANGE) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec())
    StageMotion(draft, stage, focus, onClose)
    Box(
        Modifier.matchParentSize().onGloballyPositioned { stage.area = Rect(it.positionInRoot(), it.size.toSize()) }.drawBehind {
            drawRect(scrim, alpha = stage.veil(asking.value))
        }.pressable(role = null, hover = false, indication = null) { stage.leave(focus) },
    )
    Column(
        Modifier.matchParentSize().then(stage.sheet).windowInsetsPadding(WindowInsets.safeDrawingAboveKeyboard),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Crossfade(draft.mechanic, Modifier.weight(1f).fillMaxWidth(), MaterialTheme.motionScheme.fastEffectsSpec()) { mechanic ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val placed = { at: LayoutCoordinates -> stage.placed(mechanic, at) }
                when (mechanic) {
                    Mechanic.PLAIN -> PlainSticker(draft, stage, focus, placed)
                    Mechanic.EXCHANGE -> ExchangeAskPanel(draft, stage.live && !filming.on, filming.refused, placed) {
                        focus.rest()
                        filming.start()
                    }
                }
            }
        }
        EditorButtons(draft, stage.chrome) { stage.send(focus, { haptics.play(Haptic.STICKER_LANDED) }) { sent, sticker -> stick(sent, sticker) } }
    }
    AskCameraLayer(draft, filming)
    if (stage.flight.lifted) FlyingPaper(draft, stage.flight)
}

@Composable
private fun ColumnScope.PlainSticker(draft: StickerDraft, stage: PhoneStage, focus: EditorFocus, placed: (LayoutCoordinates) -> Unit) {
    PaperArea(
        draft,
        stage,
        onTap = { spot ->
            when {
                tapped(draft, spot) -> focus.type()
                spot == PaperSpot.OUTSIDE -> stage.leave(focus)
            }
        },
        placed,
        Modifier.weight(1f).fillMaxWidth(),
    )
    PanelSlot(draft, stage.chrome)
    if (draft.continued == null) PaperSwatches(draft)
}

@Composable
private fun StageMotion(draft: StickerDraft, stage: PhoneStage, focus: EditorFocus, onClose: () -> Unit) {
    val writing = draft.mechanic == Mechanic.PLAIN && draft.tool == StickerTool.TEXT
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(stage) {
        awaitDrawn()
        stage.arrive()
    }
    LaunchedEffect(draft, writing) { if (writing) focus.type() else focus.rest() }
    MarkFrames(FrameAction.EDITOR_SHEET) { stage.arriving }
    val closed = {
        draft.keep()
        close()
    }
    LaunchedEffect(stage.leaving) {
        if (!stage.leaving || stage.over == null) return@LaunchedEffect
        stage.returned()
        closed()
    }
    LayerBackHandler(
        stage.back,
        open = stage.live,
        travel = { if (stage.over == null) stage.area.height else 1f },
        action = FrameAction.EDITOR_SHEET,
        onCommit = { at, speed ->
            stage.leaving = true
            stage.released(at, speed)
        },
        onCancel = stage::released,
        closed = closed,
    )
    BackHandler(stage.flight.lifted) {}
}

@Composable
private fun PanelSlot(draft: StickerDraft, modifier: Modifier = Modifier) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        draft.tool != StickerTool.TEXT,
        modifier,
        enter = expandVertically(Motion.panel(IntSize.VisibilityThreshold)) + fadeIn(motion.fastEffectsSpec()),
        exit = shrinkVertically(Motion.panel(IntSize.VisibilityThreshold)) + fadeOut(motion.fastEffectsSpec()),
    ) {
        Box(Modifier.widthIn(max = EditorMaxWidth).padding(horizontal = PaperMargin).height(InkPanelHeight), Alignment.BottomCenter) { InkPanel(draft) }
    }
}

@Composable
private fun EditorButtons(draft: StickerDraft, modifier: Modifier = Modifier, send: () -> Unit) = Row(
    modifier.widthIn(max = EditorMaxWidth).fillMaxWidth().padding(horizontal = PaperMargin, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (draft.mechanic == Mechanic.PLAIN) ToolButton(draft, Modifier.padding(end = ButtonGap))
    val camera = draft.camera != null
    if (draft.mechanics(camera).size > 1) {
        RoundButton("note_stack", Res.string.exchange_step, { draft.step(camera) }, enabled = !draft.flying)
    }
    Spacer(Modifier.weight(1f))
    StickButton(draft) { send() }
}

@Composable
private fun ToolButton(draft: StickerDraft, modifier: Modifier = Modifier) {
    if (draft.tool == StickerTool.TEXT) {
        RoundButton("draw", Res.string.sticker_pen, { draft.pickTool(StickerTool.PEN) }, modifier)
    } else {
        RoundButton("keyboard", Res.string.sticker_text, { draft.pickTool(StickerTool.TEXT) }, modifier)
    }
}

internal fun tapped(draft: StickerDraft, spot: PaperSpot): Boolean {
    val wasPicked = draft.words.picked
    if (spot == PaperSpot.REMOVE) draft.removeWords()
    draft.words.picked = spot == PaperSpot.WORDS || spot == PaperSpot.KNOB
    return spot != PaperSpot.OUTSIDE || wasPicked
}

@Stable
internal class PaperField(private val draft: StickerDraft) {
    private var value by mutableStateOf(atEnd())
    var focused by mutableStateOf(false)

    val typed: TextFieldValue get() = value.takeIf { it.text == draft.words.typed } ?: atEnd()

    fun change(next: TextFieldValue) {
        if (next.text == draft.words.typed || draft.write(next.text)) value = next
    }

    private fun atEnd() = TextFieldValue(draft.words.typed, TextRange(draft.words.typed.length))
}

@Stable
private class PaperRoom(private val margin: Float) {
    var room by mutableStateOf(Size.Zero)
    var side by mutableFloatStateOf(0f)

    val paper: Rect get() = Rect(Offset((room.width - side) / 2f, room.height - margin - side), Size(side, side))
}

@Composable
private fun PaperArea(draft: StickerDraft, stage: PhoneStage, onTap: (PaperSpot) -> Unit, placed: (LayoutCoordinates) -> Unit, modifier: Modifier = Modifier) {
    val layout = rememberWordsLayout()
    val words = remember(draft, layout) { draft.words.also { it.layout = layout } }
    val live = stage.live
    val writing = live && draft.tool == StickerTool.TEXT
    val density = LocalDensity.current
    val tap by rememberUpdatedState(onTap)
    val room = remember(density) { PaperRoom(with(density) { PaperMargin.toPx() }) }
    val field = remember(draft) { PaperField(draft) }
    val haptics = rememberHaptics()
    Box(modifier) {
        BasicTextField(
            value = field.typed,
            onValueChange = field::change,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = leaveOnDone(),
            modifier = Modifier.align(Alignment.Center).size(1.dp).alpha(0f).focusRequester(draft.field)
                .onFocusChanged { field.focused = it.isFocused }.testTag(PHONE_FIELD_TAG),
        )
        Box(
            Modifier.matchParentSize().onSizeChanged { room.room = it.toSize() }.testTag("sticker-area").fingerTaps(draft, live && !writing) { fingers ->
                if (draft.stepBy(fingers)) haptics.play(Haptic.CHOICE_PICKED)
            }.pointerInput(draft, live, room) {
                if (live) awaitEachGesture { touchWords(draft, PaperTouch(room.paper, this@pointerInput)) { tap(it) } }
            },
            contentAlignment = Alignment.BottomCenter,
        ) {
            PaperCanvas(draft, stage, Modifier.onSizeChanged { room.side = it.width.toFloat() }.onGloballyPositioned(placed)) {
                if (writing && field.focused && !words.picked) PaperCaret(draft, field.typed.selection.end)
            }
            if (writing && words.picked && room.side > 0f) PickedFrame(draft, PaperTouch(room.paper, density))
        }
        AbovePaper(draft, room, stage.chrome.align(Alignment.TopCenter))
        NoticeSlot(Modifier.align(Alignment.TopCenter), top = 0.dp, bottom = 8.dp)
    }
}

@Composable
private fun AbovePaper(draft: StickerDraft, room: PaperRoom, modifier: Modifier = Modifier) {
    val motion = MaterialTheme.motionScheme
    Box(
        modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) {
                placeable.place(0, (room.paper.top.roundToInt() - placeable.height - PaperMargin.roundToPx()).coerceAtLeast(0))
            }
        },
        Alignment.BottomCenter,
    ) {
        draft.continued?.let { over ->
            AnimatedVisibility(!draft.full, enter = fadeIn(motion.fastEffectsSpec()), exit = fadeOut(motion.fastEffectsSpec())) {
                OnTitle(over.by, Modifier.padding(horizontal = PaperMargin))
            }
        }
        FullNote(draft)
    }
}

@Composable
internal fun OnTitle(by: String, modifier: Modifier = Modifier) {
    Text(
        stringResource(Res.string.sticker_on_title, by),
        modifier,
        Color.White,
        overflow = TextOverflow.Ellipsis,
        maxLines = 1,
        style = MaterialTheme.typography.titleMedium,
    )
}

@Composable
private fun PaperCanvas(draft: StickerDraft, stage: PhoneStage, modifier: Modifier = Modifier, caret: @Composable BoxScope.() -> Unit) {
    val writing = draft.tool == StickerTool.TEXT
    val side = animateDpAsState(if (writing) WrittenPaper else DrawnPaper, Motion.panel(Dp.VisibilityThreshold))
    val drawing = if (stage.live && !writing) Modifier.drawsOn(draft, rememberHaptics()) else Modifier
    val above = if (stage.over == null) 0.dp else TitleRoom
    Box(
        Modifier.padding(bottom = PaperMargin).square(side, above).then(modifier).testTag("sticker-canvas")
            .excludeSystemGestures(Density::strokeBand).then(drawing).then(stage.arrives),
    ) {
        if (!draft.flying) {
            DraftPaper(draft, Modifier.matchParentSize().testTag("sticker-paper")) { if (stage.over == null) 1f else stage.shown }
        }
        caret()
    }
}

private fun Modifier.square(side: State<Dp>, above: Dp) = layout { measurable, constraints ->
    val margin = PaperMargin.roundToPx()
    val px = minOf(side.value.roundToPx(), constraints.maxWidth - margin * 2, constraints.maxHeight - maxOf(margin, above.roundToPx())).coerceAtLeast(0)
    val placeable = measurable.measure(Constraints.fixed(px, px))
    layout(px, px) { placeable.place(0, 0) }
}

@Composable
internal fun BoxScope.PaperCaret(draft: StickerDraft, at: Int) {
    val color = paperInk(Ink.INK_BLUE, draft.paper)
    val blink = caretBlink()
    Box(
        Modifier.matchParentSize().testTag(CARET_TAG).drawWithContent {
            val caret = draft.words.caret(at) ?: return@drawWithContent
            val inset = size.width * STICKER_INSET
            val unit = paperUnit(size.width)
            fun px(point: Offset) = Offset(inset, inset) + point * unit
            drawLine(color, px(caret.top), px(caret.bottom), CaretWidth.toPx(), alpha = blink.value)
        },
    )
}

@Composable
internal fun BoxScope.PickedFrame(draft: StickerDraft, touch: PaperTouch) {
    val frame = draft.words.frame ?: return
    val ink = paperInk(Ink.INK_BLACK, draft.paper)
    Box(
        Modifier.matchParentSize().drawBehind {
            val centre = touch.px(frame.center)
            val box = touch.framed(frame) * touch.unit
            val dash = PathEffect.dashPathEffect(floatArrayOf(FrameDash.toPx(), FrameGap.toPx()))
            rotate(frame.tilt, centre) {
                drawRoundRect(
                    ink,
                    centre - Offset(box.width / 2, box.height / 2),
                    box,
                    CornerRadius(FrameCorner.toPx()),
                    Stroke(FrameLine.toPx(), pathEffect = dash),
                )
            }
        },
    ) {
        Knob("close", Res.string.sticker_remove_text, touch.px(touch.removeAt(frame)), Modifier.testTag("sticker-remove"), draft::removeWords)
        Knob("rotate_right", Res.string.sticker_turn_text, touch.px(touch.knobAt(frame)), Modifier.testTag(PHONE_KNOB_TAG))
    }
}

@Composable
private fun Knob(symbol: String, label: StringResource, at: Offset, modifier: Modifier = Modifier, onPress: (() -> Unit)? = null) {
    val name = stringResource(label)
    Box(
        modifier.absoluteOffset {
            val half = KnobSide.toPx() / 2
            IntOffset((at.x - half).roundToInt(), (at.y - half).roundToInt())
        }.size(KnobSide).background(PaperKnob, CircleShape).semantics {
            contentDescription = name
            if (onPress != null) {
                onClick {
                    onPress()
                    true
                }
            }
        },
        contentAlignment = Alignment.Center,
    ) { Symbol(symbol, size = 16.dp, tint = inkColor(Ink.INK_BLACK)) }
}

@Composable
internal fun FullNote(draft: StickerDraft, modifier: Modifier = Modifier) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(draft.full, modifier, enter = fadeIn(motion.fastEffectsSpec()), exit = fadeOut(motion.fastEffectsSpec())) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.errorContainer) {
            Text(stringResource(Res.string.sticker_full), Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
        }
    }
}
