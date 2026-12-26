package app.fresence.ui.room

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.fresence.ui.room.clip.ClipFabSize
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.Motion

internal val FabRingSize = ClipFabSize + 8.dp
internal val FabRingStroke = 3.dp
private val FabBadgeSize = 22.dp
private val FabBadgeGlyph = 15.dp
private const val FAB_RING_TRACK_ALPHA = 0.18f

@Composable
fun FabOutboxMark(sending: Boolean, sendingProgress: Float, waiting: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val enter = fadeIn(Motion.swapIn)
    val exit = fadeOut(Motion.swapOut)
    Box(modifier) {
        // A fading layer is clipped to its own node, so the ring's node has the ring's size, not the button's.
        AnimatedVisibility(sending, Modifier.align(Alignment.Center).requiredSize(FabRingSize), enter, exit) {
            val progress by animateFloatAsState(sendingProgress)
            CircularProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxSize(),
                color = colors.primary,
                trackColor = colors.primary.copy(alpha = FAB_RING_TRACK_ALPHA),
                strokeWidth = FabRingStroke,
            )
        }
        AnimatedVisibility(waiting && !sending, Modifier.align(Alignment.TopEnd), enter, exit) {
            Box(Modifier.size(FabBadgeSize).background(colors.surface, CircleShape), contentAlignment = Alignment.Center) {
                Symbol("schedule", size = FabBadgeGlyph, tint = colors.onSurfaceVariant)
            }
        }
    }
}
