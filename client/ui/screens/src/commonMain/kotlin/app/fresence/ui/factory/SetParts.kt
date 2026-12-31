package app.fresence.ui.factory

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.model.scene.CustomCard
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_card_throw
import app.fresence.ui.resources.factory_card_throw_note
import app.fresence.ui.resources.factory_card_throw_title
import app.fresence.uikit.ConfirmDialog
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/** What a card is called where its name may still be missing. */
internal val CustomCard.title: String get() = name.ifEmpty { theme }

@Composable
internal fun PillSwitch(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    val shown by animateFloatAsState(if (enabled) 1f else 0f, Motion.disclose(), label = "switch")
    Row(modifier.graphicsLayer { alpha = shown }.clip(CircleShape).background(colors.surfaceContainerHigh).padding(4.dp).selectableGroup()) {
        labels.forEachIndexed { at, label ->
            val on = at == selected
            Box(
                Modifier.clip(CircleShape)
                    .background(if (on) colors.secondaryContainer else colors.surfaceContainerHigh)
                    .selectable(on, enabled, Role.Tab) { onSelect(at) }
                    .heightIn(min = 40.dp)
                    .padding(horizontal = 20.dp),
                Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (on) colors.onSecondaryContainer else colors.onSurfaceVariant,
                )
            }
        }
    }
}

internal fun Modifier.shrunk(natural: Dp, scale: Float) = layout { measurable, _ ->
    val placeable = measurable.measure(Constraints.fixedWidth(natural.roundToPx()))
    layout((placeable.width * scale).roundToInt(), (placeable.height * scale).roundToInt()) {
        placeable.placeWithLayer(0, 0) {
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin(0f, 0f)
        }
    }
}

/** Asks before a set that was used or corrected is thrown away. */
@Composable
internal fun ThrowAwayDialog(name: String, onThrow: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        stringResource(Res.string.factory_card_throw_title, name),
        stringResource(Res.string.factory_card_throw_note),
        stringResource(Res.string.factory_card_throw),
        onConfirm = onThrow,
        onDismiss = onDismiss,
    )
}
