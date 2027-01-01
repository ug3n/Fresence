package app.fresence.ui.factory

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileWishView
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.tile_made_again_asked
import app.fresence.ui.resources.tile_make_again
import app.fresence.ui.resources.tile_old_hint
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource

internal const val OLD_TILE_TAG = "old_tile"

private val RowHeight = 64.dp
private val ListCorner = RoundedCornerShape(16.dp)

internal fun CustomTile.isAsked(run: TileRun?, starting: Boolean, canStart: Boolean) = when (wish) {
    null, is TileWishView.Failed -> false
    is TileWishView.Waiting -> !canStart || starting || (run as? TileRun.Drawing)?.tile == id
    is TileWishView.Working, is TileWishView.Improving, is TileWishView.Planned, is TileWishView.Asked -> (run as? TileRun.Failed)?.tile != id
}

@Composable
internal fun OldTiles(tiles: List<CustomTile>, isAsked: (CustomTile) -> Boolean, onAgain: (CustomTile) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().clip(ListCorner).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(Res.string.tile_old_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        tiles.forEach { tile -> key(tile.id) { OldTileRow(tile, isAsked(tile), { onAgain(tile) }) } }
    }
}

@Composable
private fun OldTileRow(tile: CustomTile, isAsked: Boolean, onAgain: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = RowHeight).testTag("$OLD_TILE_TAG:${tile.id}"),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(tile.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (tile.request.isNotEmpty()) {
                Text(
                    tile.request,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        AnimatedContent(
            isAsked,
            transitionSpec = { fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut) },
            contentAlignment = Alignment.CenterEnd,
            label = "make-again",
        ) { asked ->
            if (asked) {
                Text(
                    stringResource(Res.string.tile_made_again_asked),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                FilledTonalButton(onAgain) { Text(stringResource(Res.string.tile_make_again)) }
            }
        }
    }
}
