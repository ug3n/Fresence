package app.fresence.uikit

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role

@Composable
fun Modifier.pressable(
    enabled: Boolean = true,
    onClickLabel: String? = null,
    role: Role? = Role.Button,
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
    indication: Indication? = LocalIndication.current,
    onClick: () -> Unit,
): Modifier {
    val source = interactionSource.forHover(hover)
    return handCursor(enabled).clickable(source, indication, enabled, onClickLabel, role, onClick)
}

@Composable
fun Pressable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClickLabel: String? = null,
    role: Role? = Role.Button,
    interactionSource: MutableInteractionSource? = null,
    hover: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.pressable(enabled, onClickLabel, role, interactionSource, hover, onClick = onClick), content = content)
}

/** 0 at rest, 1 under the finger; a press shorter than the way down still goes all the way. */
@Composable
fun rememberPressDepth(interactions: InteractionSource): State<Float> {
    val depth = remember { Animatable(0f) }
    val spec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    LaunchedEffect(interactions, spec) {
        interactions.interactions.collect {
            when (it) {
                is PressInteraction.Press -> depth.animateTo(1f, spec)
                is PressInteraction.Release, is PressInteraction.Cancel -> depth.animateTo(0f, spec)
            }
        }
    }
    return depth.asState()
}
