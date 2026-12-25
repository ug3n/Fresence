package app.fresence.client.refresh

import app.fresence.client.flights.FlightTables
import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.RoomElements
import app.fresence.client.runtime.ServerClock
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.MemberCard
import app.fresence.model.RefreshedFrom
import app.fresence.model.RoomId
import fresence.content.v1.Element
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Instant

private const val MAX_LOGGED = 256

internal typealias CardsByRoom = Map<RoomId, Map<AccountId, MemberCard>>

// Viewer side of friend refresh: puts into each card the freshest plausible value of every refreshable tile, in the
// place of the owner's own element, and says who fetched it. Dropped values are logged once.
internal class RefreshedValues(private val log: Logger, private val clock: ServerClock, private val tables: FlightTables = FlightTables.Bundled) {
    private val logged = MutableStateFlow<Set<String>>(emptySet())

    fun apply(cards: CardsByRoom, delivered: RoomElements): CardsByRoom {
        val now = clock.now()
        return cards.mapValues { (room, byAccount) ->
            byAccount.mapValues { (owner, card) ->
                val own = card.copy(elements = delivered[room]?.get(owner).orEmpty())
                if (card.sealed) own else withFlights(applyTo(room, owner, own, delivered[room].orEmpty(), now), now)
            }
        }
    }

    private fun applyTo(
        room: RoomId,
        owner: AccountId,
        card: MemberCard,
        accounts: Map<AccountId, Map<DeviceId, Map<ElementId, Element>>>,
        now: Instant,
    ): MemberCard {
        var result = card
        for (widget in card.card.layout?.let { it.row + it.detail }.orEmpty()) {
            for (source in RefreshSources.all) {
                val ref = source.tileOf(widget) ?: continue
                val elementId = ref.element.ifEmpty { source.element }
                result = refreshedInto(result, room, owner, source, widget, elementId, ref.device.takeIf { it.size != 0 }?.let(::DeviceId), accounts, now)
            }
        }
        return result
    }

    private fun withFlights(card: MemberCard, now: Instant): MemberCard {
        val views = buildMap {
            for (widget in card.card.layout?.let { it.row + it.detail }.orEmpty()) {
                val tile = widget.flight ?: continue
                val id = RefreshSources.flight.tileOf(widget)?.element.orEmpty().ifEmpty { RefreshSources.flight.element }
                val seen = ownerValue(card.elements, RefreshSources.flight, id)
                    ?.let { found -> found.element.flight?.let { Sighting(it, found.observedAt) } }
                FlightTimeline.view(tables, tile, seen, now)?.let { put(ElementId(id), it) }
            }
        }
        return if (views.isEmpty()) card else card.copy(flights = views)
    }

    private fun refreshedInto(
        card: MemberCard,
        room: RoomId,
        owner: AccountId,
        source: RefreshSource,
        tile: Widget,
        elementId: String,
        bound: DeviceId?,
        accounts: Map<AccountId, Map<DeviceId, Map<ElementId, Element>>>,
        now: Instant,
    ): MemberCard {
        val refreshes = refreshesOf(accounts, owner, elementId)
        if (refreshes.isEmpty()) return card
        val selection = select(source, tile, elementId, ownerValue(card.elements, source, elementId), refreshes, now)
        selection.drops.forEach { drop -> logDrop(room, owner, source, elementId, drop) }
        val choice = selection.choice ?: return card
        val by = choice.by ?: return card
        val device = bound ?: card.card.devices.firstOrNull()?.let { DeviceId(it.device_id) } ?: return card
        val elements = card.elements + (device to (card.elements[device].orEmpty() + (ElementId(elementId) to choice.element)))
        return card.copy(elements = elements, refreshed = card.refreshed + (ElementId(elementId) to RefreshedFrom(by, choice.at)))
    }

    private fun logDrop(room: RoomId, owner: AccountId, source: RefreshSource, elementId: String, drop: Drop) {
        val key = listOf(room.bytes.hex(), owner.bytes.hex(), elementId, drop.by.bytes.hex(), drop.check, drop.fetchedAt.toEpochMilliseconds())
            .joinToString("/")
        var fresh = false
        logged.update { seen ->
            fresh = key !in seen
            if (!fresh) {
                seen
            } else if (seen.size >= MAX_LOGGED) {
                setOf(key)
            } else {
                seen + key
            }
        }
        if (fresh) log.warn("refresh_value_dropped", "source" to source.element, "check" to drop.check)
    }
}
