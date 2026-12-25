package app.fresence.client.collect

import app.fresence.model.ElementId
import fresence.content.v1.Element
import fresence.content.v1.HideSettings
import fresence.local.v1.Config
import kotlinx.coroutines.flow.Flow
import kotlin.time.Instant

// What one pass saw, by element id. Each value carries a body only: observed_at and valid_for are stamped by the
// Publisher, and nothing in a body is text made for display. An id that is missing means the source has nothing now.
class Readings(val bodies: Map<ElementId, Element> = emptyMap()) {
    operator fun get(id: String): Element? = bodies[ElementId(id)]

    companion object {
        val Empty = Readings()

        fun of(vararg elements: Element) = Readings(elements.associateBy { ElementId(it.id) })
    }
}

// wanted: the ids some card references, so a collector reads nothing nobody shows. present: the user is at the
// device; the Publisher then leaves out what needs the screen (app, game) and a collector skips what is only meaningful then.
class CollectRequest(val config: Config, val hide: HideSettings?, val present: Boolean, val wanted: Set<String>)

interface Collector {
    suspend fun collect(request: CollectRequest): Readings

    // Pushes that are worth a pass before the next tick: a track changed, a game started.
    val changes: Flow<Unit>

    // Forgets the open track and game session, so nothing read before incognito shows after it.
    fun incognitoStarted(at: Instant)
}
