package app.fresence.ui.room.sticker

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.card.sticker.StickerInks
import app.fresence.card.sticker.inkColor
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.sticker_eraser
import app.fresence.ui.resources.sticker_full
import app.fresence.ui.resources.sticker_pen
import app.fresence.ui.resources.sticker_resume
import app.fresence.ui.resources.sticker_stick
import app.fresence.ui.resources.sticker_text
import app.fresence.ui.resources.sticker_text_hint
import app.fresence.ui.resources.sticker_text_hint_desktop
import app.fresence.uikit.Button
import app.fresence.uikit.FieldShape
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.FilledTonalIconButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.ToggleButton
import app.fresence.uikit.Tooltip
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.returnsFocus
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Ink
import org.jetbrains.compose.resources.stringResource

internal const val INKS_DIMMED = 0.38f
private const val STICK_OFF_ALPHA = 0.6f
private val ToolbarShape = RoundedCornerShape(28.dp)
private val StripHeight = 80.dp
private val InkSide = 28.dp
private val InkRing = 40.dp
private const val WIDTH_DOT_ALPHA = 0.9f
private val WidthDots = listOf(4.dp, 8.dp, 14.dp)

private val Tools = listOf(
    Triple(StickerTool.PEN, "draw", Res.string.sticker_pen),
    Triple(StickerTool.ERASER, "ink_eraser", Res.string.sticker_eraser),
    Triple(StickerTool.TEXT, "title", Res.string.sticker_text),
)

@Composable
internal fun StickStrip(draft: StickerDraft, desktop: Boolean, onStick: () -> Unit) {
    val typing = draft.typing
    Column(Modifier.fillMaxWidth().returnsFocus(draft.field) { draft.typing != null }) {
        if (typing != null) TypingField(draft, typing, desktop)
        Box(Modifier.fillMaxWidth().height(StripHeight), contentAlignment = Alignment.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val motion = MaterialTheme.motionScheme
                AnimatedVisibility(
                    draft.empty && draft.kept.isNotEmpty(),
                    enter = fadeIn(motion.fastEffectsSpec()) + expandHorizontally(Motion.panel(IntSize.VisibilityThreshold)),
                    exit = fadeOut(motion.fastEffectsSpec()) + shrinkHorizontally(Motion.panel(IntSize.VisibilityThreshold)),
                ) { RestoreButton(draft::restoreKept) }
                StickButton(draft, onStick)
            }
            if (draft.full) {
                Text(
                    stringResource(Res.string.sticker_full),
                    Modifier.align(Alignment.BottomCenter),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
internal fun Toolbar(draft: StickerDraft) {
    val tools = if (draft.textTool) Tools else Tools.filter { it.first != StickerTool.TEXT }
    Surface(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp).returnsFocus(draft.field) { draft.typing != null },
        shape = ToolbarShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 12.dp)) {
            Row(
                Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tools.forEachIndexed { i, (tool, icon, name) ->
                    val checked = draft.tool == tool
                    ToggleButton(
                        checked = checked,
                        onCheckedChange = { draft.pickTool(tool) },
                        modifier = Modifier.weight(1f).height(48.dp).semantics {
                            role = Role.RadioButton
                            selected = checked
                        },
                        shapes = when (i) {
                            0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                            tools.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                            else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                        },
                        colors = ToggleButtonDefaults.tonalToggleButtonColors(containerColor = MaterialTheme.colorScheme.surfaceBright),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) {
                        Symbol(icon, size = 18.dp)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(name), maxLines = 1)
                    }
                }
                Spacer(Modifier.width(4.dp))
                val undo = stringResource(Res.string.action_undo)
                Tooltip(undo) {
                    FilledTonalIconButton(
                        onClick = draft::undo,
                        enabled = draft.canUndo,
                        shapes = IconButtonDefaults.shapes(),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceBright),
                    ) {
                        Symbol("undo", contentDescription = undo)
                    }
                }
            }
            val inkAlpha = if (draft.tool == StickerTool.ERASER) INKS_DIMMED else 1f
            Row(Modifier.fillMaxWidth().padding(top = 8.dp).graphicsLayer { alpha = inkAlpha }) {
                StickerInks.forEach { ink ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { InkDot(draft, ink) }
                }
            }
        }
    }
}

@Composable
internal fun StickButton(draft: StickerDraft, onStick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val on = draft.hasContent
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    val container by animateColorAsState(if (on) colors.primary else colors.surfaceContainerHighest, spec)
    val content by animateColorAsState(if (on) colors.onPrimary else colors.onSurfaceVariant.copy(alpha = STICK_OFF_ALPHA), spec)
    Button(
        onClick = onStick,
        enabled = on,
        modifier = Modifier.height(48.dp),
        shapes = ButtonDefaults.shapes(),
        colors = ButtonDefaults.buttonColors(container, content, container, content),
    ) {
        Symbol("arrow_outward", size = 20.dp)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(Res.string.sticker_stick))
    }
}

@Composable
internal fun RestoreButton(onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier.padding(end = 8.dp).height(48.dp).testTag("sticker-restore"),
        shapes = ButtonDefaults.shapes(),
    ) {
        Symbol("history", size = 20.dp)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(Res.string.sticker_resume))
    }
}

@Composable
internal fun InkDot(draft: StickerDraft, ink: Ink) {
    val colors = MaterialTheme.colorScheme
    val picked = draft.ink == ink
    val label = stringResource(InkNames.getValue(ink))
    val widthIndex = MarkerWidths.indexOf(draft.width).coerceAtLeast(0)
    val width = stringResource(WidthNames[widthIndex])
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.RadioButton) { draft.pickInk(ink) }.semantics {
            contentDescription = label
            selected = picked
            if (picked) stateDescription = width
        },
        contentAlignment = Alignment.Center,
    ) {
        if (picked) Box(Modifier.size(InkRing).background(colors.primary, CircleShape).padding(2.dp).background(colors.surfaceContainerHigh, CircleShape))
        Box(Modifier.size(InkSide).background(colors.outline, CircleShape).padding(1.dp).background(inkColor(ink), CircleShape), Alignment.Center) {
            if (picked) Box(Modifier.size(WidthDots[widthIndex]).background(Color.White.copy(alpha = WIDTH_DOT_ALPHA), CircleShape))
        }
    }
}

@Composable
private fun TypingField(draft: StickerDraft, typing: TextDraft, desktop: Boolean) {
    val onShow = rememberFocusOnShow()
    OutlinedTextField(
        value = typing.text,
        onValueChange = { draft.typing = TextDraft(typing.at, it) },
        placeholder = { Text(stringResource(if (desktop) Res.string.sticker_text_hint_desktop else Res.string.sticker_text_hint)) },
        singleLine = true,
        shape = FieldShape,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { draft.commitText() }),
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).focusRequester(onShow).focusRequester(draft.field),
    )
}
