package app.fresence.ui.room

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color

@Composable
@Suppress("ktlint:compose:modifier-naming")
internal fun ScrimOverlay(
    mounted: Boolean,
    scrimAlpha: () -> Float,
    onDismiss: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    if (mounted) {
        val taps = remember { MutableInteractionSource() }
        Box(
            modifier
                .fillMaxSize()
                .drawBehind { drawRect(Color.Black, alpha = scrimAlpha()) }
                .then(if (onDismiss != null) Modifier.clickable(interactionSource = taps, indication = null, onClick = onDismiss) else Modifier),
            content = content,
        )
    }
}
