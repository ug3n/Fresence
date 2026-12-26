package app.fresence.ui.rooms

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import app.fresence.ui.platform.Platform

@Composable
internal fun EntryLayers(overlay: () -> RoomsOverlayState, busy: Boolean, platform: Platform, actions: HomeActions) {
    val invite by remember(overlay) { derivedStateOf { overlay().invite } }
    val join by remember(overlay) { derivedStateOf { overlay().join } }
    val newRoom by remember(overlay) { derivedStateOf { overlay().newRoom } }
    invite?.let { InviteLinkSheet(it, platform, onDismiss = actions::closeInvite) }
    join?.let { JoinSheet(it, platform, onLeave = { actions.closeJoin() }) }
    newRoom?.let { NewRoomDialog(it.failure, busy, actions::createRoom, actions::closeNewRoom) }
}
