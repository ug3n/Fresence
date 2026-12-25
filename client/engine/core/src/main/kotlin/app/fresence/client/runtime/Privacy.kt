package app.fresence.client.runtime

import app.fresence.model.AccountContent
import app.fresence.model.RoomId
import app.fresence.model.heldRooms
import app.fresence.model.incognitoInEffect
import okio.ByteString.Companion.decodeHex
import kotlin.time.Instant

internal data class Privacy(val incognito: Boolean = false, val hiddenRooms: Set<RoomId> = emptySet())

internal fun privacyOf(content: AccountContent, now: Instant): Privacy =
    Privacy(incognitoInEffect(content, now) != null, heldRooms(content, now).map { RoomId(it.decodeHex()) }.toSet())
