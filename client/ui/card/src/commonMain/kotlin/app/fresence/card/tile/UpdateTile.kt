@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.card.resources.Res
import app.fresence.card.resources.tile_unrecognized
import app.fresence.uikit.Symbol
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.stringResource

class AgentUpdate(val running: Boolean, val start: () -> Unit)

val LocalAppUpdate = staticCompositionLocalOf<AgentUpdate?> { null }

const val UNRECOGNIZED_SYMBOL = "system_update"

private val FormBadgeSize = 20.dp
private val FormBadgeSymbol = 13.dp
private val FormBadgeTouchMargin = 6.dp
private val FormBadgeGap = 4.dp
private val FormBadgeReserve = FormBadgeSize + FormBadgeGap

internal fun cornerReserve(widget: Widget, width: Dp): Dp = if (widget.hasNewerForm && width >= NarrowTileWidth) FormBadgeReserve else 0.dp

@Composable
internal fun BoxWithConstraintsScope.NewerFormBadge() {
    val update = LocalAppUpdate.current
    val spot = contentBadgeSpot(maxWidth, maxHeight, LocalTileShape.current, DpSize(FormBadgeSize, FormBadgeSize))
    val colors = MaterialTheme.colorScheme
    val touch = minOf(spot.inset, FormBadgeTouchMargin)
    Box(
        Modifier
            .align(spot.corner.alignment)
            .padding(spot.inset - touch)
            .clip(CircleShape)
            .then(if (update != null) Modifier.clickable(enabled = !update.running, onClick = update.start) else Modifier)
            .padding(touch)
            .size(FormBadgeSize)
            .background(colors.primary, CircleShape),
        Alignment.Center,
    ) {
        Symbol(UNRECOGNIZED_SYMBOL, size = FormBadgeSymbol, tint = colors.onPrimary, contentDescription = stringResource(Res.string.tile_unrecognized))
    }
}
