package app.fresence.ui.rooms

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fresence.model.ClientError
import app.fresence.model.RoomId
import app.fresence.model.inviteLinkOrNull
import app.fresence.ui.model.JoinRowItem
import app.fresence.ui.offer.rememberQrScan
import app.fresence.ui.platform.Platform
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_scan
import app.fresence.ui.resources.home_paste_invite
import app.fresence.ui.resources.join_invalid
import app.fresence.ui.resources.join_link_hint
import app.fresence.ui.resources.room_join
import app.fresence.ui.resources.scan_failed
import app.fresence.uikit.Disclosed
import app.fresence.uikit.FieldShape
import app.fresence.uikit.IconButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.leaveOnDone
import app.fresence.uikit.rememberFocusOnShow
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun EntryLayers(overlay: () -> RoomsOverlayState, busy: Boolean, platform: Platform, actions: HomeActions) {
    val invite by remember(overlay) { derivedStateOf { overlay().invite } }
    val join by remember(overlay) { derivedStateOf { overlay().join } }
    val newRoom by remember(overlay) { derivedStateOf { overlay().newRoom } }
    invite?.let { InviteLinkSheet(it, platform, onDismiss = actions::closeInvite) }
    join?.let { JoinSheet(it, platform, onLeave = { actions.closeJoin() }) }
    newRoom?.let { NewRoomDialog(it.failure, busy, actions::createRoom, actions::closeNewRoom) }
}

const val JOIN_LINK_TAG = "join_link"

@Composable
internal fun LinkEntry(platform: Platform, onLink: (String) -> Unit, modifier: Modifier = Modifier) {
    var text by rememberSaveable { mutableStateOf("") }
    val enter = { typed: String ->
        text = typed
        if (inviteLinkOrNull(typed) != null) onLink(typed)
    }
    val paste = rememberPasteInvite(enter)
    val scan = rememberQrScan(platform) { enter(it) }
    val notAnInvite = text.isNotBlank() && inviteLinkOrNull(text) == null
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TicketMark {
                Crossfade(if (notAnInvite) "link_off" else "link", animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()) { TicketMarkSymbol(it) }
            }
            Spacer(Modifier.width(16.dp))
            Text(stringResource(Res.string.room_join), style = MaterialTheme.typography.headlineSmall)
        }
        TextField(
            text,
            enter,
            Modifier.fillMaxWidth().padding(top = 16.dp).testTag(JOIN_LINK_TAG).focusRequester(rememberFocusOnShow()),
            placeholder = { Text(stringResource(Res.string.join_link_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingIcon = {
                if (platform.qrScanner != null) {
                    val label = stringResource(Res.string.action_scan)
                    Tooltip(label) {
                        IconButton(onClick = scan.start) { Symbol("qr_code_scanner", contentDescription = label) }
                    }
                } else {
                    val label = stringResource(Res.string.home_paste_invite)
                    Tooltip(label) {
                        IconButton(onClick = paste) { Symbol("content_paste", contentDescription = label) }
                    }
                }
            },
            isError = notAnInvite,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            keyboardActions = leaveOnDone(),
            singleLine = true,
            shape = FieldShape,
            colors = ticketFieldColors(),
        )
        val problem = when {
            scan.failed -> Res.string.scan_failed
            notAnInvite -> Res.string.join_invalid
            else -> null
        }
        Disclosed(problem, gap = 8.dp) { why: StringResource ->
            Text(
                stringResource(why),
                Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun ticketFieldColors() = MaterialTheme.colorScheme.run {
    TextFieldDefaults.colors(
        focusedContainerColor = surfaceContainerHighest,
        unfocusedContainerColor = surfaceContainerHighest,
        errorContainerColor = surfaceContainerHighest,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        errorIndicatorColor = Color.Transparent,
        errorTrailingIconColor = onSurfaceVariant,
    )
}

interface InviteActions {
    fun inviteFriend(roomName: String)
    fun inviteTo(room: RoomId)
    fun openLink(text: String)
    fun cancelJoin(row: JoinRowItem)
    fun closeInvite()
    fun closeJoin()
    fun openNewRoom()
    fun createRoom(name: String)
    fun closeNewRoom()
    fun openJoinByLink(copied: String? = null)
}

data class NewRoom(val failure: ClientError? = null)
