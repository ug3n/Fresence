package app.fresence.platform.collect

import android.content.Context
import androidx.core.content.edit
import app.fresence.client.collect.BatteryReading
import app.fresence.client.collect.toBattery
import app.fresence.model.ACCESSORY_PREFIX
import app.fresence.model.toInstant
import app.fresence.model.toWire
import fresence.content.v1.Accessory
import fresence.content.v1.Element
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okio.ByteString.Companion.decodeBase64
import okio.IOException
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

internal const val ACCESSORY_PREFS = "accessories"
private const val HEADPHONES = "headphones"
private const val SEPARATOR = '|'
private val SaveInterval = 1.minutes

private class Held(val address: String, val last: Element)

// The headphones the owner added on this phone. The hardware address stays here and in the preferences behind it; an
// element carries a random id, the name and the charge.
class AccessoryTracker internal constructor(
    stored: Map<String, String>,
    private val store: (id: String, text: String) -> Unit,
    private val clock: Clock = Clock.System,
    private val paired: () -> List<PairedAudio>,
) {
    private val held = stored.mapNotNull { (id, text) -> heldOf(text)?.let { id to it } }.toMap(LinkedHashMap())
    private val shown = MutableStateFlow(held.mapValues { it.value.last })

    val known: StateFlow<Map<String, Element>> = shown.asStateFlow()

    fun read(ids: Set<String>): List<Element> {
        if (synchronized(held) { ids.none { it in held } }) return emptyList()
        val here = paired()
        return synchronized(held) {
            refresh(here)
            ids.mapNotNull(shown.value::get)
        }
    }

    fun offers(): List<PairedAudio> {
        val here = paired()
        return synchronized(held) { here.filter { audio -> held.values.none { it.address == audio.address } } }
    }

    fun add(audio: PairedAudio): String = synchronized(held) {
        held.entries.firstOrNull { it.value.address == audio.address }?.let { return it.key }
        val id = "$ACCESSORY_PREFIX${UUID.randomUUID()}:battery"
        keep(id, Held(audio.address, Element(id = id, accessory = Accessory(name = audio.name, kind = HEADPHONES))))
        refresh(paired())
        id
    }

    private fun refresh(here: List<PairedAudio>) {
        val byAddress = here.associateBy { it.address }
        shown.value = held.toMap().mapValues { (id, known) ->
            val audio = byAddress[known.address]
            val percent = audio?.percent ?: return@mapValues known.last
            val before = checkNotNull(known.last.accessory)
            val now = clock.now()
            val read = before.copy(
                name = audio.name.ifBlank { before.name },
                seen_at = now.toWire(),
                battery = BatteryReading(percent, charging = false).toBattery(),
            )
            val savedAt = before.seen_at?.toInstant()
            val save = savedAt == null || now - savedAt >= SaveInterval || read != before.copy(seen_at = read.seen_at)
            if (save) keep(id, Held(known.address, known.last.copy(accessory = read)))
            known.last.copy(accessory = read.copy(seen_at = null))
        }
    }

    private fun keep(id: String, next: Held) {
        held[id] = next
        store(id, next.address + SEPARATOR + next.last.encodeByteString().base64())
    }
}

private fun heldOf(text: String): Held? = try {
    val last = text.substringAfter(SEPARATOR, "").decodeBase64()?.let(Element.ADAPTER::decode)
    last?.takeIf { it.accessory != null }?.let { Held(text.substringBefore(SEPARATOR), it) }
} catch (_: IOException) {
    null
}

internal fun accessoryTracker(context: Context): AccessoryTracker {
    val prefs = context.getSharedPreferences(ACCESSORY_PREFS, Context.MODE_PRIVATE)
    val stored = prefs.all.mapNotNull { (id, text) -> (text as? String)?.let { id to it } }.toMap()
    return AccessoryTracker(stored, { id, text -> prefs.edit { putString(id, text) } }) { pairedAudio(context) }
}
