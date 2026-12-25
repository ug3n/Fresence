package app.fresence.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import app.fresence.ui.model.ProfileIntent

@Composable
fun ProfileIntentEffect(intent: ProfileIntent?, state: SettingsState, onDone: () -> Unit) {
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(intent) {
        when (intent) {
            ProfileIntent.PHOTO -> state.editAvatar()
            ProfileIntent.RENAME -> state.startRename()
            null -> return@LaunchedEffect
        }
        done()
    }
}
