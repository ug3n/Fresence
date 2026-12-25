package app.fresence.ui.rooms

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.card.tile.PostRingEntry
import app.fresence.card.tile.kind
import app.fresence.model.DeviceLabel
import app.fresence.model.SealedView
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.ui.avatar.Avatar
import app.fresence.ui.avatar.rememberAvatarImage
import app.fresence.ui.model.MemberPresence
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.Presence
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.incognito_active_until
import app.fresence.ui.resources.roomcards_device_computer
import app.fresence.ui.resources.roomcards_device_other
import app.fresence.ui.resources.roomcards_device_phone
import app.fresence.ui.resources.roomcards_stale_line
import app.fresence.ui.resources.roompage_hidden
import app.fresence.ui.resources.roompage_online
import app.fresence.ui.resources.status_seen
import app.fresence.uikit.time.agoText
import app.fresence.uikit.time.clockText
import fresence.content.v1.DeviceKind
import org.jetbrains.compose.resources.stringResource

internal fun MemberPresence.toPresence(): Presence = when (this) {
    MemberPresence.Online -> Presence.Online
    MemberPresence.Hidden -> Presence.Incognito(null, null)
    is MemberPresence.LastSeen -> Presence.Offline(at)
    MemberPresence.Unknown -> Presence.Unknown
}

@Composable
private fun deviceWord(label: DeviceLabel?): String = label?.name?.value ?: stringResource(
    when (label?.kind) {
        DeviceKind.DEVICE_KIND_PHONE -> Res.string.roomcards_device_phone
        DeviceKind.DEVICE_KIND_DESKTOP -> Res.string.roomcards_device_computer
        else -> Res.string.roomcards_device_other
    },
)

@Composable
private fun presenceWord(presence: MemberPresence): String? = when (presence) {
    MemberPresence.Online -> stringResource(Res.string.roompage_online)
    MemberPresence.Hidden -> stringResource(Res.string.roompage_hidden)
    is MemberPresence.LastSeen -> stringResource(Res.string.status_seen, agoText(presence.at))
    MemberPresence.Unknown -> null
}

@Composable
fun rememberOwnerEntry(card: PersonUi, avatar: ImageBitmap? = rememberAvatarImage(card.card.avatar?.bytes?.toByteArray())): PostRingEntry {
    val latestCard by rememberUpdatedState(card)
    val latestPresence by rememberUpdatedState(headerLine(card))
    val latestAvatar by rememberUpdatedState(avatar)
    return remember(card.account) {
        PostRingEntry({ latestCard.card.name.value }, { latestPresence }) { size ->
            Avatar(latestCard.card.name.value, latestCard.presence.toPresence(), size, dnd = latestCard.card.dnd, image = latestAvatar)
        }
    }
}

@Composable
internal fun hiddenLine(sealed: SealedView): String? {
    val until = sealed.until?.let { stringResource(Res.string.incognito_active_until, clockText(it)) }
    return listOfNotNull(until, sealed.note.ifBlank { null }).joinToString(" · ").ifEmpty { null }
}

@Composable
internal fun headerLine(card: PersonUi): String? {
    card.card.sealed?.let { sealed -> return sealed.note.ifBlank { null } ?: presenceWord(card.presence) }
    val stale = card.stale
    if (stale != null && card.presence !is MemberPresence.LastSeen) {
        val head = presenceWord(card.presence) ?: return null
        return stringResource(Res.string.roomcards_stale_line, head, deviceWord(stale.device), agoText(stale.since))
    }
    return presenceWord(card.presence)
}

@Composable
internal fun computerLine(card: PersonUi, computer: WidgetView): String {
    val name = deviceWord(computer.device)
    val state = computer.state as? WidgetState.Shown
    val head = presenceWord(card.presence)
    val since = state?.lastSeen
    return if (head != null && state?.offline == true && since != null) stringResource(Res.string.roomcards_stale_line, head, name, agoText(since)) else name
}
