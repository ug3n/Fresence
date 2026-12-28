package app.fresence.ui.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import app.fresence.ui.PageLoading
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.card_editor_use_main
import app.fresence.ui.resources.packs_open
import app.fresence.uikit.CancelButton
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.OutlinedButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.fixedHeight
import app.fresence.uikit.handCursor
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import androidx.compose.runtime.State as ComposeState

internal const val BAR_STEPS = 1
internal const val PACKS_STEPS = 1
internal val PacksSlotHeight = 48.dp
internal const val TOP_SLOT = "editor_top"

@Composable
internal fun HoldPage(shown: ComposeState<Boolean>) {
    PageLoading(!shown.value)
}

internal val EditorBarHeight = 44.dp

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun TopSlot(shown: ComposeState<Boolean>, bar: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().testTag(TOP_SLOT)) {
        if (shown.value) {
            bar()
        } else {
            Spacer(Modifier.fillMaxWidth().windowInsetsPadding(TopAppBarDefaults.windowInsets).height(EditorBarHeight))
        }
    }
}

@Composable
internal fun PacksSlot(
    shown: ComposeState<Boolean>,
    quick: (@Composable () -> QuickPacks?)?,
    modifier: Modifier = Modifier,
    button: @Composable (QuickRest) -> Unit,
) {
    if (shown.value) {
        val fill = MaterialTheme.colorScheme.secondaryContainer
        QuickPackHold(quick?.invoke(), { fill }, modifier, content = button)
    } else {
        Spacer(modifier.height(PacksSlotHeight))
    }
}

private val PacksRowGap = 8.dp
private val ButtonIconSize = 18.dp
private val ButtonIconGap = 8.dp

@Composable
internal fun PacksRow(
    shown: ComposeState<Boolean>,
    quick: (@Composable () -> QuickPacks?)?,
    onPacks: () -> Unit,
    ownCard: Boolean,
    onUseMain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (reveal, fade) = rememberButtonReveal(ownCard)
    val present by remember { derivedStateOf { shown.value && reveal.value > 0f } }
    Layout(
        content = {
            PacksSlot(shown, quick, Modifier.zIndex(1f).padding(horizontal = PacksRowGap / 2)) { PacksButton(onPacks, it) }
            if (present) UseMainButton(onUseMain, Modifier.padding(horizontal = PacksRowGap / 2))
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val pack = measurables[0].measure(loose)
        val main = measurables.getOrNull(1)?.measure(loose)
        val gap = PacksRowGap.roundToPx()
        val progress = reveal.value.coerceIn(0f, 1f)
        when {
            main == null -> layout(pack.width, pack.height) { pack.place(0, 0) }
            pack.width + main.width <= constraints.maxWidth -> {
                val height = maxOf(pack.height, main.height)
                layout(pack.width + (main.width * progress).roundToInt(), height) {
                    pack.place(0, (height - pack.height) / 2)
                    placeRevealed(main, pack.width, (height - main.height) / 2, progress, 1f) { fade.value }
                }
            }
            else -> {
                val height = pack.height + (progress * (gap + main.height)).roundToInt()
                val shownRows = ((height - pack.height - gap).toFloat() / main.height).coerceIn(0f, 1f)
                val width = maxOf(pack.width, main.width)
                layout(width, height) {
                    pack.place((width - pack.width) / 2, 0)
                    placeRevealed(main, (width - main.width) / 2, pack.height + gap, 1f, shownRows) { fade.value }
                }
            }
        }
    }
}

private fun MeasureScope.buttonChrome(): Int {
    val padding = ButtonDefaults.contentPaddingFor(ButtonDefaults.MinHeight)
    return (padding.calculateLeftPadding(layoutDirection) + padding.calculateRightPadding(layoutDirection) + ButtonIconSize + ButtonIconGap).roundToPx()
}

@Composable
internal fun PackStrip(
    shown: ComposeState<Boolean>,
    quick: (@Composable () -> QuickPacks?)?,
    onPacks: () -> Unit,
    onQuickPick: () -> Unit,
    ownCard: Boolean,
    onUseMain: () -> Unit,
    compact: () -> Float,
    undoRoom: () -> Float,
    modifier: Modifier = Modifier,
) {
    val (reveal, fade) = rememberButtonReveal(ownCard)
    val present by remember { derivedStateOf { reveal.value > 0f } }
    val packsLabel = labelSize(stringResource(Res.string.packs_open))
    val widest = if (present) maxOf(packsLabel.width, labelSize(stringResource(Res.string.card_editor_use_main)).width) else 0
    val live = shown.value
    Layout(
        content = {
            HeldPacksPill(live, { quick?.invoke()?.picking(onQuickPick) }, packsLabel.height, onPacks, compact)
            if (present) UseMainButton({ if (undoRoom() == 0f) onUseMain() })
        },
        modifier = modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val gap = PacksRowGap.roundToPx()
        val half = (width - gap) / 2
        val progress = reveal.value.coerceIn(0f, 1f)
        val sideBySide = widest + buttonChrome() <= half
        val undo = undoRoom()
        val besideUndo = width - ((UndoSize + PacksRowGap).toPx() * undo).roundToInt()
        val fullWidth = (if (sideBySide) lerp(width.toFloat(), half.toFloat(), progress).roundToInt() else width).coerceAtMost(besideUndo)
        val small = compact()
        val pillWidth = ((packsLabel.width * PILL_TEXT_SCALE).roundToInt() + PillPad.roundToPx() * 2).coerceAtMost(width)
        val packWidth = lerp(fullWidth.toFloat(), pillWidth.toFloat(), small).roundToInt()
        val packLeft = ((width - pillWidth) / 2 * small).roundToInt()
        val pack = measurables[0].measure(Constraints.fixedWidth(packWidth))
        val main = measurables.getOrNull(1)?.measure(Constraints.fixedWidth(if (sideBySide) half else width))
        val yielded = { maxOf(compact(), if (sideBySide) undoRoom() else 0f) }
        val mainAlpha = { fade.value * (1f - yielded() * PILL_FADE_SPEED).coerceAtLeast(0f) }
        val placeMain = live && yielded() < 1f
        when {
            main == null -> layout(width, pack.height) { pack.place(packLeft, 0) }
            sideBySide -> {
                val height = maxOf(pack.height, main.height)
                layout(width, height) {
                    pack.place(packLeft, (height - pack.height) / 2)
                    val left = fullWidth + gap
                    if (placeMain) {
                        placeRevealed(main, left, (height - main.height) / 2, ((width - left).toFloat() / main.width).coerceIn(0f, 1f), 1f, mainAlpha)
                    }
                }
            }
            else -> {
                val height = pack.height + (progress * (gap + main.height)).roundToInt()
                layout(width, height) {
                    pack.place(packLeft, 0)
                    if (placeMain) {
                        val shownRows = ((height - pack.height - gap).toFloat() / main.height).coerceIn(0f, 1f)
                        placeRevealed(main, 0, pack.height + gap, 1f, shownRows, mainAlpha)
                    }
                }
            }
        }
    }
}

private const val PILL_TEXT_SCALE = 12f / 14f
private const val PILL_FADE_SPEED = 3f
private val PillPad = 16.dp
private val PillHeight = 28.dp

@Composable
private fun HeldPacksPill(live: Boolean, quick: @Composable () -> QuickPacks?, labelHeight: Int, onPacks: () -> Unit, compact: () -> Float) {
    val scheme = MaterialTheme.colorScheme
    val fill = { lerp(scheme.secondaryContainer, scheme.surfaceContainerHighest, compact()) }
    Box(Modifier.zIndex(1f), propagateMinConstraints = true) {
        if (live) {
            QuickPackHold(quick(), fill, growsUp = true) { PacksPill(labelHeight, onPacks, compact, it) }
        } else {
            Spacer(Modifier.height(PacksSlotHeight))
        }
    }
}

@Composable
private fun PacksPill(labelHeight: Int, onClick: () -> Unit, compact: () -> Float, rest: QuickRest) {
    val scheme = MaterialTheme.colorScheme
    val pillHeight = with(LocalDensity.current) { maxOf(PillHeight, (labelHeight * PILL_TEXT_SCALE).toDp()) }
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxWidth().height(PacksSlotHeight).handCursor().clickable(source, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .fixedHeight { lerp(ButtonDefaults.MinHeight, pillHeight, compact()) }
                .then(rest.surface)
                .clip(CircleShape)
                .drawBehind { drawRect(rest.ownFill()) }
                .indication(source, LocalIndication.current),
            contentAlignment = Alignment.Center,
        ) {
            Row(Modifier.wrapContentSize(unbounded = true), verticalAlignment = Alignment.CenterVertically) {
                val shift = { (ButtonIconSize + ButtonIconGap) * (compact() / 2) }
                Box(
                    Modifier.graphicsLayer {
                        alpha = (1f - compact() * PILL_FADE_SPEED).coerceAtLeast(0f)
                        translationX = -shift().toPx()
                    },
                ) {
                    Symbol("dashboard_customize", size = ButtonIconSize, tint = scheme.onSecondaryContainer)
                }
                Spacer(Modifier.width(ButtonIconGap))
                BasicText(
                    stringResource(Res.string.packs_open),
                    Modifier.graphicsLayer {
                        val scale = 1f - compact() * (1f - PILL_TEXT_SCALE)
                        scaleX = scale
                        scaleY = scale
                        translationX = -shift().toPx()
                    },
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    color = { lerp(scheme.onSecondaryContainer, scheme.onSurface, compact()) },
                )
            }
        }
    }
}

internal fun QuickPacks.picking(onPick: () -> Unit) = QuickPacks(titles, current, onHover) {
    if (it != current) onPick()
    onEnd(it)
}

@Composable
private fun labelSize(text: String): IntSize {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    return remember(measurer, text, style) { measurer.measure(text, style, maxLines = 1).size }
}

private data class ButtonReveal(val size: Animatable<Float, AnimationVector1D>, val fade: Animatable<Float, AnimationVector1D>)

@Composable
private fun rememberButtonReveal(wanted: Boolean): ButtonReveal {
    val reveal = remember { (if (wanted) 1f else 0f).let { ButtonReveal(Animatable(it), Animatable(it)) } }
    LaunchedEffect(wanted) {
        coroutineScope {
            if (wanted) {
                launch { reveal.size.animateTo(1f, Motion.panel(Motion.RestFraction)) }
                launch { reveal.fade.animateTo(1f, Motion.swapIn) }
            } else {
                launch { reveal.size.animateTo(0f, Motion.afterSwapOut(Motion.panel(Motion.RestFraction))) }
                launch { reveal.fade.animateTo(0f, Motion.swapOut) }
            }
        }
    }
    return reveal
}

private fun Placeable.PlacementScope.placeRevealed(placeable: Placeable, x: Int, y: Int, shownWidth: Float, shownHeight: Float, alpha: () -> Float) {
    val shape = RevealShape(shownWidth, shownHeight)
    placeable.placeWithLayer(x, y) {
        this.alpha = alpha()
        this.shape = shape
        clip = true
    }
}

private class RevealShape(private val width: Float, private val height: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rectangle(Rect(0f, 0f, size.width * width, size.height * height))
}

@Composable
internal fun PacksButton(onClick: () -> Unit, rest: QuickRest) {
    Box(Modifier.heightIn(min = PacksSlotHeight), contentAlignment = Alignment.Center) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            FilledTonalButton(
                onClick,
                modifier = rest.surface,
                shapes = ButtonDefaults.shapes(pressedShape = ButtonDefaults.shape),
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = rest.ownFill()),
            ) {
                Symbol("dashboard_customize", size = ButtonIconSize)
                Spacer(Modifier.width(ButtonIconGap))
                Text(stringResource(Res.string.packs_open), maxLines = 1)
            }
        }
    }
}

@Composable
internal fun UseMainButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(onClick, modifier = modifier, shapes = ButtonDefaults.shapes(pressedShape = ButtonDefaults.shape)) {
        Symbol("undo", size = ButtonIconSize)
        Spacer(Modifier.width(ButtonIconGap))
        Text(stringResource(Res.string.card_editor_use_main), maxLines = 1)
    }
}

@Composable
internal fun ReplacePrompt(text: String, onCancel: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.large) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol("touch_app")
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            CancelButton(onCancel)
        }
    }
}
