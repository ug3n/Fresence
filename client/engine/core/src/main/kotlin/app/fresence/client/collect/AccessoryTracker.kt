package app.fresence.client.collect

import app.fresence.client.crypto.SecureRandomSource
import app.fresence.model.ACCESSORY_PREFIX
import app.fresence.model.BATTERY_READING
import app.fresence.model.toInstant
import app.fresence.model.toWire
import fresence.content.v1.Accessory
import fresence.content.v1.Element
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import okio.IOException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val ID_BYTES = 16
private const val SEPARATOR = '|'
private val SaveInterval = 1.minutes

/** [key] is the hardware address or serial number and never leaves the device. No charge means it is not connected now. */
// Not a data class: a generated toString would carry the key into a log.
class NearbyAccessory(val key: String, val name: String, val percent: Int?, val charging: Boolean = false)

interface AccessoryStore {
    fun load(): Map<String, String>

    fun put(id: String, text: String)

    fun clear()
}

private class Held(val key: String, val saved: Element, val shown: Element = saved)

// The accessories the owner added on this device. The hardware key stays here and in the store; an element carries a
// random id, the name and the charge.
class AccessoryTracker(
    private val kind: String,
    private val store: AccessoryStore,
    private val clock: Clock,
    private val nearby: () -> List<NearbyAccessory>,
) {
    private val held = MutableStateFlow(store.load().mapNotNull { (id, text) -> heldOf(text)?.let { id to it } }.toMap())

    val known: Flow<Map<String, Element>> = held.map { all -> all.mapValues { it.value.shown } }.distinctUntilChanged()

    fun read(ids: Set<String>): List<Element> {
        if (ids.none { it in held.value }) return emptyList()
        refresh()
        val now = held.value
        return ids.mapNotNull { now[it]?.shown }
    }

    fun offers(): List<NearbyAccessory> {
        val here = nearby()
        val added = held.value.values.mapTo(HashSet()) { it.key }
        return here.filter { it.key !in added }
    }

    fun add(accessory: NearbyAccessory): String {
        val fresh = "$ACCESSORY_PREFIX${SecureRandomSource().bytes(ID_BYTES).toByteString().hex()}$BATTERY_READING"
        val new = Held(accessory.key, Element(id = fresh, accessory = Accessory(name = accessory.name, kind = kind)))
        val before = held.getAndUpdate { all -> if (all.idOf(accessory.key) == null) all + (fresh to new) else all }
        before.idOf(accessory.key)?.let { return it }
        store.put(fresh, new.text())
        refresh()
        return fresh
    }

    fun forget() {
        held.update { emptyMap() }
        store.clear()
    }

    private fun refresh() {
        val here = nearby().associateBy { it.key }
        val now = clock.now()
        val before = held.getAndUpdate { it.refreshed(here, now) }
        before.refreshed(here, now).forEach { (id, next) -> if (next.saved != before[id]?.saved) store.put(id, next.text()) }
    }
}

private fun Map<String, Held>.idOf(key: String): String? = entries.firstOrNull { it.value.key == key }?.key

private fun Map<String, Held>.refreshed(here: Map<String, NearbyAccessory>, now: Instant): Map<String, Held> =
    mapValues { (_, known) -> known.refreshed(here[known.key], now) }

private fun Held.refreshed(found: NearbyAccessory?, now: Instant): Held {
    val percent = found?.percent ?: return Held(key, saved)
    val before = checkNotNull(saved.accessory)
    val read = before.copy(
        name = found.name.ifBlank { before.name },
        seen_at = now.toWire(),
        battery = BatteryReading(percent, found.charging).toBattery(),
    )
    val savedAt = before.seen_at?.toInstant()
    val save = savedAt == null || now - savedAt >= SaveInterval || read != before.copy(seen_at = read.seen_at)
    return Held(key, if (save) saved.copy(accessory = read) else saved, saved.copy(accessory = read.copy(seen_at = null)))
}

private fun Held.text() = key + SEPARATOR + saved.encodeByteString().base64()

private fun heldOf(text: String): Held? = try {
    val saved = text.substringAfterLast(SEPARATOR, "").decodeBase64()?.let(Element.ADAPTER::decode)
    saved?.takeIf { it.accessory != null }?.let { Held(text.substringBeforeLast(SEPARATOR), it) }
} catch (_: IOException) {
    null
}
