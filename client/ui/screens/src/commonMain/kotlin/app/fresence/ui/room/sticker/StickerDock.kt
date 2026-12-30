@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.fresence.ui.room.sticker

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.material3.VerticalSlider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import app.fresence.card.sticker.StickerInks
import app.fresence.card.sticker.inkColor
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.sticker_eraser
import app.fresence.ui.resources.sticker_ink_colour
import app.fresence.ui.resources.sticker_line_width
import app.fresence.ui.resources.sticker_mode_exchange
import app.fresence.ui.resources.sticker_mode_plain
import app.fresence.ui.resources.sticker_text
import app.fresence.uikit.BackHandler
import app.fresence.uikit.IconButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.ToggleButton
import app.fresence.uikit.Tooltip
import app.fresence.uikit.pressable
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.PaperKnob
import app.fresence.uikit.theme.cardSurface
import fresence.content.v1.Ink
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

internal const val TOOLBAR_TAG = "sticker-toolbar"
internal const val WIDTH_TAG = "sticker-width"
internal const val EXCHANGE_MODE_TAG = "sticker-mode-exchange"

private const val THINNEST = 6f
private const val POPUP_SHRUNK = 0.8f
private val DockShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
private val DockEdge = 12.dp
private val ToolbarHeight = 64.dp
private val ModeRowHeight = 48.dp
private val ModeIcon = 20.dp
private val ModeIconGap = 6.dp
private val ModePadding = PaddingValues(horizontal = 16.dp)
private val ToolCell = 48.dp
private val ToolIcon = 24.dp
private val InkSide = 28.dp
private val InkOpenSide = 44.dp
private val InkOpenShape = RoundedCornerShape(14.dp)
private val InkOutline = 1.5.dp
private val SwatchSide = 34.dp
private val PopupShape = RoundedCornerShape(32.dp)
private val PopupGap = 20.dp
private val PopupShadow = 8.dp
private val PopupAir = 8.dp
private val WidthPopupWidth = 64.dp
private val WidthPopupHeight = 232.dp
private val SliderLength = 200.dp

internal fun widthAt(share: Float): Int = (THINNEST * 10f.pow(share.coerceIn(0f, 1f))).roundToInt()

internal fun shareOf(width: Int): Float = log10(width / THINNEST).coerceIn(0f, 1f)

internal enum class DockPick { INK, WIDTH }

@Stable
internal class DockPopups {
    var open by mutableStateOf<DockPick?>(null)
    val buttons = mutableStateMapOf<DockPick, Rect>()

    fun toggle(pick: DockPick) {
        open = pick.takeIf { it != open }
    }
}

@Composable
internal fun EditorDock(draft: StickerDraft, popups: DockPopups, insets: WindowInsets, shoot: () -> Unit, modifier: Modifier = Modifier, send: () -> Unit) {
    val motion = MaterialTheme.motionScheme
    Surface(
        modifier.widthIn(max = EditorMaxWidth).fillMaxWidth().testTag("sticker-dock"),
        shape = DockShape,
        color = MaterialTheme.colorScheme.cardSurface,
    ) {
        Column(Modifier.windowInsetsPadding(insets).padding(DockEdge)) {
            AnimatedVisibility(
                draft.mechanic == Mechanic.PLAIN,
                enter = expandVertically(Motion.panel(IntSize.VisibilityThreshold)) + fadeIn(motion.fastEffectsSpec()),
                exit = shrinkVertically(Motion.panel(IntSize.VisibilityThreshold)) + fadeOut(motion.fastEffectsSpec()),
            ) {
                InkToolbar(draft, popups, Modifier.padding(bottom = DockEdge))
            }
            AnimatedVisibility(
                draft.mechanic == Mechanic.EXCHANGE,
                enter = expandVertically(Motion.panel(IntSize.VisibilityThreshold)) + fadeIn(motion.fastEffectsSpec()),
                exit = shrinkVertically(Motion.panel(IntSize.VisibilityThreshold)) + fadeOut(motion.fastEffectsSpec()),
            ) {
                AskQuestions(draft.ask, Modifier.padding(bottom = DockEdge))
            }
            ModeRow(draft, popups, shoot, send)
        }
    }
}

@Composable
private fun InkToolbar(draft: StickerDraft, popups: DockPopups, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(modifier.fillMaxWidth().testTag(TOOLBAR_TAG)) {
        val across = maxWidth - DockEdge * 2
        HorizontalFloatingToolbar(
            expanded = true,
            modifier = Modifier.fillMaxWidth().height(ToolbarHeight),
            colors = FloatingToolbarDefaults.standardFloatingToolbarColors(toolbarContainerColor = colors.surfaceBright),
            contentPadding = PaddingValues(horizontal = DockEdge),
        ) {
            Row(Modifier.width(across), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                InkButton(draft, popups)
                ToolToggle(
                    "line_weight",
                    Res.string.sticker_line_width,
                    popups.open == DockPick.WIDTH,
                    Modifier.onGloballyPositioned { popups.buttons[DockPick.WIDTH] = it.boundsInRoot() },
                ) { popups.toggle(DockPick.WIDTH) }
                val erasing = draft.tool == StickerTool.ERASER
                ToolToggle("ink_eraser", Res.string.sticker_eraser, erasing) {
                    popups.open = null
                    draft.pickTool(if (erasing) StickerTool.PEN else StickerTool.ERASER)
                }
                val undo = stringResource(Res.string.action_undo)
                Tooltip(undo) {
                    IconButton(draft::undo, enabled = draft.canUndo) { Symbol("undo", size = ToolIcon, contentDescription = undo) }
                }
                val typing = draft.tool == StickerTool.TEXT
                ToolToggle("keyboard", Res.string.sticker_text, typing) {
                    popups.open = null
                    draft.pickTool(if (typing) StickerTool.PEN else StickerTool.TEXT)
                }
            }
        }
    }
}

@Composable
private fun ToolToggle(symbol: String, label: StringResource, on: Boolean, modifier: Modifier = Modifier, toggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val name = stringResource(label)
    Tooltip(name) {
        FilledIconToggleButton(
            on,
            { toggle() },
            IconButtonDefaults.toggleableShapes(),
            modifier,
            colors = IconButtonDefaults.filledIconToggleButtonColors(
                containerColor = Color.Transparent,
                contentColor = colors.onSurface,
                checkedContainerColor = colors.secondary,
                checkedContentColor = colors.onSecondary,
            ),
        ) { Symbol(symbol, size = ToolIcon, contentDescription = name) }
    }
}

@Composable
private fun InkButton(draft: StickerDraft, popups: DockPopups) {
    val colors = MaterialTheme.colorScheme
    val open = popups.open == DockPick.INK
    val name = stringResource(Res.string.sticker_ink_colour)
    Box(
        Modifier.size(ToolCell).onGloballyPositioned { popups.buttons[DockPick.INK] = it.boundsInRoot() }.clip(CircleShape)
            .pressable(role = Role.Button) { popups.toggle(DockPick.INK) }.semantics {
                contentDescription = name
                selected = open
            },
        contentAlignment = Alignment.Center,
    ) {
        val ring = if (open) colors.secondary else Color.Transparent
        Box(Modifier.size(InkOpenSide).background(ring, if (open) InkOpenShape else CircleShape), Alignment.Center) {
            Box(
                Modifier.size(InkSide).alpha(if (draft.tool == StickerTool.ERASER) INKS_DIMMED else 1f)
                    .background(colors.outline, CircleShape).padding(InkOutline).background(inkColor(draft.ink, draft.color), CircleShape),
            )
        }
    }
}

@Composable
private fun ModeRow(draft: StickerDraft, popups: DockPopups, shoot: () -> Unit, send: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = ModeRowHeight), verticalAlignment = Alignment.CenterVertically) {
        val camera = draft.camera != null
        if (draft.mechanics(camera).size > 1) ModeSwitch(draft, popups, camera, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
        if (draft.mechanic == Mechanic.EXCHANGE) AskButtons(draft, shoot, send) else StickButton(draft, send)
    }
}

/** The action beside it is measured first: where the rest is too narrow the labels go, the resting mode's first. */
@Composable
private fun ModeSwitch(draft: StickerDraft, popups: DockPopups, camera: Boolean, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val labels = fittingLabels(draft.mechanic, maxWidth)
        Row(Modifier.selectableGroup(), Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
            val step = { to: Mechanic ->
                if (draft.mechanic != to) {
                    popups.open = null
                    draft.step(camera)
                }
            }
            val button: @Composable (Mechanic, ToggleButtonShapes, Modifier) -> Unit = { mode, shapes, tagged ->
                ModeButton(draft, mode, labels.names(mode == draft.mechanic), shapes, step, tagged)
            }
            button(Mechanic.PLAIN, ButtonGroupDefaults.connectedLeadingButtonShapes(), Modifier)
            button(Mechanic.EXCHANGE, ButtonGroupDefaults.connectedTrailingButtonShapes(), Modifier.testTag(EXCHANGE_MODE_TAG))
        }
    }
}

private enum class ModeLabels {
    BOTH,
    PICKED,
    NONE,
    ;

    fun names(picked: Boolean): Boolean = this == BOTH || this == PICKED && picked
}

private val Mechanic.symbol: String
    get() = when (this) {
        Mechanic.PLAIN -> "draw"
        Mechanic.EXCHANGE -> "photo_camera"
    }

private val Mechanic.label: StringResource
    get() = when (this) {
        Mechanic.PLAIN -> Res.string.sticker_mode_plain
        Mechanic.EXCHANGE -> Res.string.sticker_mode_exchange
    }

@Composable
private fun fittingLabels(picked: Mechanic, room: Dp): ModeLabels {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    val direction = LocalLayoutDirection.current
    val sides = ModePadding.calculateStartPadding(direction) + ModePadding.calculateEndPadding(direction)
    val names = Mechanic.entries.associateWith { mode ->
        val name = stringResource(mode.label)
        with(LocalDensity.current) { measurer.measure(name, style).size.width.toDp() }
    }
    fun width(labels: ModeLabels): Dp = Mechanic.entries.fold(ButtonGroupDefaults.ConnectedSpaceBetween) { sum, mode ->
        val name = if (labels.names(mode == picked)) ModeIconGap + names.getValue(mode) else 0.dp
        sum + max(sides + ModeIcon + name, ButtonDefaults.MinWidth)
    }
    return ModeLabels.entries.firstOrNull { width(it) <= room } ?: ModeLabels.NONE
}

@Composable
private fun ModeButton(
    draft: StickerDraft,
    mode: Mechanic,
    named: Boolean,
    shapes: ToggleButtonShapes,
    pick: (Mechanic) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    ToggleButton(
        draft.mechanic == mode,
        { pick(mode) },
        modifier.height(ModeRowHeight),
        enabled = !draft.flying,
        shapes = shapes,
        colors = ToggleButtonDefaults.toggleButtonColors(
            containerColor = colors.surfaceBright,
            contentColor = colors.onSurface,
            checkedContainerColor = colors.secondary,
            checkedContentColor = colors.onSecondary,
        ),
        contentPadding = ModePadding,
    ) {
        val name = stringResource(mode.label)
        Symbol(mode.symbol, size = ModeIcon, contentDescription = name.takeUnless { named })
        if (named) {
            Spacer(Modifier.width(ModeIconGap))
            Text(name, maxLines = 1)
        }
    }
}

// Drawn in the editor's own tree: a popup window would take the focus from the field and close the keyboard.
@Composable
internal fun BoxScope.DockPopupLayer(draft: StickerDraft, popups: DockPopups) {
    val origin = remember { mutableStateOf(Offset.Zero) }
    val open = popups.open
    BackHandler(open != null) { popups.open = null }
    Box(Modifier.matchParentSize().onGloballyPositioned { origin.value = it.positionInRoot() }) {
        // A sibling under the popups: as their parent it would take every release they leave unconsumed for an outside tap.
        if (open != null) {
            Box(Modifier.matchParentSize().pressable(role = null, hover = false, indication = null) { popups.open = null })
        }
        DockPick.entries.forEach { pick ->
            DockPopup(popups, pick, { origin.value }) {
                when (pick) {
                    DockPick.INK -> InkChoice(draft) { popups.open = null }
                    DockPick.WIDTH -> WidthChoice(draft)
                }
            }
        }
    }
}

@Composable
private fun DockPopup(popups: DockPopups, pick: DockPick, origin: () -> Offset, content: @Composable () -> Unit) {
    val motion = MaterialTheme.motionScheme
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = popups.open == pick
    if (!shown.currentState && !shown.targetState) return
    val fromButton = TransformOrigin(0.5f, 1f)
    AnimatedVisibility(
        shown,
        Modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight))
            layout(constraints.maxWidth, constraints.maxHeight) {
                val button = popups.buttons[pick]?.translate(-origin()) ?: return@layout
                val edge = DockEdge.roundToPx()
                val x = (button.center.x.roundToInt() - placeable.width / 2).coerceIn(edge, (constraints.maxWidth - placeable.width - edge).coerceAtLeast(edge))
                val y = (button.top.roundToInt() - PopupGap.roundToPx() - placeable.height).coerceAtLeast(0)
                placeable.place(x, y)
            }
        },
        enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(Motion.panel(Motion.RestFraction), POPUP_SHRUNK, fromButton),
        exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(Motion.panel(Motion.RestFraction), POPUP_SHRUNK, fromButton),
    ) {
        Surface(
            Modifier.graphicsLayer { clip = false },
            shape = PopupShape,
            color = MaterialTheme.colorScheme.surfaceBright,
            shadowElevation = PopupShadow,
            content = content,
        )
    }
}

@Composable
private fun InkChoice(draft: StickerDraft, picked: () -> Unit) {
    Row(Modifier.selectableGroup().padding(PopupAir)) {
        StickerInks.forEach { ink -> InkSwatch(draft, ink, picked) }
    }
}

@Composable
private fun InkSwatch(draft: StickerDraft, ink: Ink, picked: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val current = draft.ink == ink && draft.color == null
    val label = stringResource(InkNames.getValue(ink))
    Box(
        Modifier.size(ToolCell).clip(CircleShape).pressable(role = Role.RadioButton) {
            draft.useInk(ink)
            picked()
        }.semantics {
            contentDescription = label
            selected = current
        },
        contentAlignment = Alignment.Center,
    ) {
        val color = inkColor(ink)
        Box(Modifier.size(SwatchSide).background(colors.outline, CircleShape).padding(InkOutline).background(color, CircleShape), Alignment.Center) {
            if (current) Symbol("check", size = 20.dp, tint = PaperKnob)
        }
    }
}

@Composable
private fun WidthChoice(draft: StickerDraft) {
    val name = stringResource(Res.string.sticker_line_width)
    val state = remember(draft) { SliderState(shareOf(draft.width)) }
    state.onValueChange = {
        state.value = it
        draft.width = widthAt(it)
    }
    Box(Modifier.size(WidthPopupWidth, WidthPopupHeight), Alignment.Center) {
        VerticalSlider(state, Modifier.height(SliderLength).testTag(WIDTH_TAG).semantics { contentDescription = name }, reverseDirection = true)
    }
}
