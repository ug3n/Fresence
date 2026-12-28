package app.fresence.ui.connection

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.ClientError
import app.fresence.model.PendingState
import app.fresence.ui.BAR_ICON_ALPHA
import app.fresence.ui.BarGlyph
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.connection_open
import app.fresence.uikit.IconButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.fill
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource

private val IconDisc = 32.dp
private val ProgressRing = 24.dp
private const val TRACK_ALPHA = 0.18f
internal const val CONNECTION_ICON_TAG = "connection_icon"

internal enum class ConnectionGlyph { CONNECTING, NO_NETWORK, SERVER_DOWN, FAILED, SENDING, WAITING, WARNING }

internal fun ConnectionUi.glyph(): ConnectionGlyph? = when {
    failed || account != null || problem != null && problem.error != ClientError.Offline -> ConnectionGlyph.FAILED
    trouble == Trouble.NO_NETWORK -> ConnectionGlyph.NO_NETWORK
    trouble == Trouble.SERVER_DOWN -> ConnectionGlyph.SERVER_DOWN
    problem != null || trouble == Trouble.UNREACHED -> ConnectionGlyph.NO_NETWORK
    trouble == Trouble.CONNECTING -> ConnectionGlyph.CONNECTING
    busy && rows.any { it.write.state is PendingState.Sending } -> ConnectionGlyph.SENDING
    busy -> ConnectionGlyph.WAITING
    warnings.isNotEmpty() -> ConnectionGlyph.WARNING
    else -> null
}

private fun ConnectionUi.sendingProgress(): Float? =
    rows.mapNotNull { (it.write.state as? PendingState.Sending)?.progress?.takeIf { progress -> progress > 0f } }
        .takeIf { it.isNotEmpty() }?.average()?.toFloat()

@Composable
internal fun ConnectionIcon(host: ConnectionPanelHost) {
    val ui by host.state.ui.collectAsStateWithLifecycle()
    ConnectionIconContent(ui, host.open, onToggle = { host.open = !host.open }, Modifier.onGloballyPositioned { host.iconPlaced(HostPanel.CONNECTION, it) })
}

@Composable
internal fun ConnectionIconContent(ui: ConnectionUi, open: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val current = ui.glyph()
    var shown by remember { mutableStateOf(current) }
    if (current != null) shown = current
    AnimatedVisibility(
        current != null,
        enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()) + expandHorizontally(Motion.page(IntSize.VisibilityThreshold)),
        exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) + shrinkHorizontally(Motion.page(IntSize.VisibilityThreshold)),
    ) {
        val description = stringResource(Res.string.connection_open)
        val colors = MaterialTheme.colorScheme
        Tooltip(description) {
            IconButton(
                onClick = onToggle,
                modifier = modifier.size(48.dp).testTag(CONNECTION_ICON_TAG),
                shapes = IconButtonDefaults.shapes(),
            ) {
                val problem = ui.problem != null || ui.account != null
                val disc by animateColorAsState(
                    when {
                        problem -> colors.errorContainer
                        open -> colors.secondaryContainer
                        else -> Color.Transparent
                    },
                    MaterialTheme.motionScheme.defaultEffectsSpec(),
                )
                Box(Modifier.size(IconDisc).fill({ disc }, CircleShape), contentAlignment = Alignment.Center) {
                    Crossfade(shown, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()) { glyph ->
                        Box(contentAlignment = Alignment.Center) { GlyphContent(glyph, ui.sendingProgress(), description, problem) }
                    }
                }
            }
        }
    }
}

@Composable
private fun GlyphContent(glyph: ConnectionGlyph?, progress: Float?, description: String, problem: Boolean) {
    val colors = MaterialTheme.colorScheme
    val tint = when {
        problem -> colors.onErrorContainer
        glyph == ConnectionGlyph.FAILED || glyph == ConnectionGlyph.WARNING -> colors.error
        else -> colors.outline.copy(alpha = BAR_ICON_ALPHA)
    }
    when (glyph) {
        null -> Unit
        ConnectionGlyph.CONNECTING -> CircularProgressIndicator(Modifier.size(BarGlyph), color = tint, strokeWidth = 2.dp, trackColor = Color.Transparent)
        else -> {
            val name = when (glyph) {
                ConnectionGlyph.NO_NETWORK -> "wifi_off"
                ConnectionGlyph.SERVER_DOWN -> "cloud_off"
                ConnectionGlyph.FAILED -> "error"
                ConnectionGlyph.WARNING -> "gpp_maybe"
                else -> "cloud_upload"
            }
            Symbol(name, size = BarGlyph, tint = tint, contentDescription = description)
            if (glyph == ConnectionGlyph.SENDING && progress != null) {
                CircularProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.size(ProgressRing),
                    color = colors.primary,
                    trackColor = colors.primary.copy(alpha = TRACK_ALPHA),
                    strokeWidth = 2.dp,
                )
            }
        }
    }
}
