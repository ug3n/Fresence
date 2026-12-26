package app.fresence.ui.rooms

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalClipboard
import app.fresence.model.inviteLinkOrNull
import app.fresence.ui.platform.Platform
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.join_invalid
import app.fresence.ui.resources.room_join
import app.fresence.uikit.CancelButton
import app.fresence.uikit.FresenceDialog
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeKind
import app.fresence.uikit.rememberFocusOnShow
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun EntryLayers(overlay: () -> RoomsOverlayState, busy: Boolean, platform: Platform, actions: HomeActions, onLink: (String) -> Unit) {
    val invite by remember(overlay) { derivedStateOf { overlay().invite } }
    val join by remember(overlay) { derivedStateOf { overlay().join } }
    val newRoom by remember(overlay) { derivedStateOf { overlay().newRoom } }
    val joinByLink by remember(overlay) { derivedStateOf { overlay().joinByLink } }
    invite?.let { InviteLinkSheet(it, platform, onDismiss = actions::closeInvite) }
    join?.let { JoinSheet(it, platform, onLeave = { actions.closeJoin() }) }
    newRoom?.let { NewRoomDialog(it.failure, busy, actions::createRoom, actions::closeNewRoom) }
    if (joinByLink) JoinByLinkDialog(platform, onLink, actions::closeJoinByLink)
}

@Composable
private fun JoinByLinkDialog(platform: Platform, onLink: (String) -> Unit, onDismiss: () -> Unit) {
    val runner = LocalRunner.current
    val notAnInvite = stringResource(Res.string.join_invalid)
    val entered = { text: String ->
        if (inviteLinkOrNull(text) == null) {
            runner.tell(notAnInvite, NoticeKind.ERROR)
        } else {
            onDismiss()
            onLink(text)
        }
    }
    val clipboard = LocalClipboard.current
    FresenceDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.room_join)) },
        text = {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                InviteLinkEntry(platform, onLink = entered, modifier = Modifier.fillMaxWidth().focusRequester(rememberFocusOnShow()))
            }
        },
        confirmButton = { CancelButton(onDismiss) },
    )
}
