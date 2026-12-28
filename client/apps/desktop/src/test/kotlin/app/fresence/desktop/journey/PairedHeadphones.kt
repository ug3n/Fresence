package app.fresence.desktop.journey

import app.fresence.desktop.AccessorySource
import app.fresence.model.ACCESSORY_HEADPHONES
import app.fresence.model.ACCESSORY_PREFIX
import app.fresence.model.ElementId
import app.fresence.model.toWire
import app.fresence.ui.platform.Accessories
import app.fresence.ui.platform.AccessoryOffer
import app.fresence.ui.platform.AccessorySearch
import fresence.content.v1.Accessory
import fresence.content.v1.Battery
import fresence.content.v1.Element
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlin.time.Instant

internal class PairedHeadphones :
    Accessories,
    AccessorySource {
    override val kind = ACCESSORY_HEADPHONES
    var allowed = true
    var paired = emptyList<String>()
    private val added = MutableStateFlow(emptyMap<String, Element>())
    private val pushed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override val known: Flow<Map<ElementId, Element>> = added.map { held -> held.mapKeys { (id) -> ElementId(id) } }

    val ids: Set<String> get() = added.value.keys

    override suspend fun find(): AccessorySearch {
        if (!allowed) return AccessorySearch.Denied
        val new = paired.filter { name -> added.value.values.none { it.accessory?.name == name } }
        return AccessorySearch.Found(new.map { name -> AccessoryOffer(name) { add(name) } })
    }

    override suspend fun read(ids: Set<String>): List<Element> = ids.mapNotNull(added.value::get)

    override fun changes(): Flow<Unit> = pushed

    fun disconnects(at: Instant) {
        added.update { held -> held.mapValues { (_, element) -> element.copy(accessory = element.accessory?.copy(seen_at = at.toWire())) } }
        pushed.tryEmit(Unit)
    }

    private fun add(name: String): ElementId {
        val id = "$ACCESSORY_PREFIX${added.value.size}:battery"
        val accessory = Accessory(name = name, kind = "headphones", battery = Battery(level = 0.64f))
        added.update { it + (id to Element(id = id, accessory = accessory)) }
        return ElementId(id)
    }
}
