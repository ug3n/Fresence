package app.fresence.client.delivery.publish

import app.fresence.client.crypto.ChainState
import app.fresence.client.delivery.ContentStore
import app.fresence.client.delivery.Written
import app.fresence.client.delivery.drawnKey
import app.fresence.client.identity.Identity
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.lists
import app.fresence.client.rooms.RoomPolicy
import app.fresence.client.rooms.Rooms
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.PerRoom
import app.fresence.client.runtime.RoomElements
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.scene.patchedBy
import app.fresence.model.scene.sceneElement
import fresence.content.v1.Element
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

// The elements of the other devices of the members of every room: the last section of each device in the content store
// and its scenes as tile elements, read as the room's members and the device chain of the content intake left them.
internal class SectionIntake(env: CoreEnv, private val identity: Identity, private val rooms: Rooms, private val store: ContentStore) {
    private data class From(val held: List<Written>, val policy: RoomPolicy, val me: DeviceId, val chains: Map<AccountId, ChainState>)

    private val built = PerRoom<From, Map<AccountId, Map<DeviceId, Map<ElementId, Element>>>>()

    private val changes = merge(store.changed.map { }, rooms.state.map { }, rooms.loaded.map { }, identity.state.map { }).onStart { emit(Unit) }

    val state: StateFlow<RoomElements> = changes.map { read() }.stateIn(env.scope, SharingStarted.Eagerly, read())

    // Null until the rooms of this device are loaded from the store, so that an empty value before that is not read as no posts.
    val stored: StateFlow<RoomElements?> = changes.map { if (identity.state.value !is IdentityState.Ready || rooms.loaded.value) read() else null }
        .stateIn(env.scope, SharingStarted.Eagerly, null)

    private fun read(): RoomElements {
        val me = identity.state.value as? IdentityState.Ready ?: return emptyMap()
        return built.build(
            rooms.state.value.rooms,
            from = { room, entry -> entry.policy?.let { From(store.all(room.bytes), it, me.device, me.chains) } },
            value = ::elementsOfOthers,
        )
    }

    private fun elementsOfOthers(from: From): Map<AccountId, Map<DeviceId, Map<ElementId, Element>>>? {
        val members = from.policy.members.map { AccountId(it.account) }.toSet()
        val others = from.held.filter { drawnKey(it.key) && it.content.tombstone == null && it.author in members && it.device != from.me }
            .fromListedDevices(from.chains)
        return if (others.isEmpty()) null else byDevice(others)
    }

    private fun byDevice(sections: List<Written>): Map<AccountId, Map<DeviceId, Map<ElementId, Element>>> =
        sections.groupBy { it.author }.mapValues { (_, writes) ->
            writes.groupBy { it.device }.mapValues { (_, held) -> elementsOf(held) }
        }

    private fun elementsOf(held: List<Written>): Map<ElementId, Element> {
        val sent = held.flatMap { it.content.section?.elements.orEmpty() }.filter { it.scene == null }
        val patches = held.mapNotNull { it.content.scene_patch }.associateBy { Triple(it.tile, it.cols, it.rows) }
        val drawn = held.mapNotNull { it.content.scene }.map { it.patchedBy(patches[Triple(it.tile, it.cols, it.rows)]) }
            .sortedBy { it.tile }.groupBy { it.tile }
            .mapNotNull { (tile, sizes) -> sceneElement(tile, sizes) }
        return (sent + drawn).associateBy { ElementId(it.id) }
    }
}

// read() re-runs on every identity.state change, which publishChains fires when a chain arrives: a section whose chain is not
// held yet stays hidden and shows once the chain lands.
internal fun List<Written>.fromListedDevices(chains: Map<AccountId, ChainState>): List<Written> = filter { chains.lists(it.author, it.device) }
