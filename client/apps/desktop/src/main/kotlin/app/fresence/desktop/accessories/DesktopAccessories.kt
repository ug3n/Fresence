package app.fresence.desktop.accessories

import app.fresence.client.collect.AccessoryStore
import app.fresence.client.collect.AccessoryTracker
import app.fresence.client.collect.NearbyAccessory
import app.fresence.client.runtime.Logger
import app.fresence.client.store.AtomicFile
import app.fresence.desktop.AccessorySource
import app.fresence.model.ACCESSORY_MOUSE
import app.fresence.model.ElementId
import app.fresence.ui.platform.Accessories
import app.fresence.ui.platform.AccessoryOffer
import app.fresence.ui.platform.AccessorySearch
import fresence.content.v1.Element
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Path
import kotlin.time.Clock

private const val ACCESSORIES_FILE = "accessories"
private const val ID_END = '='

internal class AccessoryFile(path: Path, private val log: Logger) : AccessoryStore {
    private val file = AtomicFile(path.toFile())
    private val held = LinkedHashMap(read())

    @Synchronized
    override fun load(): Map<String, String> = held.toMap()

    @Synchronized
    override fun put(id: String, text: String) {
        held[id] = text
        try {
            file.write(held.entries.joinToString("\n") { (key, value) -> key + ID_END + value }.encodeToByteArray())
        } catch (e: IOException) {
            log.warn("accessories_not_saved", cause = e)
        }
    }

    @Synchronized
    override fun clear() {
        held.clear()
        file.delete()
    }

    private fun read(): Map<String, String> {
        val lines = try {
            file.read()?.decodeToString().orEmpty().lines().filter { it.isNotEmpty() }
        } catch (e: IOException) {
            log.warn("accessories_not_read", cause = e)
            emptyList()
        }
        val whole = lines.filter { ID_END in it }
        if (whole.size < lines.size) log.warn("accessories_file_broken")
        return whole.associate { it.substringBefore(ID_END) to it.substringAfter(ID_END) }
    }
}

internal class DesktopAccessories(private val tracker: AccessoryTracker, private val blocking: CoroutineDispatcher = Dispatchers.IO) :
    Accessories,
    AccessorySource {
    override val kind = ACCESSORY_MOUSE

    override val known: Flow<Map<ElementId, Element>> = tracker.known.map { it.mapKeys { (id) -> ElementId(id) } }

    override suspend fun find(): AccessorySearch {
        val offers = withContext(blocking) { tracker.offers() }
        return AccessorySearch.Found(offers.map { mouse -> AccessoryOffer(mouse.name) { withContext(blocking) { ElementId(tracker.add(mouse)) } } })
    }

    override suspend fun read(ids: Set<String>): List<Element> = withContext(blocking) { tracker.read(ids) }

    override fun forget() = tracker.forget()

    companion object {
        fun of(dir: Path, log: Logger, clock: Clock = Clock.System, nearby: () -> List<NearbyAccessory>) =
            DesktopAccessories(AccessoryTracker(ACCESSORY_MOUSE, AccessoryFile(dir.resolve(ACCESSORIES_FILE), log), clock, nearby))
    }
}
