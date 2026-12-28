@file:Suppress("ktlint:compose:multiple-emitters-check")

package app.fresence.ui.room.clip

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_done
import app.fresence.ui.resources.clip_camera
import app.fresence.ui.resources.clip_delete
import app.fresence.ui.resources.clip_edit
import app.fresence.ui.resources.clip_flash
import app.fresence.ui.resources.clip_hold_hint
import app.fresence.ui.resources.clip_resume_short
import app.fresence.ui.resources.clip_stop
import app.fresence.ui.room.CameraGlyph
import app.fresence.ui.room.ClipSender
import app.fresence.ui.room.RoomToggles
import app.fresence.ui.room.SendBar
import app.fresence.ui.room.SendLabel
import app.fresence.ui.room.label
import app.fresence.uikit.Button
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.buttonHalo
import app.fresence.uikit.cancelledUp
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.decimalSeparator
import app.fresence.uikit.time.tenthsText
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private val ClipChevronReach = 64.dp

private val ClipStopSide = 24.dp
internal val ClipThumbStep = 104.dp
private val ClipThumbHintRise = 57.dp
private val ClipQuickSendRise = 72.dp
private val ClipQuickSendGap = 2.dp
private val ClipHoldHintWidth = (ClipThumbStep - ClipControlHeight / 2 - ClipQuickSendGap) * 2
private val ClipStopTap = 250.milliseconds
private val ClipLabelGap = 6.dp

internal val ClipZoomStepSize = 48.dp
private val ClipActionGap = 8.dp
private val ClipSendGap = 12.dp
internal val ClipSendLift = ClipControlHeight / 2 + ClipSendGap
private val ClipSendInset = 24.dp
private const val PILL_ARRIVES_AT = 0.7f
private const val LABEL_FROM = 0.55f
private const val ACTIONS_FROM = 0.45f
private const val DISC_FADE_IN = 2f
private const val GLYPH_OUT_BY = 0.4f
const val CLIP_MORPH_TAG = "clip-morph"
const val CLIP_SEND_TAG = "clip-send"
const val CLIP_QUICK_SEND_TAG = "clip-quick-send"
const val CLIP_LANDING_TAG = "clip-landing"
private const val LANDING_LABEL_GONE_AT = 0.3f
const val CLIP_TRASH_HINT_TAG = "clip-trash-hint"

private const val ZOOM_LABEL_ALPHA = 0.5f

private const val HINT_IDLE_ALPHA = 0.6f
private const val HINT_GROWTH = 0.25f
private const val GLYPH_SWAP_SHRINK = 0.4f
private val HINT_SCALE = ClipHintSize / ClipControlHeight
private const val STOP_GROW_FROM = 0.4f
private val FAB_DISC_SCALE = ClipFabSize / ClipRecordSize
private val FAB_GLYPH_SCALE = ClipFabGlyph / ClipRecordGlyph
internal const val CLIP_RECORD_BUTTON_TAG = "clip-record-button"

private const val STOP_CORNER_SHARE = 0.25f

internal fun Modifier.fading(amount: () -> Float) = graphicsLayer { alpha = 1f - amount() }

private const val MAGNET_GROWTH = 0.35f
private const val MAGNET_HIDE = 0.9f
private val ClipKnobRadius = ClipRecordSize / 2
private val ClipHintLayer = 80.dp
private val MAGNET_KNOB_SCALE = ClipHintSize * (MAGNET_HIDE * (1f + HINT_GROWTH) * (1f + MAGNET_GROWTH)) / (ClipRecordSize)

internal class SideMagnet(private val reach: Float, private val control: ClipControl) {
    val pull = Animatable(0f)
    var side by mutableStateOf(ClipSwipe.CANCEL)
        private set

    fun of(side: ClipSwipe): Float = if (side == this.side) pull.value else 0f

    fun shown(): Offset = androidx.compose.ui.geometry.lerp(control.knob, side.direction * reach, pull.value)

    suspend fun follow(spec: AnimationSpec<Float>) {
        snapshotFlow { control.gesture.caught }
            .collectLatest { caught ->
                if (caught != null) side = caught
                pull.animateTo(if (caught != null) 1f else 0f, spec)
            }
    }
}

@Composable
internal fun rememberSideMagnet(reach: Float, control: ClipControl): SideMagnet {
    val magnet = remember(reach, control) { SideMagnet(reach, control) }
    val spec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    LaunchedEffect(magnet) { magnet.follow(spec) }
    return magnet
}

private fun GraphicsLayerScope.shrinkUnderMagnet(magnet: SideMagnet) {
    scaleX = lerp(1f, MAGNET_KNOB_SCALE, magnet.pull.value)
    scaleY = scaleX
}

private fun GraphicsLayerScope.underMagnet(magnet: SideMagnet) {
    shrinkUnderMagnet(magnet)
    alpha *= 1f - magnet.pull.value
}

@Composable
@Suppress("ktlint:standard:max-line-length")
internal fun SwipeControls(control: ClipControl, anchor: Offset, hints: () -> Float, disc: () -> Float, sides: Boolean) {
    val density = LocalDensity.current
    val chevronReach = with(density) { ClipChevronReach.toPx() }
    val hintReach = with(density) { ClipHintReach.toPx() }
    val sideReach = with(density) { ClipThumbStep.toPx() }
    val coverReach = chevronReach - with(density) { ClipKnobRadius.toPx() }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val flip = ClipSwipe.FLIP
    val cancel = ClipSwipe.CANCEL
    val steady = control.steady
    val magnet = rememberSideMagnet(sideReach, control)
    val covered = { direction: Offset -> (control.knob.x * direction.x + control.knob.y * direction.y) / coverReach }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = hints() }) {
        Symbol(
            "chevron_right",
            Modifier.centeredAt {
                anchor + flip.direction * chevronReach
            }.fading { maxOf(control.swiped.progress(flip), covered(flip.direction)).coerceIn(0f, 1f) },
            tint = muted,
        )
        val rise = { (-control.swiped.pullY).coerceIn(0f, 1f) }
        Symbol("keyboard_arrow_up", Modifier.centeredAt { anchor + Zoom * chevronReach }.fading { maxOf(rise(), covered(Zoom)).coerceIn(0f, 1f) }, tint = muted)
        SwipeHint({ 0f }, active = false, Modifier.centeredAt { anchor + Zoom * hintReach }.fading(rise)) { Symbol("zoom_in", tint = it) }
        Symbol(
            "chevron_left",
            Modifier.centeredAt {
                anchor + cancel.direction * chevronReach
            }.fading { maxOf(control.swiped.progress(cancel), covered(cancel.direction)).coerceIn(0f, 1f) },
            tint = muted,
        )
    }
    RecordButton(
        steady.recording || steady.stage == ClipStage.SENT,
        steady.camera,
        steady.stage == ClipStage.SENT,
        Modifier.centeredAt {
            anchor +
                magnet.shown()
        }.graphicsLayer { shrinkUnderMagnet(magnet) },
        fade = { disc() * (1f - magnet.pull.value) },
        grown = { control.grown },
    )
    if (sides) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = hints() }) {
            SideHint(flip, { control.swiped }, Modifier.centeredAt { anchor + flip.direction * sideReach }, magnet = magnet)
            SideHint(cancel, { control.swiped }, Modifier.centeredAt { anchor + cancel.direction * sideReach }, magnet = magnet)
        }
    }
}

@Composable
private fun SideHint(
    side: ClipSwipe,
    swipe: () -> ClipGesture,
    modifier: Modifier = Modifier,
    button: () -> Float = { 0f },
    thumb: ThumbLook? = null,
    magnet: SideMagnet? = null,
) {
    val approaching by remember(side) { derivedStateOf { swipe().approaching == side } }
    val cancel = side == ClipSwipe.CANCEL
    SwipeHint(
        { swipe().progress(side) },
        approaching,
        if (cancel) modifier.testTag(CLIP_TRASH_HINT_TAG) else modifier,
        danger = cancel,
        button = button,
        thumb = thumb,
        caught = { magnet?.of(side) ?: 0f },
    ) { Symbol(if (cancel) "delete" else "cameraswitch", tint = it) }
}

private class ThumbLook(val disc: Color, val tint: Color, val glyph: (@Composable (() -> Color) -> Unit)? = null)

// Only the disc grows: scaling the glyph resamples it. At button 1 the hint draws as the thumb button it replaces.
@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun SwipeHint(
    progress: () -> Float,
    active: Boolean,
    modifier: Modifier,
    danger: Boolean = false,
    button: () -> Float = { 0f },
    thumb: ThumbLook? = null,
    caught: () -> Float = { 0f },
    glyph: @Composable (() -> Color) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val (activeDisc, activeGlyph) = if (danger) colors.error to colors.onError else colors.primary to colors.onPrimary
    val disc by animateColorAsState(if (active) activeDisc else colors.surfaceContainerHighest)
    val tint by animateColorAsState(if (active) activeGlyph else colors.onSurfaceVariant)
    Box(
        // The alpha layer clips to this box, so it holds the disc grown by the magnet
        modifier.requiredSize(ClipHintLayer).graphicsLayer {
            alpha = lerp(lerp(HINT_IDLE_ALPHA + (1f - HINT_IDLE_ALPHA) * progress(), 1f, button()), 1f, caught())
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            Modifier
                .size(ClipControlHeight)
                .graphicsLayer {
                    scaleX = lerp(HINT_SCALE * (1f + HINT_GROWTH * progress()), 1f, button()) * (1f + MAGNET_GROWTH * caught())
                    scaleY = scaleX
                },
        ) { drawCircle(if (thumb == null) disc else lerp(disc, thumb.disc, button())) }
        val swap = thumb?.glyph
        Box(Modifier.graphicsLayer { swapOut(if (swap == null) 0f else button()) }) { glyph { if (thumb == null) tint else lerp(tint, thumb.tint, button()) } }
        if (swap != null) Box(Modifier.graphicsLayer { swapOut(1f - button()) }) { swap { thumb.tint } }
    }
}

private fun GraphicsLayerScope.swapOut(t: Float) {
    val gone = (t * 2f).coerceIn(0f, 1f)
    alpha = 1f - gone
    scaleX = 1f - GLYPH_SWAP_SHRINK * gone
    scaleY = scaleX
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun RecordButton(recording: Boolean, camera: ClipCamera, sent: Boolean, modifier: Modifier, fade: () -> Float = { 1f }, grown: () -> Float = { 1f }) {
    val colors = MaterialTheme.colorScheme
    val disc by animateColorAsState(if (recording) colors.error else colors.primaryContainer)
    val glyph by animateColorAsState(if (recording) colors.onError else colors.onPrimaryContainer)
    Box(modifier.size(ClipRecordSize), contentAlignment = Alignment.Center) {
        Canvas(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = fade()
                    scaleX = lerp(FAB_DISC_SCALE, 1f, grown())
                    scaleY = scaleX
                }
                .testTag(CLIP_RECORD_BUTTON_TAG),
        ) {
            drawCircle(disc)
        }
        val glyphAlpha by animateFloatAsState(if (sent) 0f else 1f, MaterialTheme.motionScheme.fastEffectsSpec())
        CameraGlyph(
            camera,
            { glyph },
            Modifier.graphicsLayer {
                alpha = glyphAlpha * fade()
                scaleX = lerp(FAB_GLYPH_SCALE, 1f, grown())
                scaleY = scaleX
            },
            size = ClipRecordGlyph,
        )
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun HandsFreeControls(
    control: ClipControl,
    growth: () -> Float,
    modifier: Modifier,
    disc: Boolean = true,
    docked: Boolean = false,
    quickSend: (@Composable (offered: Boolean, Modifier) -> Unit)? = null,
    quickSendOffered: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val step = with(density) { ClipThumbStep.toPx() }
    val morphing by remember(docked) { derivedStateOf { docked && growth() < 1f } }
    val rowSeen by remember { derivedStateOf { growth() > 0f } }
    val magnet = rememberSideMagnet(step, control)
    Box(modifier.width(ClipThumbStep * 2 + ClipControlHeight).height(ClipRecordSize), contentAlignment = Alignment.Center) {
        if (disc) {
            Box(
                Modifier
                    .size(ClipRecordSize)
                    .graphicsLayer {
                        val at = magnet.shown()
                        translationX = at.x
                        translationY = at.y
                        alpha = (growth() * DISC_FADE_IN).coerceAtMost(1f)
                    }
                    .graphicsLayer { underMagnet(magnet) }
                    .background(colors.error, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                val freed by remember { derivedStateOf { growth() > 0f } }
                val square by animateFloatAsState(if (freed) 1f else 0f, Motion.crossfade())
                CameraGlyph(control.gesture.camera, { colors.onError }, Modifier.graphicsLayer { swapOut(square) })
                Canvas(
                    Modifier.size(ClipStopSide).graphicsLayer {
                        alpha = square
                        scaleX = lerp(STOP_GROW_FROM, 1f, square)
                        scaleY = scaleX
                    },
                ) {
                    drawRoundRect(colors.onError, size = size, cornerRadius = CornerRadius(size.minDimension / 2 * STOP_CORNER_SHARE))
                }
            }
        }
        if (morphing) {
            val left = Modifier.graphicsLayer { translationX = -step }
            val plain = ThumbLook(colors.surfaceContainerHighest, colors.onSurface)
            SideHint(ClipSwipe.CANCEL, { control.swiped }, left, growth, plain, magnet)
            SideHint(ClipSwipe.FLIP, { control.swiped }, Modifier.graphicsLayer { translationX = step }, growth, plain, magnet)
        } else if (rowSeen) {
            Box(Modifier.graphicsLayer { thumb(-step, growth()) }) { RoundAction("delete", Res.string.clip_delete, control::cancel) }
        }
        if (!morphing) Box(Modifier.graphicsLayer { thumb(step, growth()) }) { RoundAction("cameraswitch", Res.string.clip_camera, control::flip) }
        if (quickSend != null) QuickSendSlot(growth, quickSendOffered, quickSend)
        Text(
            stringResource(Res.string.clip_hold_hint),
            Modifier.offset(y = -ClipThumbHintRise).widthIn(max = ClipHoldHintWidth).graphicsLayer { alpha = growth() },
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun QuickSendSlot(growth: () -> Float, offered: Boolean, button: @Composable (offered: Boolean, Modifier) -> Unit) {
    AnimatedVisibility(
        visible = offered,
        modifier = Modifier.offset(x = ClipThumbStep, y = -ClipQuickSendRise),
        enter = fadeIn(Motion.swapIn),
        exit = fadeOut(Motion.swapOut),
    ) {
        button(offered, Modifier.graphicsLayer { alpha = growth() })
    }
}

private fun GraphicsLayerScope.thumb(step: Float, growth: Float) {
    translationX = step * growth
    scaleX = growth
    scaleY = growth
    alpha = growth
}

private fun Modifier.stopTouch(control: ClipControl, label: String, threshold: Float, slop: Float) = this
    .semantics {
        contentDescription = label
        role = Role.Button
        onClick {
            control.pause()
            true
        }
    }
    .pointerInput(control, threshold, slop) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            when (stopPress(down, slop)) {
                StopPress.TAP -> control.pause()
                StopPress.HOLD -> {
                    control.press()
                    followHold(control, down, threshold)
                }
                StopPress.CANCELLED -> {}
            }
        }
    }

@Composable
internal fun StopDiscTouch(control: ClipControl, modifier: Modifier = Modifier) {
    val threshold = with(LocalDensity.current) { ClipSwipeThreshold.toPx() }
    val slop = LocalViewConfiguration.current.touchSlop
    Box(
        modifier
            .size(ClipRecordSize)
            .stopTouch(control, stringResource(Res.string.clip_stop), threshold, slop),
    )
}

internal enum class StopPress { TAP, HOLD, CANCELLED }

internal suspend fun AwaitPointerEventScope.stopPress(down: PointerInputChange, slop: Float): StopPress = withTimeoutOrNull(ClipStopTap.inWholeMilliseconds) {
    var verdict: StopPress? = null
    while (verdict == null) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
        verdict = when {
            change == null -> StopPress.CANCELLED
            !change.pressed -> if (change.cancelledUp) StopPress.CANCELLED else StopPress.TAP
            (change.position - down.position).getDistance() > slop -> StopPress.HOLD
            else -> null
        }
    }
    verdict
} ?: StopPress.HOLD

@Composable
internal fun FlashButton(on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val description = stringResource(Res.string.clip_flash)
    val fill by animateFloatAsState(if (on) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec())
    Button(
        onClick,
        modifier.size(ClipControlHeight),
        shape = CircleShape,
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = lerp(colors.surfaceContainerHighest, colors.primary, fill),
            contentColor = lerp(colors.onSurface, colors.onPrimary, fill),
        ),
    ) {
        Box(Modifier.semantics { contentDescription = description }) {
            Symbol("flash_off", Modifier.graphicsLayer { alpha = 1f - fill })
            Symbol("flash_on", Modifier.graphicsLayer { alpha = fill })
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun ZoomLabel(ratio: Float, modifier: Modifier) {
    if ((ratio * 10).roundToInt() == 10) return
    Surface(modifier, shape = CircleShape, color = MaterialTheme.colorScheme.scrim.copy(alpha = ZOOM_LABEL_ALPHA), contentColor = Color.White) {
        Text(zoomText(ratio, decimalSeparator()), Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
@Suppress("ktlint:compose:lambda-param-event-trailing", "ktlint:compose:modifier-without-default-check")
internal fun ZoomSteps(steps: List<Float>, ratio: Float, target: Float?, modifier: Modifier, onStep: (Float) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val current = target ?: zoomStepAt(ratio, steps)
    val separator = decimalSeparator()
    Row(modifier.background(colors.surfaceContainerHighest, CircleShape)) {
        for (step in steps) {
            val selected = step == current
            val exact = target != null || (ratio * 10).roundToInt() == (step * 10).roundToInt()
            Box(
                Modifier
                    .height(ClipZoomStepSize)
                    .widthIn(min = ClipZoomStepSize)
                    .background(if (selected) colors.primary else Color.Transparent, CircleShape)
                    .selectable(selected, interactionSource = null, indication = null, role = Role.RadioButton) { onStep(step) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (selected && !exact) zoomText(ratio, separator) else zoomStepLabel(step, selected, separator),
                    Modifier.padding(horizontal = 8.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) colors.onPrimary else colors.onSurface,
                )
            }
        }
    }
}

internal fun zoomStepLabel(step: Float, selected: Boolean, separator: String): String {
    val number = if (step < 1f) tenthsText((step * 10).roundToInt(), separator) else "${step.roundToInt()}"
    return if (selected) "${number}x" else number
}

private fun zoomText(ratio: Float, separator: String): String = "${tenthsText((ratio * 10).roundToInt(), separator)}x"

internal fun Modifier.slot(index: Int) = offset { IntOffset((ClipLockedStep * index).roundToPx(), 0) }

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun ReviewActions(
    growth: () -> Float,
    resumable: Boolean,
    editable: Boolean,
    editing: Boolean,
    onResume: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier,
    editModifier: Modifier = Modifier,
) {
    Row(modifier.graphicsLayer { alpha = window(growth(), ACTIONS_FROM, 1f) }, horizontalArrangement = Arrangement.spacedBy(ClipActionGap)) {
        FilledTonalButton(onResume, enabled = resumable, shapes = ButtonDefaults.shapes()) {
            Symbol("add", size = 20.dp)
            Text(stringResource(Res.string.clip_resume_short), Modifier.padding(start = ClipActionGap))
        }
        FilledTonalButton(onEdit, modifier = editModifier, enabled = editable, shapes = ButtonDefaults.shapes()) {
            AnimatedContent(editing, transitionSpec = { fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut) }) { done ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Symbol(if (done) "check" else "content_cut", size = 20.dp)
                    Text(stringResource(if (done) Res.string.action_done else Res.string.clip_edit), Modifier.padding(start = ClipActionGap))
                }
            }
        }
    }
}

// The pill sits where the Stop disc was; the room toggles stack above it.
@Composable
@Suppress("ktlint:compose:modifier-missing-check", "ktlint:compose:lambda-param-event-trailing", "ktlint:compose:modifier-naming")
internal fun ClipSendControls(
    post: ClipSender,
    sending: Boolean,
    live: Boolean,
    growth: () -> Float,
    center: () -> Offset,
    onSend: () -> Unit,
    editing: Boolean,
    sendModifier: Modifier = Modifier,
    roomsModifier: Modifier = Modifier,
) {
    val ui by post.uiState.collectAsStateWithLifecycle()
    val density = LocalDensity.current
    val roomsShown by animateFloatAsState(if (editing) 0f else 1f, MaterialTheme.motionScheme.defaultEffectsSpec())
    val lift = with(density) { ClipSendLift.toPx() }
    val togglesLive by rememberUpdatedState(live)
    RoomToggles(
        ui.targets,
        ui.chosen,
        { if (togglesLive) post.toggle(it) },
        Modifier
            .bottomAt { center() - Offset(0f, lift) }
            .padding(horizontal = ClipSendInset)
            .graphicsLayer { alpha = growth() * roomsShown }
            .then(roomsModifier),
        enabled = !editing,
    )
    SendBar(
        canSend = ui.canPost,
        onSend = { if (live) onSend() },
        modifier = Modifier.centeredAt(center).padding(horizontal = ClipSendInset),
        sendModifier = Modifier.graphicsLayer { alpha = window(growth(), PILL_ARRIVES_AT, 1f) }.then(sendModifier),
        enabled = !sending,
        held = sending,
        contentFade = { window(growth(), LABEL_FROM, 1f) },
        failure = post.sendFailure,
    )
}

private fun window(value: Float, from: Float, to: Float) = ((value - from) / (to - from)).coerceIn(0f, 1f)

// The Stop disc turns into the Send pill: one shape between the two rects, red to primary, the square glyph out first.
@Composable
@Suppress("ktlint:compose:modifier-missing-check", "ktlint:compose:modifier-naming")
internal fun StopMorph(progress: () -> Float, disc: () -> Offset, pill: () -> Rect?) {
    val colors = MaterialTheme.colorScheme
    val side = with(LocalDensity.current) { ClipRecordSize.roundToPx() }
    val stopSide = with(LocalDensity.current) { ClipStopSide.toPx() }
    val stopCorner = stopSide / 2 * STOP_CORNER_SHARE
    val discRect = { disc().let { Rect(it.x - side / 2f, it.y - side / 2f, it.x + side / 2f, it.y + side / 2f) } }
    Box(Modifier.spanning(progress, discRect) { pill()?.takeIf { !it.isEmpty } ?: discRect() }) {
        Box(
            Modifier
                .fillMaxSize()
                .testTag(CLIP_MORPH_TAG)
                .drawBehind {
                    val t = progress()
                    drawRoundRect(lerp(colors.error, colors.primary, t), cornerRadius = CornerRadius(size.height / 2))
                    val glyph = 1f - window(t, 0f, GLYPH_OUT_BY)
                    if (glyph > 0f) {
                        drawRoundRect(
                            colors.onError.copy(alpha = glyph),
                            topLeft = Offset((size.width - stopSide) / 2, (size.height - stopSide) / 2),
                            size = Size(stopSide, stopSide),
                            cornerRadius = CornerRadius(stopCorner),
                        )
                    }
                },
        )
    }
}

// After Send the pill narrows into the record button it grew from, primary to the button's container colour.
@Composable
@Suppress("ktlint:compose:modifier-missing-check")
internal fun SendLanding(progress: () -> Float, pill: () -> Rect?, fab: () -> Rect?, shown: () -> Boolean) {
    val colors = MaterialTheme.colorScheme
    val from = pill() ?: return
    Box(
        Modifier
            .spanning(progress, { pill() ?: from }) { fab() ?: pill() ?: from }
            .graphicsLayer { alpha = if (shown()) 1f else 0f }
            .testTag(CLIP_LANDING_TAG)
            .clearAndSetSemantics {}
            .drawBehind { drawRoundRect(lerp(colors.primary, colors.primaryContainer, progress()), cornerRadius = CornerRadius(size.height / 2)) }
            .clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.onPrimary, LocalTextStyle provides MaterialTheme.typography.labelLarge) {
            val fading = Modifier.graphicsLayer { alpha = 1f - window(progress(), 0f, LANDING_LABEL_GONE_AT) }
            // A square start is the round quick send button, which carries the icon alone.
            if (from.width - from.height < 1f) Symbol("send", fading) else SendLabel(fading.wrapContentWidth(unbounded = true))
        }
    }
}

private fun Modifier.spanning(progress: () -> Float, from: () -> Rect, to: () -> Rect) = fillMaxSize().layout { measurable, constraints ->
    val t = progress()
    val start = from()
    val end = to()
    val left = start.left + (end.left - start.left) * t
    val right = start.right + (end.right - start.right) * t
    val top = start.top + (end.top - start.top) * t
    val bottom = start.bottom + (end.bottom - start.bottom) * t
    val placeable = measurable.measure(Constraints.fixed((right - left).roundToInt().coerceAtLeast(0), (bottom - top).roundToInt().coerceAtLeast(0)))
    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(left.roundToInt(), top.roundToInt()) }
}

@Composable
internal fun Labeled(
    label: StringResource,
    labelWidth: () -> Dp = { ClipControlHeight + ClipLockedGap },
    labelAlpha: () -> Float = { 1f },
    button: @Composable () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        button()
        AnimatedContent(
            label,
            Modifier.hangingBelow(ClipLabelGap, maxWidth = labelWidth).graphicsLayer { alpha = labelAlpha() }.clearAndSetSemantics {},
            transitionSpec = { fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut) },
        ) { shown ->
            Text(
                stringResource(shown),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
    }
}

private fun Modifier.hangingBelow(gap: Dp, maxWidth: () -> Dp) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = maxWidth().roundToPx()))
    layout(0, 0) { placeable.place(-placeable.width / 2, gap.roundToPx()) }
}

@Composable
private fun RoundAction(symbol: String, label: StringResource, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Button(
        onClick = onClick,
        modifier = Modifier.size(ClipControlHeight).buttonHalo(source),
        shape = CircleShape,
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurface),
        interactionSource = source,
    ) {
        Symbol(symbol, contentDescription = stringResource(label))
    }
}

internal fun Modifier.bottomAt(point: () -> Offset) = pinnedAt(point, pivotY = 1f)

internal fun Modifier.centeredAt(point: () -> Offset) = pinnedAt(point, pivotY = 0.5f)

internal fun Modifier.pinnedAt(point: () -> Offset?, pivotY: Float, inset: Int? = null) = this then PinnedElement(point, pivotY, inset)

private data class PinnedElement(val point: () -> Offset?, val pivotY: Float, val inset: Int?) : ModifierNodeElement<PinnedNode>() {
    override fun create() = PinnedNode(point, pivotY, inset)

    override fun update(node: PinnedNode) {
        node.point = point
        node.pivotY = pivotY
        node.inset = inset
    }
}

private class PinnedNode(var point: () -> Offset?, var pivotY: Float, var inset: Int?) :
    Modifier.Node(),
    LayoutModifierNode {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val inset = inset
        val room = if (inset == null) constraints.maxWidth else (constraints.maxWidth - 2 * inset).coerceAtLeast(0)
        val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = room))
        return layout(constraints.maxWidth, constraints.maxHeight) {
            val p = point() ?: return@layout
            val left = (p.x - placeable.width / 2f).roundToInt()
            val x = if (inset == null) left else left.coerceIn(inset, maxOf(inset, constraints.maxWidth - inset - placeable.width))
            placeable.place(x, (p.y - placeable.height * pivotY).roundToInt())
        }
    }
}

private val ClipSwipe.direction: Offset
    get() = when (this) {
        ClipSwipe.FLIP -> Offset(1f, 0f)
        ClipSwipe.CANCEL -> Offset(-1f, 0f)
    }

private val Zoom = Offset(0f, -1f)
