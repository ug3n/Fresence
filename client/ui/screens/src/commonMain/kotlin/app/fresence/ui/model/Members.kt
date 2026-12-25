package app.fresence.ui.model

import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.RoomId
import app.fresence.model.resolveCard
import kotlin.time.Instant

internal class Names(private val model: AppModel, private val room: RoomId) {
    operator fun get(account: AccountId): String? =
        (model.cards[room]?.get(account) ?: model.cards.values.firstNotNullOfOrNull { it[account] })?.card?.name?.ifBlank { null } ?: invited(account)

    private fun invited(account: AccountId): String? =
        model.rooms.firstOrNull { it.id == room }?.inviter?.takeIf { it.account == account }?.name?.value?.ifBlank { null }
}

internal fun presenceOf(model: AppModel, room: RoomId, account: AccountId, now: Instant): MemberPresence {
    val card = model.cards[room]?.get(account)?.card
    if (card != null && resolveCard(card, emptySet(), emptyMap(), now).sealed != null) return MemberPresence.Hidden
    val person = model.people[account] ?: return MemberPresence.Unknown
    val seen = person.lastSeen
    return when {
        person.online == true -> MemberPresence.Online
        seen != null -> MemberPresence.LastSeen(seen)
        else -> MemberPresence.Unknown
    }
}
