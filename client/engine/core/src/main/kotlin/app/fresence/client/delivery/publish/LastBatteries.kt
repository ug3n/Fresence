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

private val BATTERY = ElementId("battery")
private val FUTURE_SKEW = 5.minutes

// The last battery of every other device in sync.pb, so a battery tile keeps an offline device's charge after its
// section expires. Fed from opened sections; an entry goes when its device shares live elements without a battery
// (online, battery no longer on the room's card), is revoked or its account leaves the room.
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

    private fun kept(stored: List<LastBattery>, opened: RoomElements, me: IdentityState.Ready, rooms: RoomsState): List<LastBattery> {
        val now = serverClock.now()
        val byKey = stored.associateByTo(LinkedHashMap()) { Triple(it.room_id, it.account_id, it.device_id) }
        for ((room, accounts) in opened) {
            for ((account, devices) in accounts) {
                for ((device, elements) in devices) {
                    val key = Triple(room.bytes, account.bytes, device.bytes)
                    if (elements.sharedWithoutBattery()) {
                        byKey.remove(key)
                        continue
                    }
                    val element = elements[BATTERY]?.takeIf { it.battery != null && it.observed_at != null } ?: continue
                    val observed = checkNotNull(element.observed_at)
                    val old = byKey[key]?.element?.observed_at
                    if (instantOf(observed) <= now + FUTURE_SKEW && (old == null || observed > old)) {
                        byKey[key] = LastBattery(room_id = room.bytes, account_id = account.bytes, device_id = device.bytes, element = element)
                    }
                }
            }
        }
        return byKey.values.filter { entry ->
            val account = AccountId(entry.account_id)
            val device = DeviceId(entry.device_id)
            val members = rooms.rooms[RoomId(entry.room_id)]?.policy?.members
            device != me.device && members != null && members.any { it.account == account.bytes } && me.chains.lists(account, device)
        }
    }
}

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
                if (BATTERY !in shown && !shown.sharedWithoutBattery()) byDevice[device] = shown + elements
            }
            byAccount[account] = byDevice
        }
        merged[room] = byAccount
    }
    return merged
}

private fun Map<ElementId, Element>.sharedWithoutBattery() = BATTERY !in this && values.any { it.valid_for != null && it.validity < LIVE_BELOW }

private fun byRoom(entries: List<LastBattery>): RoomElements {
    val result = mutableMapOf<RoomId, MutableMap<AccountId, MutableMap<DeviceId, Map<ElementId, Element>>>>()
    for (entry in entries) {
        val element = entry.element ?: continue
        result.getOrPut(RoomId(entry.room_id)) { mutableMapOf() }.getOrPut(AccountId(entry.account_id)) { mutableMapOf() }[DeviceId(entry.device_id)] =
            mapOf(BATTERY to element)
    }
    return result
}
