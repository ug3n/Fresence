package app.fresence.client.delivery.publish

import app.fresence.client.crypto.instantOf
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.lists
import app.fresence.client.rooms.RoomsState
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.RoomElements
import app.fresence.client.runtime.ServerClock
import app.fresence.client.store.SyncStore
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.RoomId
import app.fresence.model.isAccessoryBattery
import fresence.content.v1.Element
import fresence.local.v1.LastBattery
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val BATTERY = ElementId("battery")
private val FUTURE_SKEW = 5.minutes

// The last battery of every other device and of the accessories it reports for in sync.pb, so a battery tile keeps the charge after its
// section expires. Fed from opened sections; an entry goes when its device shares live elements without that one
// (online, the element no longer on the room's card), is revoked or its account leaves the room.
internal class LastBatteries(
    env: CoreEnv,
    private val sync: SyncStore,
    delivered: StateFlow<RoomElements>,
    identity: StateFlow<IdentityState>,
    rooms: StateFlow<RoomsState>,
    private val serverClock: ServerClock,
) {
    val state: StateFlow<RoomElements> = sync.state.map { it.last_batteries }.distinctUntilChanged().map(::byRoom)
        .stateIn(env.scope, SharingStarted.Eagerly, byRoom(sync.state.value.last_batteries))

    init {
        combine(delivered, identity, rooms) { opened, id, roomsState ->
            val ready = id as? IdentityState.Ready ?: return@combine
            sync.update { cache ->
                val next = kept(cache.last_batteries, opened, ready, roomsState)
                if (next == cache.last_batteries) cache else cache.copy(last_batteries = next)
            }
        }.launchIn(env.scope)
    }

    private fun kept(stored: List<LastBattery>, opened: RoomElements, me: IdentityState.Ready, rooms: RoomsState): List<LastBattery> =
        stored.updatedFrom(opened, serverClock.now()).filter { entry ->
            val account = AccountId(entry.account_id)
            val device = DeviceId(entry.device_id)
            val members = rooms.rooms[RoomId(entry.room_id)]?.policy?.members
            device != me.device && members != null && members.any { it.account == account.bytes } && me.chains.lists(account, device)
        }
}

private data class SharedDevice(val room: RoomId, val account: AccountId, val device: DeviceId)

private val LastBattery.sharedDevice get() = SharedDevice(RoomId(room_id), AccountId(account_id), DeviceId(device_id))

internal fun List<LastBattery>.updatedFrom(opened: RoomElements, now: Instant): List<LastBattery> {
    val stored = groupBy { it.sharedDevice }.toMutableMap()
    for ((room, accounts) in opened) {
        for ((account, devices) in accounts) {
            for ((device, elements) in devices) {
                stored.compute(SharedDevice(room, account, device)) { _, last ->
                    last.orEmpty().updatedFrom(elements, now) { LastBattery(room.bytes, account.bytes, device.bytes, it) }.ifEmpty { null }
                }
            }
        }
    }
    return stored.values.flatten()
}

private fun List<LastBattery>.updatedFrom(elements: Map<ElementId, Element>, now: Instant, entry: (Element) -> LastBattery): List<LastBattery> {
    val byId = mapNotNull { last -> last.element?.let { ElementId(it.id) to last } }.filterNot { (id, _) -> elements.sharedWithout(id) }.toMap(LinkedHashMap())
    for ((id, element) in elements) {
        val observed = element.observed_at?.takeIf { element.holdsBattery(id) } ?: continue
        val old = byId[id]?.element?.observed_at
        if (instantOf(observed) <= now + FUTURE_SKEW && (old == null || observed > old)) byId[id] = entry(element)
    }
    return byId.values.toList()
}

private fun Element.holdsBattery(id: ElementId) = if (id == BATTERY) battery != null else isAccessoryBattery(id.value) && accessory?.battery != null

// An element the sections still carry wins; a remembered one fills only a device that has none.
internal fun RoomElements.withLast(last: RoomElements): RoomElements {
    if (last.isEmpty()) return this
    val merged = toMutableMap()
    for ((room, accounts) in last) {
        val byAccount = merged[room].orEmpty().toMutableMap()
        for ((account, devices) in accounts) {
            val byDevice = byAccount[account].orEmpty().toMutableMap()
            for ((device, elements) in devices) {
                val shown = byDevice[device].orEmpty()
                val missing = elements.filterKeys { it !in shown && !shown.sharedWithout(it) }
                if (missing.isNotEmpty()) byDevice[device] = shown + missing
            }
            byAccount[account] = byDevice
        }
        merged[room] = byAccount
    }
    return merged
}

private fun Map<ElementId, Element>.sharedWithout(id: ElementId) = id !in this && values.any { it.valid_for != null && it.validity < LIVE_BELOW }

internal fun byRoom(entries: List<LastBattery>): RoomElements {
    val result = mutableMapOf<RoomId, MutableMap<AccountId, MutableMap<DeviceId, MutableMap<ElementId, Element>>>>()
    for (entry in entries) {
        val element = entry.element ?: continue
        val shared = entry.sharedDevice
        result.getOrPut(shared.room) { mutableMapOf() }.getOrPut(shared.account) { mutableMapOf() }
            .getOrPut(shared.device) { mutableMapOf() }[ElementId(element.id)] = element
    }
    return result
}
