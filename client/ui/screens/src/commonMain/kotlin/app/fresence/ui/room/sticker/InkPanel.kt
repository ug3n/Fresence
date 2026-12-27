package app.fresence.ui.room.sticker

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.card.sticker.StickerInks
import app.fresence.card.sticker.inkColor
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.sticker_eraser
import app.fresence.ui.resources.sticker_line_width
import app.fresence.uikit.GestureAxis
import app.fresence.uikit.GestureEffect
import app.fresence.uikit.GestureHandlers
import app.fresence.uikit.Symbol
import app.fresence.uikit.gestureOwner
import app.fresence.uikit.pressable
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.cardSurface
import fresence.content.v1.Ink
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

private const val THINNEST = 6f
private const val OFF_ALPHA = 0.38f
private val WedgeHeight = 48.dp
private val CellHeight = 48.dp
private val PanelAir = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
private val PanelShape = RoundedCornerShape(28.dp)
private val WedgeThin = 2.dp
private val WedgeThick = 9.dp
private val ThumbRadius = 14.dp
private val ThumbDot = 4.dp
private val WedgeSide = 6.dp
private val DotSide = 28.dp
private val CircleSide = 40.dp
internal val InkPanelHeight = WedgeHeight + CellHeight + 20.dp

internal fun widthAt(share: Float): Int = (THINNEST * 10f.pow(share.coerceIn(0f, 1f))).roundToInt()

internal fun shareOf(width: Int): Float = log10(width / THINNEST).coerceIn(0f, 1f)

private val ColorScheme.idleOnPanel: Color get() = if (surface.luminance() < 0.5f) surfaceBright else surfaceDim

@Composable
internal fun InkPanel(draft: StickerDraft, modifier: Modifier = Modifier) {
    var drawn by remember(draft) { mutableStateOf(false) }
    if (draft.items.isNotEmpty()) drawn = true
    val motion = MaterialTheme.motionScheme
    Surface(modifier.fillMaxWidth().testTag("sticker-panel"), shape = PanelShape, color = MaterialTheme.colorScheme.cardSurface) {
        Column(Modifier.padding(PanelAir)) {
            AnimatedVisibility(
                drawn,
                enter = expandVertically(Motion.panel(IntSize.VisibilityThreshold)) + fadeIn(motion.fastEffectsSpec()),
                exit = shrinkVertically(Motion.panel(IntSize.VisibilityThreshold)) + fadeOut(motion.fastEffectsSpec()),
            ) { Wedge(draft) }
            Row(Modifier.fillMaxWidth().height(CellHeight).selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                val inks = Modifier.graphicsLayer { alpha = if (draft.tool == StickerTool.ERASER) INKS_DIMMED else 1f }
                StickerInks.forEach { ink -> Cell { InkCircle(draft, ink, inks) } }
                val idle = MaterialTheme.colorScheme.idleOnPanel
                Cell {
                    val erasing = draft.tool == StickerTool.ERASER
                    val next = if (erasing) StickerTool.PEN else StickerTool.ERASER
                    RoundButton("ink_eraser", Res.string.sticker_eraser, { draft.pickTool(next) }, on = erasing, rest = idle)
                }
                Cell { RoundButton("undo", Res.string.action_undo, draft::undo, enabled = draft.canUndo, rest = idle) }
            }
        }
    }
}

@Composable
private fun RowScope.Cell(content: @Composable () -> Unit) = Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { content() }

@Composable
private fun InkCircle(draft: StickerDraft, ink: Ink, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val picked = draft.ink == ink
    val label = stringResource(InkNames.getValue(ink))
    Box(
        modifier.size(CellHeight).clip(CircleShape).pressable(role = Role.RadioButton) { draft.useInk(ink) }.semantics {
            contentDescription = label
            selected = picked
        },
        contentAlignment = Alignment.Center,
    ) {
        if (picked) Box(Modifier.size(CircleSide).background(colors.primary, CircleShape).padding(2.dp).background(colors.cardSurface, CircleShape))
        Box(Modifier.size(DotSide).background(colors.outline, CircleShape).padding(1.dp).background(inkColor(ink), CircleShape))
    }
}

@Composable
internal fun RoundButton(
    symbol: String,
    label: StringResource,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    on: Boolean = false,
    enabled: Boolean = true,
    rest: Color = MaterialTheme.colorScheme.surfaceBright,
) {
    val colors = MaterialTheme.colorScheme
    val name = stringResource(label)
    Box(
        modifier.size(CellHeight).clip(CircleShape).pressable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { selected = on },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(CircleSide).background(if (on) colors.secondary else rest, CircleShape), Alignment.Center) {
            Symbol(
                symbol,
                Modifier.alpha(if (enabled) 1f else OFF_ALPHA),
                size = 22.dp,
                tint = if (on) colors.onSecondary else colors.onSurface,
                contentDescription = name,
            )
        }
    }
}

private class WedgeSlide(private val draft: StickerDraft, private val edge: Float) {
    var track = 0
    private var before = draft.width

    val handlers = GestureHandlers(
        onPress = {
            before = draft.width
            put(it.position.x)
        },
        onDrag = { put(it.position.x) },
        onEnd = { effect, _ -> if (effect == GestureEffect.Cancelled) draft.width = before },
    )

    private fun put(x: Float) {
        draft.width = widthAt((x - edge) / (track - 2 * edge))
    }
}

@Composable
private fun Wedge(draft: StickerDraft) {
    val colors = MaterialTheme.colorScheme
    val name = stringResource(Res.string.sticker_line_width)
    val thumbEdge = with(LocalDensity.current) { ThumbRadius.toPx() }
    val slide = remember(draft, thumbEdge) { WedgeSlide(draft, thumbEdge) }
    Box(
        Modifier.fillMaxWidth().height(WedgeHeight).padding(horizontal = WedgeSide).testTag("sticker-wedge").semantics {
            contentDescription = name
            progressBarRangeInfo = ProgressBarRangeInfo(shareOf(draft.width), 0f..1f)
            setProgress { share ->
                draft.width = widthAt(share)
                true
            }
        }.onSizeChanged { slide.track = it.width }.gestureOwner(slide, slide.handlers, GestureAxis.Horizontal).drawBehind {
            val thin = WedgeThin.toPx()
            val thick = WedgeThick.toPx()
            val edge = ThumbRadius.toPx()
            val y = size.height / 2
            val track = Path().apply {
                moveTo(0f, y - thin)
                lineTo(size.width - thick, y - thick)
                arcTo(Rect(size.width - 2 * thick, y - thick, size.width, y + thick), -90f, 180f, false)
                lineTo(0f, y + thin)
                close()
            }
            drawPath(track, colors.idleOnPanel)
            val thumb = Offset(edge + shareOf(draft.width) * (size.width - 2 * edge), y)
            drawCircle(colors.primary, edge, thumb)
            drawCircle(colors.onPrimary, ThumbDot.toPx(), thumb)
        },
    )
}
