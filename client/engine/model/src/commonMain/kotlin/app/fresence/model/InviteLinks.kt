package app.fresence.model

import app.fresence.protocol.decodeUntrusted
import fresence.rooms.v1.InviteLink
import okio.ByteString.Companion.decodeBase64
import okio.IOException

private const val INVITE_LINK_MALFORMED = "invite_link_malformed"
private const val JOIN_PATH = "/join#"

const val MAX_INVITE_USES = 50
const val MAX_INVITE_DAYS = 30
const val INVITE_ID_SIZE = 16
const val INVITE_SECRET_SIZE = 32

fun InviteLink.toText(): String = server.trimEnd('/') + JOIN_PATH + InviteLink.ADAPTER.encodeByteString(this).base64Url().trimEnd('=')

fun parseInviteLink(text: String): InviteLink = inviteLinkOrNull(text) ?: throw ClientError.InvalidCode(INVITE_LINK_MALFORMED)

// The text is a link of any scheme and host, only its fragment counts, or the fragment alone.
fun inviteLinkOrNull(text: String): InviteLink? {
    val bytes = text.trim().substringAfterLast('#').decodeBase64() ?: return null
    val link = try {
        InviteLink.ADAPTER.decodeUntrusted(bytes)
    } catch (e: IOException) {
        return null
    }
    return link.takeIf { it.isWhole() }
}

private fun InviteLink.isWhole(): Boolean = server.isNotEmpty() && group_id.size > 0 && invite_id.size == INVITE_ID_SIZE &&
    secret.size == INVITE_SECRET_SIZE && inviter_account_id.size > 0
