package app.fresence.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.fresence.uikit.BackHandler
import app.fresence.uikit.GestureHandlers
import app.fresence.uikit.gestureOwner
import app.fresence.uikit.theme.Motion
import kotlin.math.roundToInt

private val PanelGap = 4.dp
private val PanelMargin = 16.dp
internal val BarPanelInset = 8.dp
private const val PANEL_FROM_SCALE = 0.9f
private const val SCRIM_ALPHA = 0.32f

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
internal fun BarScrim(open: Boolean, onTap: (Offset) -> Unit) {
    val tap by rememberUpdatedState(onTap)
    val scrim = MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA)
    var placed by remember { mutableStateOf<LayoutCoordinates?>(null) }
    AnimatedVisibility(
        open,
        enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
        exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
    ) {
        Box(
            Modifier.fillMaxSize().onPlaced { placed = it }.background(scrim)
                .gestureOwner(Unit, GestureHandlers(onTap = { touch -> placed?.takeIf { it.isAttached }?.let { tap(it.localToWindow(touch.position)) } })),
        )
    }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
internal fun BarPanel(open: Boolean, anchor: () -> LayoutCoordinates?, onClose: () -> Unit, pane: String, tag: String, content: @Composable () -> Unit) {
    val close by rememberUpdatedState(onClose)
    BackHandler(open) { close() }
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val fast = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    Box(Modifier.fillMaxSize()) {
        val margin = with(LocalDensity.current) { PanelMargin.roundToPx() }
        val gap = with(LocalDensity.current) { PanelGap.roundToPx() }
        val cap = with(LocalDensity.current) { RoomPanelWidth.roundToPx() }
        AnimatedVisibility(
            open,
            Modifier.layout { measurable, constraints ->
                val anchor = anchor()?.takeIf { it.isAttached }
                val width = minOf(anchor?.size?.width ?: constraints.maxWidth, cap)
                val below = (anchor?.size?.height ?: 0) + gap
                val placeable = measurable.measure(
                    constraints.copy(minWidth = width, maxWidth = width, minHeight = 0, maxHeight = (constraints.maxHeight - below - margin).coerceAtLeast(0)),
                )
                layout(placeable.width, placeable.height) {
                    val at = anchor?.let { coordinates?.localPositionOf(it, Offset.Zero) } ?: Offset.Zero
                    val right = at.x.roundToInt() + (anchor?.size?.width ?: placeable.width)
                    placeable.place(IntOffset(right - placeable.width, at.y.roundToInt() + below))
                }
            },
            enter = fadeIn(effects) + scaleIn(Motion.page(Motion.RestFraction), PANEL_FROM_SCALE, TransformOrigin(1f, 0f)),
            exit = fadeOut(fast) + scaleOut(Motion.page(Motion.RestFraction), PANEL_FROM_SCALE, TransformOrigin(1f, 0f)),
        ) {
            Surface(
                Modifier.padding(horizontal = BarPanelInset).semantics { paneTitle = pane }.testTag(tag),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 6.dp,
            ) { content() }
        }
    }
}
