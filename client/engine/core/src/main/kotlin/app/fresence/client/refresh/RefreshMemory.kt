package app.fresence.client.refresh

import app.fresence.client.catalog.AirCell
import app.fresence.client.crypto.instantOf
import app.fresence.client.crypto.wireOf
import app.fresence.client.store.SyncStore
import app.fresence.model.AccountId
import fresence.content.v1.FlightTile
import fresence.local.v1.LandedFlight
import fresence.local.v1.RememberedCell
import kotlin.time.Instant

// What the friend refresh keeps on this device in sync.pb: the last input cell of another account's air tile and the
// flights that have landed. Entries follow the owner's tile and go when his card no longer shows it in a room shared
// with this account; a landed flight also goes when its polling window is over.
class RefreshMemory(private val sync: SyncStore) {
    fun cell(owner: AccountId, element: String): AirCell? =
        sync.state.value.remembered_cells.firstOrNull { it.owner == owner.bytes && it.element == element }?.let { AirCell(it.lat_e1, it.lon_e1) }

    suspend fun rememberCell(owner: AccountId, element: String, cell: AirCell) {
        if (cell(owner, element) == cell) return
        val entry = RememberedCell(owner = owner.bytes, element = element, lat_e1 = cell.latE1, lon_e1 = cell.lonE1)
        sync.update { it.copy(remembered_cells = it.remembered_cells.filterNot { c -> c.owner == owner.bytes && c.element == element } + entry) }
    }

    fun latch(owner: AccountId, element: String): LandedLatch = object : LandedLatch {
        override fun isOver(tile: FlightTile, until: Instant): Boolean =
            sync.state.value.landed_flights.any { it.owner == owner.bytes && it.element == element && it.tile == tileKey(tile) }

        override suspend fun markOver(tile: FlightTile, until: Instant) {
            if (isOver(tile, until)) return
            val entry = LandedFlight(owner = owner.bytes, element = element, tile = tileKey(tile), until = wireOf(until))
            sync.update { it.copy(landed_flights = it.landed_flights.filterNot { f -> f.owner == owner.bytes && f.element == element } + entry) }
        }
    }

    // live holds the tiles the shown cards carry now, by (owner, element), with the flight tile for a flight. Entries of
    // an owner that is not judgeable yet (card not delivered, sealed) stay.
    suspend fun retain(live: Map<Pair<AccountId, String>, FlightTile?>, judgeable: (AccountId) -> Boolean, now: Instant) {
        val state = sync.state.value
        val cells = state.remembered_cells.filter { cell ->
            val owner = AccountId(cell.owner)
            (owner to cell.element) in live || !judgeable(owner)
        }
        val flights = state.landed_flights.filter { landed ->
            val owner = AccountId(landed.owner)
            val key = owner to landed.element
            val open = landed.until?.let(::instantOf)?.let { it > now } ?: false
            open && if (key in live) live[key]?.let(::tileKey) == landed.tile else !judgeable(owner)
        }
        if (cells.size != state.remembered_cells.size || flights.size != state.landed_flights.size) {
            sync.update { it.copy(remembered_cells = cells, landed_flights = flights) }
        }
    }
}

internal fun tileKey(tile: FlightTile): String = "${tile.callsign}/${tile.date?.year}-${tile.date?.month}-${tile.date?.day}"
