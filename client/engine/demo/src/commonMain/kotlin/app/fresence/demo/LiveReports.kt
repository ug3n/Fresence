package app.fresence.demo

import app.fresence.model.AppModel
import app.fresence.model.MemberCard
import app.fresence.model.toDuration
import app.fresence.model.toInstant
import app.fresence.model.toWire
import fresence.content.v1.Element
import fresence.content.v1.Media
import kotlin.time.Duration
import kotlin.time.Instant

fun AppModel.withLiveReports(now: Instant): AppModel = copy(
    cards = cards.mapValues { (_, members) ->
        members.mapValues { (account, card) ->
            val online = account == me?.account || people[account]?.online == true
            if (online) card.reportedAt(now) else card
        }
    },
)

private fun MemberCard.reportedAt(now: Instant) = copy(
    elements = elements.mapValues { (_, byId) -> byId.mapValues { (_, element) -> element.reportedAt(now) } },
)

private fun Element.reportedAt(now: Instant): Element {
    if (photo != null || clip != null) return this
    val age = now - (observed_at?.toInstant() ?: return this)
    val validity = valid_for?.toDuration() ?: return this
    val restarted = media?.restartedAt(now)
    return when {
        age >= validity -> this
        restarted != null || age >= validity / 2 -> copy(observed_at = now.toWire(), media = restarted ?: media)
        else -> this
    }
}

private fun Media.restartedAt(now: Instant): Media? {
    val ends = (position_at?.toInstant() ?: return null) + (length?.toDuration() ?: return null) - (position?.toDuration() ?: Duration.ZERO)
    return copy(position = Duration.ZERO.toWire(), position_at = now.toWire()).takeIf { playing && now >= ends }
}
