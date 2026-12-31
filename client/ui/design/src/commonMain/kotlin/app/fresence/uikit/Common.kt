@file:Suppress("ktlint:compose:param-order-check")

package app.fresence.uikit

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TooltipState
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.action_back
import app.fresence.uikit.resources.action_cancel
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.Settle
import app.fresence.uikit.theme.SettleOffset
import app.fresence.uikit.theme.SettleValue
import app.fresence.uikit.theme.cardSurface
import app.fresence.uikit.theme.floatingSurface
import app.fresence.uikit.theme.pageSurface
import app.fresence.uikit.theme.sheetSurface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt

val FieldShape = RoundedCornerShape(16.dp)
val ScreenColumnWidth = 640.dp

val LocalColumnWidth = staticCompositionLocalOf { ScreenColumnWidth }

val LocalTopBarEnd = staticCompositionLocalOf { 0.dp }

@Composable
fun rememberSettle(initial: Float, spec: SpringSpec<Float>): SettleValue {
    val scope = rememberCoroutineScope()
    return remember { Settle(initial, scope, spec) }
}

@Composable
fun rememberSettle(initial: Offset, spec: SpringSpec<Offset>): SettleOffset {
    val scope = rememberCoroutineScope()
    return remember { Settle(initial, scope, spec) }
}

@Composable
fun rememberFocusOnShow(shown: Boolean = true, delayMillis: Long = 0): FocusRequester {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus, shown) {
        if (!shown) return@LaunchedEffect
        delay(delayMillis)
        // A desktop dialog window takes focus on its first frame and drops an earlier request.
        withFrameNanos {}
        focus.requestFocus()
    }
    return focus
}

@Stable
class OpenLayers(private val under: OpenLayers? = null, private val within: OpenLayers? = null) {
    private var count by mutableIntStateOf(0)

    val any: Boolean get() = count > 0 || under?.any == true
    val anyAround: Boolean get() = within != null && (within.count > count || within.under?.any == true)

    internal fun opened(): () -> Unit {
        count++
        val closedAround = within?.opened()
        return {
            count--
            closedAround?.invoke()
        }
    }
}

// enabled is false on a page covered by another, so a layer left open there cannot take back.
data class PageBack(val enabled: Boolean = true, val layers: OpenLayers? = null, val userActed: () -> Unit = {}) {
    fun acting(action: () -> Unit): () -> Unit = {
        userActed()
        action()
    }
}

val LocalPageBack = compositionLocalOf { PageBack() }

@Composable
private fun CountsAsOpenLayer() {
    val layers = LocalPageBack.current.layers ?: return
    DisposableEffect(layers) {
        val closed = layers.opened()
        onDispose { closed() }
    }
}

@Composable
internal fun layerTakesBack(open: Boolean): Boolean {
    if (open) CountsAsOpenLayer()
    return open && LocalPageBack.current.enabled
}

@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = layerTakesBack(enabled),
        onBackCompleted = LocalPageBack.current.acting(onBack),
    )
}

@Composable
fun leaveOnDone(): KeyboardActions {
    val focus = LocalFocusManager.current
    return KeyboardActions(onDone = { focus.clearFocus() })
}

@Composable
fun CancelButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    TextButton(onClick = onClick, modifier = modifier, enabled = enabled, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.action_cancel)) }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun ConfirmDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, destructive: Boolean = true) =
    ConfirmDialog(title, confirm, onConfirm, onDismiss, destructive) { Text(body) }

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun ConfirmDialog(title: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, destructive: Boolean = true, body: @Composable () -> Unit) {
    FresenceDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = body,
        confirmButton = {
            TextButton(onClick = {
                onConfirm()
                onDismiss()
            }, modifier = Modifier.focusRequester(rememberFocusOnShow()), shapes = ButtonDefaults.shapes()) {
                Text(confirm, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = { CancelButton(onDismiss) },
    )
}

// A dialog is its own window above the app, so it carries its own notice host, like a sheet.
@Composable
fun FresenceDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    text: @Composable () -> Unit,
    dismissButton: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
) {
    var surfaceTop by remember { mutableStateOf<Float?>(null) }
    val edge = remember { { surfaceTop } }
    CountsAsOpenLayer()
    AlertDialog(
        onDismissRequest = LocalPageBack.current.acting(onDismissRequest),
        confirmButton = confirmButton,
        containerColor = MaterialTheme.colorScheme.cardSurface,
        modifier = Modifier.onGloballyPositioned { surfaceTop = it.boundsInWindow().top }.reportsUserActed(),
        dismissButton = dismissButton,
        title = title,
        text = {
            Box {
                text()
                SurfaceNotices(edge)
            }
        },
    )
}

@Composable
private fun BoxScope.SurfaceNotices(edge: () -> Float?) {
    NoticeHost(LocalRunner.current.notices, Modifier.matchParentSize(), NoticeLayer.SHEET, edge)
}

private val ButtonHaloReach = 6.dp
private const val HALO_HOVER_ALPHA = 0.08f
private const val HALO_PRESS_ALPHA = 0.12f

@Composable
fun Modifier.fadedAlpha(alpha: Float): Modifier {
    val shown = animateFloatAsState(alpha, MaterialTheme.motionScheme.defaultEffectsSpec())
    return graphicsLayer {
        this.alpha = shown.value
        clip = shown.value < 1f
    }
}

@Composable
fun Modifier.buttonHalo(source: InteractionSource, enabled: Boolean = true): Modifier {
    val hovered by source.collectIsHoveredAsState()
    val tint = LocalContentColor.current
    val alpha by animateFloatAsState(
        when {
            !enabled -> 0f
            hovered -> HALO_HOVER_ALPHA
            else -> 0f
        },
    )
    return drawBehind {
        if (alpha > 0f) drawCircle(tint.copy(alpha = alpha), radius = size.minDimension / 2 + ButtonHaloReach.toPx())
    }
}

/** The theme's pressed state layer over a tile whose click has no other press feedback; the mouse alone leaves the tile as drawn. */
@Composable
fun Modifier.pressLayer(source: InteractionSource, shape: Shape, enabled: Boolean = true, tint: Color = LocalContentColor.current): Modifier {
    val pressed by source.collectIsPressedAsState()
    val alpha = animateFloatAsState(if (pressed && enabled) HALO_PRESS_ALPHA else 0f, MaterialTheme.motionScheme.fastEffectsSpec())
    return handCursor(enabled).drawWithContent {
        drawContent()
        if (alpha.value > 0f) drawOutline(shape.createOutline(size, layoutDirection, this), tint.copy(alpha = alpha.value))
    }
}

/**
 * A pressable surface whose press feedback is the theme's flat state layer over the whole [shape]. The Material 3 `Surface(onClick)`
 * and buttons hard-wire a radial ripple that shows as a partial blob while it grows, so tappable pills and rows use this. With
 * `hover = false` the surface keeps its color under the mouse and shows the hand cursor; press and focus feedback stay.
 */
@Composable
fun PressSurface(
    onClick: () -> Unit,
    shape: Shape,
    color: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentColor: Color = contentColorFor(color),
    border: BorderStroke? = null,
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
    content: @Composable () -> Unit,
) {
    val source = interactionSource.forHover(hover)
    val shown = modifier.handCursor(enabled && !hover).minimumInteractiveComponentSize()
    Surface(shape = shape, color = color, contentColor = contentColor, border = border, modifier = shown) {
        Box(Modifier.clickable(source, LocalIndication.current, enabled = enabled, onClick = onClick), propagateMinConstraints = true) { content() }
    }
}

fun Modifier.fixedHeight(height: () -> Dp): Modifier = layout { measurable, constraints ->
    val fixed = height().roundToPx().coerceIn(constraints.minHeight, constraints.maxHeight)
    val placeable = measurable.measure(constraints.copy(minHeight = fixed, maxHeight = fixed))
    layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
}

fun Modifier.fill(color: () -> Color, shape: Shape = RectangleShape): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    onDrawBehind { drawOutline(outline, color()) }
}

fun Modifier.inset(start: () -> Dp = { 0.dp }, top: () -> Dp = { 0.dp }, end: () -> Dp = { 0.dp }): Modifier = layout { measurable, constraints ->
    val before = start().coerceAtLeast(0.dp).roundToPx()
    val above = top().coerceAtLeast(0.dp).roundToPx()
    val across = before + end().coerceAtLeast(0.dp).roundToPx()
    val placeable = measurable.measure(constraints.offset(-across, -above))
    layout(constraints.constrainWidth(placeable.width + across), constraints.constrainHeight(placeable.height + above)) {
        placeable.placeRelative(before, above)
    }
}

fun Modifier.fixedWidth(width: () -> Dp): Modifier = layout { measurable, constraints ->
    val fixed = width().roundToPx().coerceIn(constraints.minWidth, constraints.maxWidth)
    val placeable = measurable.measure(constraints.copy(minWidth = fixed, maxWidth = fixed))
    layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
}

/**
 * Moves a page, a room or anything else with a tree under it. A layer that is itself translated, scaled or turned makes
 * Compose recalculate the bounds of every node below it, each up to the root, in every frame of the move.
 */
fun Modifier.movedTo(layer: GraphicsLayerScope.() -> Unit = {}, at: (IntSize) -> IntOffset): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val size = IntSize(placeable.width, placeable.height)
    layout(size.width, size.height) { placeable.placeWithLayer(at(size), layerBlock = layer) }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp, bottom = 4.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FresenceSheet(
    onDismiss: () -> Unit,
    dismissible: Boolean = true,
    padding: PaddingValues = PaddingValues(horizontal = 24.dp),
    spacing: Dp = 16.dp,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    withKeyboard: Boolean = false,
    modifier: Modifier = Modifier,
    closing: Boolean = false,
    onRefuse: () -> Unit = {},
    fade: (() -> Float)? = null,
    dialog: Boolean = false,
    anchor: IntRect? = null,
    dialogWidth: Dp = SheetDialogWidth,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (dialog) {
        SheetDialog(onDismiss, dismissible || closing, padding, spacing, horizontalAlignment, closing, onRefuse, anchor, dialogWidth, content)
        return
    }
    val canDismiss by rememberUpdatedState(dismissible || closing)
    val refuse by rememberUpdatedState(onRefuse)

    @Suppress("DEPRECATION")
    val state = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { (it != SheetValue.Hidden || canDismiss).also { allowed -> if (!allowed) refuse() } },
    )
    val dismiss by rememberUpdatedState(onDismiss)
    val scope = rememberCoroutineScope()
    val back = remember { LayerBack() }
    val keyboardFit = remember { SheetKeyboard() }
    val window = LocalWindowInfo.current
    var sheetHeight by remember { mutableFloatStateOf(1f) }
    var scrimOrigin by remember { mutableStateOf(Offset.Zero) }
    var dismissed by remember { mutableStateOf(false) }
    val notifyDismiss = {
        if (!dismissed) {
            dismissed = true
            dismiss()
        }
    }
    val remaining = { (window.containerSize.height - runCatching { state.requireOffset() }.getOrDefault(0f)).coerceAtLeast(0f) }
    val hide = { back.close(remaining()) }
    val hidden = {
        scope.launch { state.hide() }
        notifyDismiss()
    }
    MarkFrames(FrameAction.SHEET) { state.currentValue != state.targetValue || back.moving }
    MarkMovement(FrameAction.SHEET) { runCatching { state.requireOffset() + back.value - keyboardFit.lift }.getOrDefault(Float.NaN) }
    LaunchedEffect(closing) {
        if (closing) {
            hide()
        }
    }
    // ModalBottomSheet consumes the status bar inset by the previous frame's offset, so a sheet that the keyboard
    // pushes under the status bar overshoots and drops back. Keeping the sheet below the status bar avoids it.
    // A sheet with no field of its own ignores the keyboard, else it rides up with the one a dialog above it opens.
    val motion = MaterialTheme.motionScheme
    val scrim = MaterialTheme.colorScheme.scrim
    val scrimShown = animateFloatAsState(if (state.targetValue == SheetValue.Hidden) 0f else 1f, motion.defaultEffectsSpec())
    MaterialTheme(motionScheme = remember(motion) { Motion.sheetScheme(motion) }) {
        ModalBottomSheet(
            onDismissRequest = LocalPageBack.current.acting { if (canDismiss) notifyDismiss() else refuse() },
            properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false),
            modifier = Modifier
                .onGloballyPositioned { scrimOrigin = it.boundsInWindow().topLeft }
                .onSizeChanged { sheetHeight = it.height.toFloat() }
                .drawBehind {
                    val shown = (1f - back.value / remaining().coerceAtLeast(1f)).coerceIn(0f, 1f)
                    drawRect(
                        scrim.copy(alpha = 0.5f * scrimShown.value * shown * (fade?.invoke() ?: 1f)),
                        topLeft = -scrimOrigin,
                        size = Size(window.containerSize.width.toFloat(), window.containerSize.height.toFloat()),
                    )
                }
                .movedTo { IntOffset(0, (back.value - keyboardFit.lift).roundToInt()) }
                .windowInsetsPadding(WindowInsets.safeDrawingWithoutKeyboard.only(WindowInsetsSides.Top)),
            contentWindowInsets = {
                (if (withKeyboard) WindowInsets.safeDrawingWithoutKeyboard else WindowInsets.systemBars).only(WindowInsetsSides.Vertical)
            },
            sheetState = state,
            containerColor = if (fade != null) Color.Transparent else MaterialTheme.colorScheme.sheetSurface,
            scrimColor = Color.Transparent,
            dragHandle = null,
        ) {
            MaterialTheme(motionScheme = motion) {
                LayerBackHandler(
                    back,
                    open = !dismissed,
                    travel = { sheetHeight },
                    action = FrameAction.SHEET,
                    canClose = { canDismiss },
                    onCommit = { _, _ -> hide() },
                    onRefuse = { refuse() },
                    closed = hidden,
                )
                val focus = LocalFocusManager.current
                BackHandler(keyboardIsOpen()) { focus.clearFocus() }
                val room = if (withKeyboard) keyboardFit.fit(steadyKeyboard(), WindowInsets.safeDrawingWithoutKeyboard) else Modifier
                Box(modifier.then(room).sheetVeil(fade, MaterialTheme.colorScheme.sheetSurface, BottomSheetDefaults.ExpandedShape).reportsUserActed()) {
                    Column(remember { FingerOnlyLeftover() }.modifier) {
                        Box(Modifier.fillMaxWidth(), Alignment.Center) { SheetHandle() }
                        val body = Modifier.fillMaxWidth().padding(padding).navigationBarsPadding()
                        Column(body, Arrangement.spacedBy(spacing), horizontalAlignment, content = content)
                    }
                    val leaving = dismissed || closing || back.closing || (state.currentValue != SheetValue.Hidden && state.targetValue == SheetValue.Hidden)
                    val keyboard = LocalSoftwareKeyboardController.current
                    LaunchedEffect(leaving) {
                        if (leaving) {
                            focus.clearFocus()
                            keyboard?.hide()
                        }
                    }
                    val pulled by remember { derivedStateOf { back.active || abs(back.value) > 1f } }
                    NoticeHost(LocalRunner.current.notices, Modifier.matchParentSize(), NoticeLayer.SHEET, pulled = pulled, leaving = leaving)
                }
            }
        }
    }
}

private fun Modifier.sheetVeil(fade: (() -> Float)?, color: Color, shape: Shape): Modifier =
    if (fade != null) graphicsLayer { alpha = fade() }.background(color, shape) else this

private val SheetDialogWidth = 520.dp
private val SheetDialogMargin = 48.dp
private val SheetDialogShape = RoundedCornerShape(28.dp)
private val PopoverWidth = 360.dp
private val PopoverShape = RoundedCornerShape(20.dp)
private val PopoverGap = 8.dp

@Composable
private fun SheetDialog(
    onDismiss: () -> Unit,
    dismissible: Boolean,
    padding: PaddingValues,
    spacing: Dp,
    horizontalAlignment: Alignment.Horizontal,
    closing: Boolean,
    onRefuse: () -> Unit,
    anchor: IntRect?,
    width: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val dismiss by rememberUpdatedState(onDismiss)
    val refuse by rememberUpdatedState(onRefuse)
    if (closing) {
        LaunchedEffect(Unit) { dismiss() }
        return
    }
    CountsAsOpenLayer()
    val request = LocalPageBack.current.acting { if (dismissible) dismiss() else refuse() }
    var surfaceTop by remember { mutableStateOf<Float?>(null) }
    val edge = remember { { surfaceTop } }
    val focus = rememberFocusOnShow()
    val escape = Modifier.onKeyEvent {
        (it.key == Key.Escape).also { isEscape -> if (isEscape && it.type == KeyEventType.KeyUp) request() }
    }
    val window = LocalWindowInfo.current
    val density = LocalDensity.current
    val colors = MaterialTheme.colorScheme
    val body: @Composable () -> Unit = {
        Box {
            Column(Modifier.padding(padding), Arrangement.spacedBy(spacing), horizontalAlignment, content = content)
            SurfaceNotices(edge)
        }
    }
    if (anchor == null) {
        val maxHeight = with(density) { window.containerSize.height.toDp() } - SheetDialogMargin * 2
        Dialog(onDismissRequest = request, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(
                Modifier.widthIn(max = width).fillMaxWidth().heightIn(max = maxHeight).onGloballyPositioned { surfaceTop = it.boundsInWindow().top }
                    .reportsUserActed().then(escape).focusRequester(focus).focusable(),
                shape = SheetDialogShape,
                color = colors.sheetSurface,
            ) {
                Box(Modifier.padding(top = 24.dp, bottom = 8.dp)) { body() }
            }
        }
    } else {
        val gap = with(density) { PopoverGap.roundToPx() }
        val position = remember(anchor, gap) { PopoverPosition(anchor, gap) }
        Popup(position, onDismissRequest = request, properties = PopupProperties(focusable = true)) {
            Surface(
                Modifier.width(PopoverWidth).onGloballyPositioned { surfaceTop = it.boundsInWindow().top }.reportsUserActed()
                    .then(escape).focusRequester(focus).focusable(),
                shape = PopoverShape,
                color = colors.floatingSurface,
                shadowElevation = 12.dp,
                border = BorderStroke(1.dp, colors.outlineVariant),
            ) {
                Box(Modifier.padding(vertical = 16.dp)) { body() }
            }
        }
    }
}

private class PopoverPosition(private val anchor: IntRect, private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = (anchor.right - popupContentSize.width).coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
        val below = anchor.bottom + gap
        val y = if (below + popupContentSize.height <= windowSize.height) below else (anchor.top - gap - popupContentSize.height).coerceAtLeast(0)
        return IntOffset(x, y)
    }
}

private object KeepSheetOpen : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = available

    override suspend fun onPostFling(consumed: Velocity, available: Velocity) = available
}

// Goes above the scrolling content: a drag past its top edge no longer reaches the sheet, only the handle closes it by swipe.
fun Modifier.keepSheetOpenOnOverscroll(): Modifier = nestedScroll(KeepSheetOpen)

fun Modifier.ignoreSecondFinger(enabled: () -> Boolean = { true }): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (enabled() && event.changes.any { it.pressed && it.previousPressed }) event.changes.forEach { if (it.changedToDown()) it.consume() }
        }
    }
}

const val SHEET_HANDLE_TAG = "sheet_handle"

@Composable
fun SheetHandle(modifier: Modifier = Modifier, pad: Dp = 22.dp) {
    Box(
        modifier.testTag(SHEET_HANDLE_TAG).padding(vertical = pad).size(width = 32.dp, height = 4.dp)
            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), CircleShape),
    )
}

@Composable
@Suppress("ktlint:compose:lambda-param-event-trailing")
fun <T> SegmentedChoice(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    enabled: Boolean = true,
    itemModifier: (T) -> Modifier = { Modifier },
    contentPadding: PaddingValues = SegmentedButtonDefaults.ContentPadding,
    multi: Set<T>? = null,
    item: (@Composable (T) -> Unit)? = null,
    isEnabled: (T) -> Boolean = { true },
    compact: Boolean = false,
    stacked: Boolean = false,
    oneRow: Boolean = false,
    onSelect: (T) -> Unit,
) {
    val haptics = rememberHaptics()
    val names = options.map { label(it) }
    val widths = if (item == null) labelWidths(names, contentPadding) else emptyList()
    val rowHeight = segmentRowHeight(stacked, compact)
    BoxWithConstraints(modifier) {
        val gap = ButtonGroupDefaults.ConnectedSpaceBetween
        val perRow = segmentsPerRow(widths, options.size, maxWidth, gap, stacked, oneRow)
        val shares = segmentShares(widths, options.size, maxWidth - gap * (options.size - 1), oneRow)
        val rows = options.indices.chunked(options.size.ceilDiv(options.size.ceilDiv(perRow)))
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(gap)) {
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth().height(rowHeight), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { i ->
                        val option = options[i]
                        val checked = if (multi != null) option in multi else option == selected
                        ToggleButton(
                            checked = checked,
                            onCheckedChange = {
                                if (multi != null || !checked) haptics.play(Haptic.CHOICE_PICKED)
                                onSelect(option)
                            },
                            modifier = itemModifier(option).weight(shares[i]).then(if (stacked) Modifier.fillMaxHeight() else Modifier).semantics {
                                role = if (multi != null) Role.Checkbox else Role.RadioButton
                                this.selected = checked
                                if (item != null) contentDescription = names[i]
                            },
                            enabled = enabled && isEnabled(option),
                            shapes = segmentShapes(i, row),
                            colors = ToggleButtonDefaults.tonalToggleButtonColors(),
                            contentPadding = contentPadding,
                        ) {
                            if (item != null) item(option) else SegmentLabel(names[i], oneRow)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun segmentShapes(index: Int, row: List<Int>): ToggleButtonShapes = when {
    row.size == 1 -> ToggleButtonDefaults.shapes()
    index == row.first() -> ButtonGroupDefaults.connectedLeadingButtonShapes()
    index == row.last() -> ButtonGroupDefaults.connectedTrailingButtonShapes()
    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
}

private fun Int.ceilDiv(other: Int) = (this + other - 1) / other

private val CompactSegmentHeight = 32.dp
private val StackedSegmentHeight = 56.dp

@Composable
private fun segmentRowHeight(stacked: Boolean, compact: Boolean): Dp = when {
    stacked -> StackedSegmentHeight
    compact -> maxOf(CompactSegmentHeight, with(LocalDensity.current) { MaterialTheme.typography.labelLarge.lineHeight.toDp() })
    else -> Dp.Unspecified
}

@Composable
private fun SegmentLabel(name: String, endsInEllipsis: Boolean) {
    Text(name, maxLines = 1, overflow = if (endsInEllipsis) TextOverflow.Ellipsis else TextOverflow.Clip)
}

private fun segmentsPerRow(widths: List<Dp>, count: Int, room: Dp, gap: Dp, stacked: Boolean, oneRow: Boolean): Int = when {
    stacked -> 1
    oneRow -> count
    else -> ((room + gap) / ((widths.maxOrNull() ?: 0.dp) + gap)).toInt().coerceIn(1, count)
}

private fun segmentShares(widths: List<Dp>, count: Int, room: Dp, oneRow: Boolean): List<Float> =
    if (oneRow && widths.isNotEmpty()) shareByLabel(widths, room).map { it.value } else List(count) { 1f }

private val MinSegmentWidth = 48.dp

// The later cells give way first, none below a touch target.
private fun shareByLabel(wanted: List<Dp>, room: Dp): List<Dp> {
    var left = room
    return wanted.mapIndexed { i, want ->
        val later = MinSegmentWidth * (wanted.lastIndex - i)
        maxOf(minOf(want, left - later), MinSegmentWidth).also { left -= it }
    }
}

@Composable
private fun labelWidths(names: List<String>, contentPadding: PaddingValues): List<Dp> {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    return with(LocalDensity.current) {
        val padding = contentPadding.calculateLeftPadding(LayoutDirection.Ltr).roundToPx() +
            contentPadding.calculateRightPadding(LayoutDirection.Ltr).roundToPx()
        names.map { (measurer.measure(it, style, maxLines = 1).size.width + padding).toDp() }
    }
}

@Composable
fun segmentWidth(names: List<String>, contentPadding: PaddingValues = SegmentedButtonDefaults.ContentPadding): Dp =
    labelWidths(names, contentPadding).maxOrNull() ?: 0.dp

@Composable
fun segmentedWidth(names: List<String>, contentPadding: PaddingValues = SegmentedButtonDefaults.ContentPadding): Dp =
    (segmentWidth(names, contentPadding) + ButtonGroupDefaults.ConnectedSpaceBetween) * names.size - ButtonGroupDefaults.ConnectedSpaceBetween

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun pageBarColors(): TopAppBarColors = with(MaterialTheme.colorScheme) {
    TopAppBarDefaults.topAppBarColors(containerColor = pageSurface, scrolledContainerColor = pageSurface)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun FresenceTopBar(
    onBack: (() -> Unit)?,
    height: Dp = TopAppBarDefaults.TopAppBarExpandedHeight,
    maxWidth: Dp = LocalColumnWidth.current,
    actions: @Composable RowScope.() -> Unit = {},
    colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors(),
    centered: Boolean = false,
    title: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxWidth().background(colors.containerColor), contentAlignment = Alignment.TopCenter) {
        val navigation: @Composable () -> Unit = {
            if (onBack != null) {
                val back = stringResource(Res.string.action_back)
                Tooltip(back) {
                    IconButton(onClick = onBack, shapes = IconButtonDefaults.shapes()) { Symbol("arrow_back", contentDescription = back) }
                }
            }
        }
        val width = Modifier.widthIn(max = maxWidth)
        val end = LocalTopBarEnd.current
        val trailing: @Composable RowScope.() -> Unit = {
            actions()
            Spacer(Modifier.width(end))
        }
        if (centered) {
            CenterAlignedTopAppBar(title, width, navigation, trailing, expandedHeight = height, colors = colors)
        } else {
            TopAppBar(title, width, navigation, trailing, expandedHeight = height, colors = colors)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Tooltip(text: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val state = rememberTooltipState()
    val scope = rememberCoroutineScope()
    // TooltipBox applies its modifier to an inner box, so parent data like align or weight would be lost there.
    // Its own input handling is off because a touch tap on the web counts as hover and pops the tooltip up.
    Box(modifier.tooltipTrigger(state, scope)) {
        TooltipBox(
            TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
            tooltip = { PlainTooltip { Text(text) } },
            state = state,
            enableUserInput = false,
            content = content,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private fun Modifier.tooltipTrigger(state: TooltipState, scope: CoroutineScope): Modifier = pointerInput(state) {
    var rest: Job? = null
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.first().type != PointerType.Mouse) continue
            when (event.type) {
                PointerEventType.Enter -> rest = scope.launch {
                    delay(TOOLTIP_REST_MS)
                    state.show(MutatePriority.UserInput)
                }
                PointerEventType.Exit, PointerEventType.Press -> {
                    rest?.cancel()
                    state.dismiss()
                }
            }
        }
    }
}

private const val TOOLTIP_REST_MS = 1000L

private val ChevronSize = DpSize(56.dp, 28.dp)
private const val CHEVRON_TURN = 180f
private const val CHEVRON_ALPHA = 0.35f
val ChevronTurn = SemanticsPropertyKey<() -> Float>("ChevronTurn")

@Composable
@Suppress("ktlint:compose:lambda-param-event-trailing", "ktlint:standard:max-line-length")
fun ExpandChevron(
    expanded: Boolean,
    open: () -> Float,
    label: String,
    modifier: Modifier = Modifier,
    press: MutableInteractionSource? = null,
    onToggle: (Boolean) -> Unit,
) {
    val turn = { CHEVRON_TURN * open().coerceIn(0f, 1f) }
    val click = if (press != null) {
        Modifier.focusProperties { canFocus = false }.clickable(press, indication = null, onClickLabel = label) { onToggle(!expanded) }
    } else {
        Modifier.clip(CircleShape).clickable(onClickLabel = label) { onToggle(!expanded) }
    }
    Box(
        modifier
            .size(ChevronSize)
            .then(click)
            .semantics {
                contentDescription = label
                set(ChevronTurn, turn)
            },
        contentAlignment = Alignment.Center,
    ) {
        Symbol(
            "keyboard_arrow_down",
            Modifier.graphicsLayer {
                rotationZ = turn()
            },
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = CHEVRON_ALPHA),
        )
    }
}

class Disclosure(val enter: EnterTransition, val exit: ExitTransition)

@Composable
fun rememberDisclosure(): Disclosure {
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val fastEffects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    return remember(effects, fastEffects) {
        Disclosure(
            fadeIn(effects) + expandVertically(Motion.disclose(IntSize.VisibilityThreshold), expandFrom = Alignment.Top),
            fadeOut(fastEffects) + shrinkVertically(Motion.disclose(IntSize.VisibilityThreshold), shrinkTowards = Alignment.Top),
        )
    }
}

private class Kept<T>(value: T?) {
    var value by mutableStateOf(value)
}

// A spacedBy gap of the parent drops in one frame when the content leaves composition; `gap` folds with the content.
@Composable
fun <T : Any> Disclosed(value: T?, modifier: Modifier = Modifier, gap: Dp = 0.dp, content: @Composable (T) -> Unit) {
    val kept = remember { Kept(value) }
    if (value != null) kept.value = value
    val reveal = rememberDisclosure()
    val shown = remember { MutableTransitionState(value != null) }
    shown.targetState = value != null
    MarkFrames(FrameAction.DISCLOSURE) { !shown.isIdle }
    AnimatedVisibility(shown, modifier, enter = reveal.enter, exit = reveal.exit) {
        val top by transition.animateDp({ Motion.disclose(Dp.VisibilityThreshold) }) { if (it == EnterExitState.Visible) gap else 0.dp }
        Box(Modifier.padding(top = top)) { kept.value?.let { content(it) } }
    }
}

fun <S> AnimatedContentTransitionScope<S>.swapInPlace(clip: Boolean = true): ContentTransform =
    (fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut)).using(if (clip) SwapSize else UnclippedSwapSize)

private fun swapSize(from: IntSize, to: IntSize): FiniteAnimationSpec<IntSize> =
    if (to.height < from.height) Motion.shrinkAfterSwapOut else Motion.panel(IntSize.VisibilityThreshold)

private val SwapSize = SizeTransform(sizeAnimationSpec = ::swapSize)

// The size animation starts a frame after the new content is measured, so with animations off a clipping container still cuts it for that frame
private val UnclippedSwapSize = SizeTransform(clip = false, sizeAnimationSpec = ::swapSize)

// A value read in a state that only a real change of it writes: a derived state of a fast-moving input invalidates every scope that reads it, a snapshotFlow does not.
@Composable
fun <T> rememberFedState(vararg inputs: Any?, read: () -> T): State<T> {
    val state = remember(*inputs) { mutableStateOf(Snapshot.withoutReadObservation(read)) }
    val latest by rememberUpdatedState(read)
    LaunchedEffect(*inputs) { snapshotFlow { latest() }.collect { state.value = it } }
    return state
}

@Composable
fun <T> rememberFed(vararg inputs: Any?, read: () -> T): T = rememberFedState(*inputs, read = read).value
