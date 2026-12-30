package app.fresence.ui.model

import app.fresence.card.tile.LiveValues
import app.fresence.model.AppModel
import app.fresence.model.incognitoInEffect
import app.fresence.model.resolveCard
import fresence.content.v1.Card
import kotlin.time.Instant

/** The user's main card with its values on show, without photos, clips, the [withheld] elements and anything of another person. */
fun cardOnShow(model: AppModel, now: Instant, withheld: Set<String> = emptySet()): PersonUi? {
    val me = model.me ?: return null
    val main = me.content.main_card
    val mine = model.cards.filterKeys { it.bytes.hex() !in me.content.room_cards }.values
        .firstNotNullOfOrNull { room -> room[me.account]?.takeIf { it.elements.isNotEmpty() } }
    val elements = (mine?.elements ?: model.roomlessReadings).mapValues { (_, section) ->
        section.filter { (id, element) -> element.photo == null && element.clip == null && id.value !in withheld }
    }
    val sent = Card(
        name = main?.name.orEmpty(),
        devices = me.content.devices,
        incognito = incognitoInEffect(me.content, now),
        layout = main?.layout,
    )
    val card = resolveCard(sent, me.devices.map { it.id }.toSet(), elements, now, behind = mine?.behind ?: model.roomlessBehind)
    return PersonUi(
        me.account,
        me = true,
        card = card,
        presence = if (card.sealed != null) MemberPresence.Hidden else MemberPresence.Online,
        devices = me.devices,
        live = LiveValues(flights = mine?.flights.orEmpty().mapKeys { it.key.value }),
    )
}
