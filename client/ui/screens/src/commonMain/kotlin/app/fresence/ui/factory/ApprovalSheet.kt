package app.fresence.ui.factory

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_allow
import app.fresence.ui.resources.factory_allow_line
import app.fresence.ui.resources.factory_cancel
import app.fresence.ui.resources.factory_command_agent
import app.fresence.ui.resources.factory_command_meaning
import app.fresence.ui.resources.factory_command_title
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.theme.MonoFamily
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ApprovalSheet(line: String, onAllow: () -> Unit, onDismiss: () -> Unit, forAgent: Boolean = false) {
    FresenceSheet(onDismiss, padding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 16.dp)) {
        Text(stringResource(Res.string.factory_command_title), style = MaterialTheme.typography.headlineSmall)
        Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.large, MaterialTheme.colorScheme.surfaceContainerHighest) {
            Text(line, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, fontFamily = MonoFamily)
        }
        Text(
            stringResource(Res.string.factory_command_meaning),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (forAgent) {
            Text(
                stringResource(Res.string.factory_command_agent),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val allow = if (forAgent) Res.string.factory_allow_line else Res.string.factory_allow
        Button(onAllow, Modifier.fillMaxWidth()) { Text(stringResource(allow)) }
        TextButton(onDismiss, Modifier.fillMaxWidth()) { Text(stringResource(Res.string.factory_cancel)) }
    }
}
