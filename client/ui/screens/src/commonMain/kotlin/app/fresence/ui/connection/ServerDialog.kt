package app.fresence.ui.connection

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.BarAction
import app.fresence.ui.BusyLabel
import app.fresence.ui.offer.IconLabel
import app.fresence.ui.platform.AppOnly
import app.fresence.ui.platform.Platform
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.demo_app_only
import app.fresence.ui.resources.server_address
import app.fresence.ui.resources.server_open
import app.fresence.ui.resources.server_problem_address
import app.fresence.ui.resources.server_problem_failed
import app.fresence.ui.resources.server_problem_in_use
import app.fresence.ui.resources.server_problem_insecure
import app.fresence.ui.resources.server_problem_moving
import app.fresence.ui.resources.server_problem_unreachable
import app.fresence.ui.resources.server_title
import app.fresence.ui.resources.server_use
import app.fresence.uikit.CancelButton
import app.fresence.uikit.FieldShape
import app.fresence.uikit.FresenceDialog
import app.fresence.uikit.Symbol
import app.fresence.uikit.rememberFocusOnShow
import org.jetbrains.compose.resources.stringResource

private const val EXAMPLE_ADDRESS = "fresence.example.com"

@Composable
internal fun ServerAction(onClick: (() -> Unit)?) {
    val open = onClick ?: return
    BarAction("dns", stringResource(Res.string.server_open), open)
}

@Composable
internal fun ServerDialog(state: ServerState, platform: Platform, onDismiss: () -> Unit) {
    val ui by state.ui.collectAsStateWithLifecycle()
    val dismiss by rememberUpdatedState(onDismiss)
    val locked = AppOnly.SERVER in platform.appOnly
    LaunchedEffect(ui.done) { if (ui.done) dismiss() }
    FresenceDialog(
        onDismissRequest = { if (ui.dismissible) dismiss() },
        title = { Text(stringResource(Res.string.server_title)) },
        text = { AddressField(ui, state::type, state::use, locked, rememberFocusOnShow()) },
        confirmButton = {
            TextButton(onClick = state::use, enabled = ui.canUse && !locked, shapes = ButtonDefaults.shapes()) {
                if (locked) IconLabel("lock", stringResource(Res.string.demo_app_only)) else BusyLabel(ui.busy, stringResource(Res.string.server_use))
            }
        },
        dismissButton = { CancelButton(onDismiss, enabled = ui.dismissible) },
    )
}

@Composable
private fun AddressField(ui: ServerUi, onType: (String) -> Unit, onUse: () -> Unit, locked: Boolean, focus: FocusRequester) {
    var field by remember { mutableStateOf(TextFieldValue(ui.input, TextRange(0, ui.input.length))) }
    val problem = ui.problem
    OutlinedTextField(
        field,
        onValueChange = {
            val typed = it.text != field.text
            field = it
            if (typed) onType(it.text)
        },
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
        enabled = !locked,
        readOnly = ui.busy,
        label = { Text(stringResource(Res.string.server_address)) },
        placeholder = { Text(EXAMPLE_ADDRESS, maxLines = 1) },
        leadingIcon = { Symbol("dns", size = 24.dp) },
        trailingIcon = problem?.let { { Symbol("error", size = 24.dp, tint = MaterialTheme.colorScheme.error) } },
        isError = problem != null,
        supportingText = problem?.let { { Text(stringResource(problemText(it))) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { onUse() }),
        shape = FieldShape,
    )
}

private fun problemText(problem: ServerProblem) = when (problem) {
    ServerProblem.Unreachable -> Res.string.server_problem_unreachable
    ServerProblem.Address -> Res.string.server_problem_address
    ServerProblem.Insecure -> Res.string.server_problem_insecure
    ServerProblem.InUse -> Res.string.server_problem_in_use
    ServerProblem.Moving -> Res.string.server_problem_moving
    ServerProblem.Failed -> Res.string.server_problem_failed
}
