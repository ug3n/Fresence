package app.fresence.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.integrations_connect_named
import app.fresence.ui.resources.integrations_key_field
import app.fresence.ui.resources.integrations_key_invalid
import app.fresence.ui.resources.integrations_key_paste
import app.fresence.ui.resources.integrations_key_save
import app.fresence.ui.resources.integrations_open
import app.fresence.ui.viewmodel.roomErrorText
import app.fresence.uikit.Button
import app.fresence.uikit.FieldShape
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.IconButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.rememberPaste
import app.fresence.uikit.swapInPlace
import org.jetbrains.compose.resources.stringResource

/** Keeps the last entry drawn while the sheet slides away. */
@Composable
internal fun KeySheetHost(entry: KeyEntry?, events: IntegrationKeysEvents, dialog: Boolean) {
    var shown by remember { mutableStateOf<KeyEntry?>(null) }
    if (entry != null) shown = entry
    val drawn = shown ?: return
    val provider = integrationProvider(drawn.provider) ?: return
    FresenceSheet(
        onDismiss = {
            events.cancelEntry()
            shown = null
        },
        dismissible = !drawn.checking,
        padding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp),
        withKeyboard = true,
        closing = entry == null,
        dialog = dialog,
    ) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) {
            Text(stringResource(Res.string.integrations_connect_named, provider.name), style = MaterialTheme.typography.headlineSmall)
            KeySteps(provider)
        }
        KeyField(provider, drawn, events)
        KeyAction(provider, drawn, events)
    }
}

@Composable
private fun KeySteps(provider: IntegrationProvider) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        provider.steps.forEachIndexed { index, step ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                        Text("${index + 1}", style = MaterialTheme.typography.titleSmall)
                    }
                }
                Text(stringResource(step), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun KeyField(provider: IntegrationProvider, entry: KeyEntry, events: IntegrationKeysEvents) {
    val paste = rememberPaste(events.pasted)
    val rejected = stringResource(provider.rejected)
    val invalid = stringResource(Res.string.integrations_key_invalid)
    val problem = when (entry.problem) {
        KeyProblem.Rejected -> rejected
        KeyProblem.Invalid -> invalid
        null -> entry.failure?.let { roomErrorText(it) }
    }
    OutlinedTextField(
        value = entry.text,
        onValueChange = events.typed,
        label = { Text(stringResource(Res.string.integrations_key_field)) },
        isError = problem != null,
        supportingText = problem?.let { { Text(it) } },
        enabled = !entry.checking,
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { events.save() }),
        trailingIcon = {
            AnimatedContent(entry.checking, transitionSpec = { swapInPlace() }, contentAlignment = Alignment.Center) { checking ->
                if (checking) {
                    LoadingIndicator(Modifier.size(24.dp))
                } else {
                    val label = stringResource(Res.string.integrations_key_paste)
                    Tooltip(label) {
                        IconButton(onClick = paste, shapes = IconButtonDefaults.shapes()) {
                            Symbol("content_paste", contentDescription = label)
                        }
                    }
                }
            }
        },
        shape = FieldShape,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Opens the provider's site until there is a key to save by hand, typed or left after a failed check. */
@Composable
private fun KeyAction(provider: IntegrationProvider, entry: KeyEntry, events: IntegrationKeysEvents) {
    val uri = LocalUriHandler.current
    val saves = entry.text.isNotEmpty() && entry.problem == null
    Button(
        onClick = { if (saves) events.save() else uri.openUri(provider.keyUrl) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        enabled = !entry.checking,
    ) {
        AnimatedContent(saves, transitionSpec = { swapInPlace() }, contentAlignment = Alignment.Center) { save ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!save) Symbol("open_in_new", Modifier.padding(end = 8.dp), size = 20.dp)
                Text(
                    if (save) stringResource(Res.string.integrations_key_save) else stringResource(Res.string.integrations_open, provider.name),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}
