package app.fresence.ui.rooms

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.fresence.model.ClientError
import app.fresence.ui.BusyLabel
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.room_new
import app.fresence.ui.resources.room_new_confirm
import app.fresence.ui.resources.room_rename
import app.fresence.ui.viewmodel.roomErrorText
import app.fresence.uikit.CancelButton
import app.fresence.uikit.FieldShape
import app.fresence.uikit.FresenceDialog
import app.fresence.uikit.rememberFocusOnShow
import org.jetbrains.compose.resources.stringResource

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
internal fun NewRoomDialog(failure: ClientError?, busy: Boolean, onCreate: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    val create = { onCreate(name) }
    FresenceDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(Res.string.room_new)) },
        text = {
            OutlinedTextField(
                name,
                onValueChange = { name = it.replace('\n', ' ').take(ROOM_NAME_LIMIT) },
                modifier = Modifier.fillMaxWidth().focusRequester(rememberFocusOnShow()).testTag("new_room_name"),
                readOnly = busy,
                label = { Text(stringResource(Res.string.room_rename)) },
                isError = failure != null,
                supportingText = failure?.let { { Text(roomErrorText(it)) } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { create() }),
                shape = FieldShape,
            )
        },
        confirmButton = {
            val ready = !busy && name.isNotBlank()
            TextButton(onClick = create, modifier = Modifier.testTag("new_room_create"), enabled = ready, shapes = ButtonDefaults.shapes()) {
                BusyLabel(busy, stringResource(Res.string.room_new_confirm))
            }
        },
        dismissButton = { CancelButton(onDismiss, enabled = !busy) },
    )
}
