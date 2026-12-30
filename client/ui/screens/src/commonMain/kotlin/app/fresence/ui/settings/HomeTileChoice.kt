package app.fresence.ui.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.builtin.rememberBatteryStill
import app.fresence.card.scene.SceneStill
import app.fresence.card.scene.sceneOf
import app.fresence.card.scene.sceneSpan
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.member_me
import app.fresence.ui.resources.member_unnamed
import org.jetbrains.compose.resources.stringResource

private val ThumbHeight = 88.dp
private val ThumbMaxWidth = 192.dp
private val ThumbCorner = 16.dp
private val RingGap = 4.dp

@Composable
fun HomeTileChoice(tile: HomeTile, chosen: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val accent = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val ring = RoundedCornerShape(ThumbCorner + RingGap)
    Column(
        modifier.clip(ring).selectable(chosen, role = Role.RadioButton, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.then(if (chosen) Modifier.border(2.dp, accent, ring) else Modifier).padding(RingGap)) {
            Box(Modifier.height(ThumbHeight), contentAlignment = Alignment.Center) {
                HomeTileStill(tile, Modifier.widthIn(max = ThumbMaxWidth), ThumbCorner)
            }
        }
        Text(
            ownerLabel(tile),
            Modifier.widthIn(max = ThumbHeight),
            style = MaterialTheme.typography.labelMedium,
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ownerLabel(tile: HomeTile): String =
    if (tile.me) stringResource(Res.string.member_me) else tile.ownerName.ifBlank { stringResource(Res.string.member_unnamed) }

@Composable
internal fun HomeTileStill(tile: HomeTile, modifier: Modifier = Modifier, corner: Dp = ThumbCorner) {
    val scene = when (val drawing = tile.drawing) {
        is HomeTileDrawing.Drawn -> remember(drawing) { sceneOf(drawing.scene) }
        is HomeTileDrawing.Builtin -> rememberBatteryStill(drawing.view)
    } ?: return
    SceneStill(scene, modifier.aspectRatio(sceneSpan(tile.size.cols) / sceneSpan(tile.size.rows)).clip(RoundedCornerShape(corner)))
}
