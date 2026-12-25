package app.fresence.client.refresh

import app.fresence.client.crypto.instantOf
import app.fresence.client.crypto.wireDuration
import app.fresence.client.crypto.wireOf
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import fresence.content.v1.Element
import fresence.content.v1.Widget
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val MAX_AHEAD = 2.minutes
private val NEVER = Instant.fromEpochSeconds(0)

internal class OwnerValue(val device: DeviceId, val element: Element, val observedAt: Instant)

internal class Refresh(val by: AccountId, val fetchedAt: Instant, val element: Element)

internal class Choice(val element: Element, val device: DeviceId?, val by: AccountId?, val at: Instant)

internal class Drop(val by: AccountId, val fetchedAt: Instant, val check: String)

internal class Selection(val choice: Choice?, val drops: List<Drop>, val input: Element?)

private class Judged(val refresh: Refresh, val body: Element?, val failed: String?)

internal fun ownerValue(devices: Map<DeviceId, Map<ElementId, Element>>, source: RefreshSource, element: String): OwnerValue? =
    devices.mapNotNull { (device, elements) ->
        val found = elements[ElementId(element)]?.takeIf(source.hasBody) ?: return@mapNotNull null
        val observed = found.observed_at ?: return@mapNotNull null
        OwnerValue(device, found, instantOf(observed))
    }.maxByOrNull { it.observedAt }

internal fun refreshesOf(accounts: Map<AccountId, Map<DeviceId, Map<ElementId, Element>>>, owner: AccountId, element: String): List<Refresh> {
    val id = refreshedId(owner, element)
    return accounts.filterKeys { it != owner }.flatMap { (by, devices) ->
        devices.values.mapNotNull { elements ->
            val found = elements[ElementId(id)]
            found?.takeIf { it.refreshed != null }?.let { Refresh(by, found.refreshed?.fetched_at?.let(::instantOf) ?: NEVER, it) }
        }
    }
}

// The freshest live value by fetch time among the owner's own and the members' refreshed ones that pass the checks.
// The input (location) to match is the owner's element, or while it is gone the freshest refreshed value that passes
// the other checks, so friends keep refreshing the same place while the owner is offline for days.
internal fun select(source: RefreshSource, tile: Widget, elementId: String, owner: OwnerValue?, refreshes: List<Refresh>, now: Instant): Selection {
    val judged = refreshes.map { refresh ->
        val body = bodyOf(source, elementId, refresh)
        val failed = when {
            body == null -> RefreshChecks.BODY
            refresh.fetchedAt > now + MAX_AHEAD -> RefreshChecks.FUTURE
            owner != null && refresh.fetchedAt < owner.observedAt -> RefreshChecks.OLDER_THAN_OWNER
            !source.inRange(body) -> RefreshChecks.RANGE
            else -> null
        }
        Judged(refresh, body, failed)
    }
    val input = owner?.element ?: judged.filter { it.failed == null }.maxByOrNull { it.refresh.fetchedAt }?.body
    val final = judged.map { entry ->
        val body = entry.body
        val mismatch = entry.failed == null && body != null && !source.inputMatches(input, tile, body)
        if (mismatch) Judged(entry.refresh, body, RefreshChecks.INPUT) else entry
    }
    val drops = final.mapNotNull { entry -> entry.failed?.let { Drop(entry.refresh.by, entry.refresh.fetchedAt, it) } }
    val best = final.filter { it.failed == null && it.refresh.fetchedAt + source.validFor > now }.maxByOrNull { it.refresh.fetchedAt }
    val choice = when {
        best != null && (owner == null || best.refresh.fetchedAt > owner.observedAt) ->
            Choice(checkNotNull(best.body), null, best.refresh.by, best.refresh.fetchedAt)
        owner != null -> Choice(owner.element, owner.device, null, owner.observedAt)
        else -> null
    }
    return Selection(choice, drops, input)
}

private fun bodyOf(source: RefreshSource, elementId: String, refresh: Refresh): Element? {
    val refreshed = refresh.element.refreshed ?: return null
    val fetched = refreshed.fetched_at ?: return null
    if (refreshed.element != elementId) return null
    val body = Element(
        id = elementId,
        observed_at = wireOf(instantOf(fetched)),
        valid_for = wireDuration(source.validFor),
        air = refreshed.air,
        flight = refreshed.flight,
    )
    return body.takeIf(source.hasBody)
}
