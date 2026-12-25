package app.fresence.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.card.sky.symbol
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.symbol
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.editor_nothing_to_set
import app.fresence.ui.resources.editor_nothing_to_set_hint
import app.fresence.ui.resources.editor_select_tile
import app.fresence.ui.resources.editor_select_tile_title
import app.fresence.uikit.Symbol
import org.jetbrains.compose.resources.stringResource

private val PickTileShape = RoundedCornerShape(4.dp)
private val PickCardShape = RoundedCornerShape(10.dp)
private val PickTileSize = DpSize(34.dp, 24.dp)

@Composable
internal fun SelectTileHint(modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.border(1.dp, scheme.outline, PickCardShape).background(scheme.surfaceContainerHigh, PickCardShape).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            repeat(2) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(2) { col ->
                        val picked = row == 0 && col == 1
                        Box(
                            Modifier.size(PickTileSize).background(if (picked) scheme.primary else scheme.outlineVariant, PickTileShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (picked) Symbol("touch_app", size = 16.dp, tint = scheme.onPrimary)
                        }
                    }
                }
            }
        }
        Text(stringResource(Res.string.editor_select_tile_title), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            stringResource(Res.string.editor_select_tile),
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun NothingToSet(kind: WidgetKind, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape), contentAlignment = Alignment.Center) {
            Symbol(kind.symbol, size = 24.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column {
            Text(stringResource(Res.string.editor_nothing_to_set), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(Res.string.editor_nothing_to_set_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
