package app.fresence.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.AppOnlyItem
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsColumn
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_remove
import app.fresence.ui.resources.integrations_connect
import app.fresence.ui.resources.integrations_connect_named
import app.fresence.ui.resources.integrations_key_field
import app.fresence.ui.resources.integrations_key_get
import app.fresence.ui.resources.integrations_key_invalid
import app.fresence.ui.resources.integrations_key_rejected
import app.fresence.ui.resources.integrations_key_save
import app.fresence.ui.resources.integrations_key_saved
import app.fresence.ui.resources.integrations_key_tail
import app.fresence.ui.resources.integrations_remove
import app.fresence.ui.resources.integrations_remove_body
import app.fresence.ui.resources.integrations_remove_title
import app.fresence.ui.resources.settings_failed_removed
import app.fresence.ui.resources.settings_integrations
import app.fresence.ui.viewmodel.roomErrorText
import app.fresence.uikit.CancelButton
import app.fresence.uikit.ConfirmDialog
import app.fresence.uikit.DestructiveButton
import app.fresence.uikit.Disclosed
import app.fresence.uikit.FieldShape
import app.fresence.uikit.FresenceDialog
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.TextButton
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.swapInPlace
import org.jetbrains.compose.resources.stringResource

@Stable
class IntegrationKeysEvents(
    val connect: (String) -> Unit = {},
    val typed: (String) -> Unit = {},
    val cancelEntry: () -> Unit = {},
    val save: () -> Unit = {},
    val askRemove: (String) -> Unit = {},
    val cancelRemove: () -> Unit = {},
    val confirmRemove: () -> Unit = {},
    val leave: () -> Unit = {},
)

private fun IntegrationKeysState.events() = IntegrationKeysEvents(
    ::connect,
    ::typed,
    ::cancelEntry,
    ::save,
    ::askRemove,
    ::cancelRemove,
    ::confirmRemove,
    ::leave,
)

@Composable
fun IntegrationsPage(state: IntegrationKeysState, onBack: () -> Unit, modifier: Modifier = Modifier, locked: Boolean = false) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    IntegrationsContent(ui, remember(state) { state.events() }, onBack, modifier, locked)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IntegrationsContent(ui: IntegrationsUiState, events: IntegrationKeysEvents, onBack: () -> Unit, modifier: Modifier = Modifier, locked: Boolean = false) {
    Scaffold(modifier, topBar = { FresenceTopBar(onBack) { Text(stringResource(Res.string.settings_integrations)) } }) { padding ->
        SettingsColumn(Modifier.padding(padding)) {
            ui.view.providers.forEach { row -> ProviderBlock(row, ui, events, locked) }
        }
    }
    ui.entry?.let { KeyDialog(it, events) }
    ui.removing?.let { provider -> ui.view.providers.firstOrNull { it.provider == provider }?.let { RemoveKeyDialog(it, events) } }
    LeaveEffect(events.leave)
}

@Composable
private fun ProviderBlock(row: ProviderRow, ui: IntegrationsUiState, events: IntegrationKeysEvents, locked: Boolean) {
    val provider = integrationProvider(row.provider) ?: return
    val tail = row.tail
    val failure = ui.failed[row.provider]
    SettingsGroup {
        AnimatedContent(
            tail,
            transitionSpec = { swapInPlace() },
            contentAlignment = Alignment.TopCenter,
            label = "integration_key_row",
            contentKey = { it == null },
        ) { shownTail ->
            if (shownTail == null && locked) {
                AppOnlyItem(GroupPosition.SINGLE, provider.icon, provider.name)
            } else if (shownTail == null) {
                SettingsItem(
                    GroupPosition.SINGLE,
                    provider.icon,
                    IconTone.SECONDARY,
                    provider.name,
                    stringResource(provider.hint),
                    onClick = { events.connect(row.provider) },
                    trailing = {
                        Text(
                            stringResource(Res.string.integrations_connect),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    },
                )
            } else {
                SettingsItem(
                    GroupPosition.SINGLE,
                    provider.icon,
                    IconTone.PRIMARY,
                    provider.name,
                    failure.reasonOr(
                        if (shownTail.isEmpty()) {
                            stringResource(
                                Res.string.integrations_key_saved,
                            )
                        } else {
                            stringResource(Res.string.integrations_key_tail, shownTail)
                        },
                        Res.string.settings_failed_removed,
                    ),
                    failed = failure != null,
                    retry = failure?.retry,
                )
            }
        }
    }
    Disclosed(row.takeIf { tail != null }) { RemoveKeyButton(it, events) }
}

@Composable
private fun RemoveKeyButton(row: ProviderRow, events: IntegrationKeysEvents) {
    DestructiveButton(
        icon = "delete",
        label = stringResource(Res.string.integrations_remove),
        onClick = { events.askRemove(row.provider) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    )
}

@Composable
private fun RemoveKeyDialog(row: ProviderRow, events: IntegrationKeysEvents) {
    ConfirmDialog(
        title = stringResource(Res.string.integrations_remove_title, providerName(row.provider)),
        body = stringResource(Res.string.integrations_remove_body),
        confirm = stringResource(Res.string.action_remove),
        onConfirm = events.confirmRemove,
        onDismiss = events.cancelRemove,
    )
}

@Composable
private fun KeyDialog(entry: KeyEntry, events: IntegrationKeysEvents) {
    val provider = integrationProvider(entry.provider) ?: return
    val uri = LocalUriHandler.current
    FresenceDialog(
        onDismissRequest = events.cancelEntry,
        title = { Text(stringResource(Res.string.integrations_connect_named, provider.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = entry.text,
                    onValueChange = events.typed,
                    label = { Text(stringResource(Res.string.integrations_key_field)) },
                    isError = entry.problem != null || entry.failure != null,
                    supportingText = (entry.problem?.let { problemText(it) } ?: entry.failure?.let { roomErrorText(it) })?.let { { Text(it) } },
                    enabled = !entry.checking,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { events.save() }),
                    shape = FieldShape,
                    modifier = Modifier.focusRequester(rememberFocusOnShow()),
                )
                TextButton(onClick = { uri.openUri(provider.keyUrl) }, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(Res.string.integrations_key_get))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = events.save, enabled = !entry.checking && entry.text.isNotEmpty(), shapes = ButtonDefaults.shapes()) {
                AnimatedContent(entry.checking, transitionSpec = { swapInPlace() }, contentAlignment = Alignment.Center) { checking ->
                    if (checking) {
                        LoadingIndicator(Modifier.size(24.dp), color = LocalContentColor.current)
                    } else {
                        Text(stringResource(Res.string.integrations_key_save))
                    }
                }
            }
        },
        dismissButton = { CancelButton(events.cancelEntry, enabled = !entry.checking) },
    )
}

@Composable
private fun problemText(problem: KeyProblem): String = stringResource(
    when (problem) {
        KeyProblem.Rejected -> Res.string.integrations_key_rejected
        KeyProblem.Invalid -> Res.string.integrations_key_invalid
    },
)
