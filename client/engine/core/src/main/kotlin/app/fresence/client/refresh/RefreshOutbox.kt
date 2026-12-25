package app.fresence.client.refresh

import app.fresence.model.RoomId
import fresence.content.v1.Element
import kotlinx.coroutines.flow.StateFlow

// Where the refresher's own state takes refreshed elements: each goes to explicit rooms, not by the own card.
interface RefreshOutbox {
    val held: StateFlow<Set<String>>

    fun put(element: Element, rooms: Set<RoomId>)

    // Moves every held element to the rooms given for its id and removes those with none or expired.
    fun retarget(audience: Map<String, Set<RoomId>>)
}
