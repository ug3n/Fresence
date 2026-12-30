package app.fresence.ui.room.sticker

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.fresence.card.sticker.inkColor
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.sticker_resume
import app.fresence.ui.resources.sticker_stick
import app.fresence.ui.resources.sticker_stick_back
import app.fresence.uikit.Button
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.Symbol
import fresence.content.v1.Ink
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

internal const val INKS_DIMMED = 0.38f
private const val STICK_OFF_ALPHA = 0.6f
private val InkSide = 28.dp
private val InkRing = 40.dp
private const val WIDTH_DOT_ALPHA = 0.9f
private val WidthDotLeast = 4.dp
private val WidthDotMost = 20.dp

@Composable
internal fun StickButton(draft: StickerDraft, onStick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val on = draft.canStick
    val back = draft.continued != null
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    val container by animateColorAsState(if (on) colors.primary else colors.surfaceContainerHighest, spec)
    val content by animateColorAsState(if (on) colors.onPrimary else colors.onSurfaceVariant.copy(alpha = STICK_OFF_ALPHA), spec)
    Button(
        onClick = onStick,
        enabled = on,
        modifier = Modifier.height(if (back) 56.dp else 48.dp),
        shapes = ButtonDefaults.shapes(),
        colors = ButtonDefaults.buttonColors(container, content, container, content),
    ) {
        Symbol(if (back) "reply" else "arrow_outward", size = 20.dp)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(if (back) Res.string.sticker_stick_back else Res.string.sticker_stick))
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
    val picked = draft.ink == ink && draft.color == null
    val label = stringResource(InkNames.getValue(ink))
    val width = stringResource(WidthNames[MarkerWidths.indices.minBy { abs(MarkerWidths[it] - draft.width) }])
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
            val dot = (draft.width / 2).dp.coerceIn(WidthDotLeast, WidthDotMost)
            if (picked) Box(Modifier.size(dot).background(Color.White.copy(alpha = WIDTH_DOT_ALPHA), CircleShape))
        }
    }
}
