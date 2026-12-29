package app.fresence.uikit.pointer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import app.fresence.uikit.theme.Motion

/**
 * A panel above [anchor] that is open while the mouse is over either of them, or while [held].
 * [bothModifier] goes on the anchor and on the panel: they live in two layers.
 */
@Composable
fun HoverPopup(
    anchorHeight: Dp,
    held: Boolean,
    panel: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    bothModifier: Modifier = Modifier,
    anchor: @Composable () -> Unit,
) {
    val overAnchor = remember { MutableInteractionSource() }
    val overPanel = remember { MutableInteractionSource() }
    val anchorHovered by overAnchor.collectIsHoveredAsState()
    val panelHovered by overPanel.collectIsHoveredAsState()
    val open = remember { MutableTransitionState(false) }
    open.targetState = anchorHovered || panelHovered || held
    Box(modifier.hoverable(overAnchor).then(bothModifier)) {
        anchor()
        if (open.currentState || open.targetState) {
            val step = with(LocalDensity.current) { anchorHeight.roundToPx() }
            Popup(alignment = Alignment.BottomCenter, offset = IntOffset(0, -step)) {
                AnimatedVisibility(open, enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()), exit = fadeOut(Motion.hoverLeave)) {
                    Box(Modifier.hoverable(overPanel).then(bothModifier)) { panel() }
                }
            }
        }
    }
}
