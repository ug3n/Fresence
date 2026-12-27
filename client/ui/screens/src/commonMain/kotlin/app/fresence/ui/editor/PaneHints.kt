package app.fresence.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.fresence.card.sky.symbol
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.symbol
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.editor_nothing_to_set
import app.fresence.ui.resources.editor_nothing_to_set_hint
import app.fresence.uikit.Symbol
import org.jetbrains.compose.resources.stringResource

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
