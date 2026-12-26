package app.fresence.ui.model

import app.fresence.card.tile.LiveValues
import app.fresence.model.AccountId
import app.fresence.model.DeviceLabel
import app.fresence.model.DeviceView
import app.fresence.model.PendingWrite
import app.fresence.model.PersonCardView
import fresence.content.v1.Sticker
import kotlin.time.Instant

sealed interface MemberPresence {
    data object Online : MemberPresence
    data object Hidden : MemberPresence
    data class LastSeen(val at: Instant) : MemberPresence
    data object Unknown : MemberPresence
}

// since: when the newest value on the card was last observed; device: where it came from.
data class Staleness(val since: Instant, val device: DeviceLabel?)

sealed interface SealedWhy {
    data class KeyMissing(val online: Boolean, val joining: Boolean = false) : SealedWhy

    data class Hidden(val note: String) : SealedWhy
}

sealed interface RoomCardUi {
    val account: AccountId
    val example: Boolean
}

data class PersonUi(
    override val account: AccountId,
    val me: Boolean,
    val card: PersonCardView,
    val presence: MemberPresence,
    val stale: Staleness?,
    val devices: List<DeviceView> = emptyList(),
    val stickers: List<StickerUi> = emptyList(),
    val canTear: Boolean = false,
    val live: LiveValues = LiveValues(),
    override val example: Boolean = false,
) : RoomCardUi {
    val friendOnline: Boolean get() = !me && presence == MemberPresence.Online
}

// The stack oldest first; pending: sent from this device and not yet on the owner's card; refused: the row of its write
// when that is stuck and does not retry on its own.
data class StickerUi(val sticker: Sticker, val by: String?, val pending: Boolean = false, val at: Instant? = null, val refused: PendingWrite? = null) {
    val notSent: Boolean get() = refused != null
}

data class SealedUi(override val account: AccountId, val name: String?, val why: SealedWhy, override val example: Boolean = false) : RoomCardUi
