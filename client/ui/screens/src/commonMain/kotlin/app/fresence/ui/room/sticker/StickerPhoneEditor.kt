package app.fresence.ui.room.sticker

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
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
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import app.fresence.card.sticker.STICKER_INSET
import app.fresence.card.sticker.StickerArt
import app.fresence.card.sticker.StickerPaper
import app.fresence.card.sticker.inkColor
import app.fresence.card.sticker.paperInk
import app.fresence.card.sticker.rememberWordsLayout
import app.fresence.ui.input.excludeSystemGestures
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.sticker_full
import app.fresence.ui.resources.sticker_next_paper
import app.fresence.ui.resources.sticker_pen
import app.fresence.ui.resources.sticker_remove_text
import app.fresence.ui.resources.sticker_text
import app.fresence.ui.resources.sticker_turn_text
import app.fresence.ui.season.LocalSeason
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
import fresence.content.v1.Ink
import fresence.content.v1.Sticker
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

const val PHONE_FIELD_TAG = "sticker-field"
internal const val CARET_TAG = "sticker-caret"
const val PHONE_KNOB_TAG = "sticker-knob"

private const val DIM = 0.6f
private val WrittenPaper = 250.dp
private val DrawnPaper = 304.dp
private val PaperMargin = 12.dp
private val RiseFrom = 24.dp
private val CaretWidth = 2.dp
private val FrameLine = 1.5.dp
private val FrameCorner = 12.dp
private val FrameDash = 6.dp
private val FrameGap = 4.dp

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

@Stable
private class PhoneStage(private val draft: StickerDraft, val flight: Flight) {
    val back = LayerBack()
    val shown = Animatable(0f)
    var area by mutableStateOf(Rect.Zero)
    var leaving by mutableStateOf(false)
    private var paper by mutableStateOf<LayoutCoordinates?>(null)

    val live: Boolean get() = !leaving && !flight.lifted
    val visible: Float get() = shown.value.coerceIn(0f, 1f) * flight.chrome.value

    private fun rectOf(place: LayoutCoordinates?): Rect? {
        val at = place?.takeIf { it.isAttached } ?: return null
        return Rect(at.positionInRoot() - area.topLeft, at.size.toSize())
    }

    fun placed(at: LayoutCoordinates) {
        paper = at
        if (flight.lifted) rectOf(at)?.let { flight.slot = it }
    }

    fun aim() {
        flight.card = { rectOf(draft.card) }
        flight.stack = draft.stack
    }

    fun leave(focus: EditorFocus) {
        if (!live) return
        leaving = true
        focus.rest()
        back.close(area.height)
    }

    fun send(focus: EditorFocus, onContact: () -> Unit, stick: suspend (StickerDraft, Sticker) -> Boolean) {
        if (!live || !draft.hasContent) return
        draft.words.picked = false
        flight.slot = rectOf(paper) ?: return
        val sticker = draft.sticker()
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
    return remember(draft) { PhoneStage(draft, Flight(scope, density, spec)) }.also { it.aim() }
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
    val rise = with(LocalDensity.current) { RiseFrom.toPx() }
    StageMotion(draft, stage, focus, onClose)
    Box(
        Modifier.matchParentSize().onGloballyPositioned { stage.area = Rect(it.positionInRoot(), it.size.toSize()) }.drawBehind {
            drawRect(scrim, alpha = DIM * stage.visible * (1f - (stage.back.value / size.height).coerceIn(0f, 1f)))
        }.pressable(role = null, hover = false, indication = null) { stage.leave(focus) },
    )
    Column(
        Modifier.matchParentSize().graphicsLayer {
            alpha = stage.visible
            translationY = stage.back.value + (1f - stage.shown.value) * rise
        }.windowInsetsPadding(WindowInsets.safeDrawingAboveKeyboard.only(WindowInsetsSides.Vertical + WindowInsetsSides.Horizontal)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PaperArea(
            draft,
            live = stage.live,
            onPlaced = stage::placed,
            onTap = { spot ->
                when {
                    tapped(draft, spot) -> focus.type()
                    spot == PaperSpot.OUTSIDE -> stage.leave(focus)
                }
            },
            Modifier.weight(1f).fillMaxWidth(),
        )
        PanelSlot(draft)
        EditorButtons(draft) { stage.send(focus, { haptics.play(Haptic.STICKER_LANDED) }) { sent, sticker -> stick(sent, sticker) } }
    }
    if (stage.flight.lifted) FlyingPaper(draft, stage.flight)
}

@Composable
private fun StageMotion(draft: StickerDraft, stage: PhoneStage, focus: EditorFocus, onClose: () -> Unit) {
    val writing = draft.tool == StickerTool.TEXT
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(stage) {
        awaitDrawn()
        stage.shown.animateTo(1f, Motion.panel(Motion.RestFraction))
    }
    LaunchedEffect(draft, writing) { if (writing) focus.type() else focus.rest() }
    MarkFrames(FrameAction.EDITOR_SHEET) { stage.shown.isRunning }
    LayerBackHandler(
        stage.back,
        open = stage.live,
        travel = { stage.area.height },
        action = FrameAction.EDITOR_SHEET,
        onCommit = { _, _ -> stage.leaving = true },
        closed = {
            draft.keep()
            close()
        },
    )
    BackHandler(stage.flight.lifted) {}
}

@Composable
private fun PanelSlot(draft: StickerDraft) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        draft.tool != StickerTool.TEXT,
        enter = expandVertically(Motion.panel(IntSize.VisibilityThreshold)) + fadeIn(motion.fastEffectsSpec()),
        exit = shrinkVertically(Motion.panel(IntSize.VisibilityThreshold)) + fadeOut(motion.fastEffectsSpec()),
    ) {
        Box(Modifier.widthIn(max = EditorMaxWidth).padding(horizontal = PaperMargin).height(InkPanelHeight), Alignment.BottomCenter) { InkPanel(draft) }
    }
}

@Composable
private fun EditorButtons(draft: StickerDraft, send: () -> Unit) = Row(
    Modifier.widthIn(max = EditorMaxWidth).fillMaxWidth().padding(horizontal = PaperMargin, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    PaperButton(draft)
    Spacer(Modifier.size(8.dp))
    if (draft.tool == StickerTool.TEXT) {
        RoundButton("draw", Res.string.sticker_pen, { draft.pickTool(StickerTool.PEN) })
    } else {
        RoundButton("keyboard", Res.string.sticker_text, { draft.pickTool(StickerTool.TEXT) })
    }
    Spacer(Modifier.weight(1f))
    StickButton(draft) { send() }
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

@Composable
private fun PaperArea(draft: StickerDraft, live: Boolean, onPlaced: (LayoutCoordinates) -> Unit, onTap: (PaperSpot) -> Unit, modifier: Modifier = Modifier) {
    val layout = rememberWordsLayout()
    val words = remember(draft, layout) { draft.words.also { it.layout = layout } }
    val writing = live && draft.tool == StickerTool.TEXT
    val density = LocalDensity.current
    val tap by rememberUpdatedState(onTap)
    var room by remember { mutableStateOf(Size.Zero) }
    var side by remember { mutableFloatStateOf(0f) }
    val field = remember(draft) { PaperField(draft) }
    val haptics = rememberHaptics()
    Box(modifier, contentAlignment = Alignment.Center) {
        BasicTextField(
            value = field.typed,
            onValueChange = field::change,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = leaveOnDone(),
            modifier = Modifier.size(1.dp).alpha(0f).focusRequester(draft.field).onFocusChanged { field.focused = it.isFocused }.testTag(PHONE_FIELD_TAG),
        )
        Box(
            Modifier.matchParentSize().onSizeChanged { room = it.toSize() }.testTag("sticker-area").fingerTaps(draft, live && !writing) { fingers ->
                if (draft.stepBy(fingers)) haptics.play(Haptic.CHOICE_PICKED)
            }.pointerInput(draft, live) {
                if (live) awaitEachGesture { touchWords(draft, PaperTouch(size.toSize(), side, this@pointerInput)) { tap(it) } }
            },
            contentAlignment = Alignment.Center,
        ) {
            PaperCanvas(draft, live, Modifier.onSizeChanged { side = it.width.toFloat() }.onGloballyPositioned(onPlaced)) {
                if (writing && field.focused && !words.picked) PaperCaret(draft, field.typed.selection.end)
            }
            if (writing && words.picked && side > 0f) PickedFrame(draft, PaperTouch(room, side, density))
        }
        FullNote(draft, Modifier.align(Alignment.BottomCenter))
        NoticeSlot(Modifier.align(Alignment.TopCenter), top = 0.dp, bottom = 8.dp)
    }
}

@Composable
private fun PaperCanvas(draft: StickerDraft, live: Boolean, modifier: Modifier = Modifier, caret: @Composable BoxScope.() -> Unit) {
    val writing = draft.tool == StickerTool.TEXT
    val side = animateDpAsState(if (writing) WrittenPaper else DrawnPaper, Motion.panel(Dp.VisibilityThreshold))
    val drawing = if (live && !writing) Modifier.drawsOn(draft, rememberHaptics()) else Modifier
    Box(Modifier.square(side).then(modifier).testTag("sticker-canvas").excludeSystemGestures(Density::strokeBand).then(drawing)) {
        if (!draft.flying) DraftPaper(draft, Modifier.matchParentSize().testTag("sticker-paper"))
        WidthDot(draft, Modifier.matchParentSize())
        caret()
    }
}

private fun Modifier.square(side: State<Dp>) = layout { measurable, constraints ->
    val margin = PaperMargin.roundToPx() * 2
    val px = minOf(side.value.roundToPx(), constraints.maxWidth - margin, constraints.maxHeight - margin).coerceAtLeast(0)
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

@Composable
private fun PaperButton(draft: StickerDraft) {
    val shapes = LocalSeason.current?.shapes.orEmpty()
    val sheets = remember(shapes) { paperKinds(shapes) }
    val now = sheets.indexOfFirst { it.paper == draft.paper && it.shape == draft.shape }.coerceAtLeast(0)
    val next = sheets[(now + 1) % sheets.size]
    val name = stringResource(Res.string.sticker_next_paper)
    Box(
        Modifier.size(48.dp).clip(CircleShape).pressable {
            draft.paper = next.paper
            draft.shape = next.shape
        }.semantics { contentDescription = name }.testTag("sticker-next-paper"),
        Alignment.Center,
    ) {
        StickerPaper(StickerArt(next.paper, emptyList(), next.shape), Modifier.offset(5.dp, (-4).dp).size(27.dp), described = false)
        StickerPaper(StickerArt(draft.paper, emptyList(), draft.shape), Modifier.offset((-3).dp, 3.dp).size(32.dp), described = false)
    }
}
