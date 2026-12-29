package app.fresence.client.tiles

import app.fresence.client.crypto.instantOf
import app.fresence.client.delivery.publish.expiry
import app.fresence.client.identity.IdentityState
import app.fresence.client.runtime.RoomElements
import app.fresence.model.DeviceId
import app.fresence.model.scene.lookRows
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.LookRows
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import kotlin.time.Instant

/** The readings of this device that live now, and the newest of each device of the account, live or not. */
internal data class AccountReadings(val own: Map<String, Element>, val devices: Map<DeviceId, Map<String, Element>>)

/** Null while `own` is: nothing seen in incognito gets into a look. Other devices are read as they sent to the rooms. */
internal fun accountReadings(shown: Flow<IdentityState>, own: Flow<Map<String, Element>?>, delivered: Flow<RoomElements>): Flow<AccountReadings?> =
    combine(shown, own, delivered) { id, here, rooms ->
        if (id !is IdentityState.Ready || here == null) return@combine null
        val sent = rooms.values.mapNotNull { it[id.account] }.flatMap { it.entries }.groupBy({ it.key }, { it.value.values })
        AccountReadings(here, sent.mapValues { (_, held) -> newest(held.flatten()) } + (id.device to here))
    }.distinctUntilChanged()

private fun newest(held: List<Element>): Map<String, Element> =
    held.filter { it.observed_at != null }.sortedBy { instantOf(checkNotNull(it.observed_at)) }.associateBy { it.id }

/** One moment of what a look is drawn from, so that the hash in its drawing is of the values its program got. */
internal class LookInput(val rows: LookRows, val own: Map<String, Element>)

/** Follows the rows of a look, with a new moment when one of them goes off; null while a row has no reading. */
internal fun Flow<AccountReadings?>.lookInputs(refs: List<ElementRef>, now: () -> Instant): Flow<LookInput?> = transformLatest { readings ->
    fun held(ref: ElementRef) = readings?.devices?.get(DeviceId(ref.device))?.get(ref.element)
    while (true) {
        val at = now()
        emit(readings?.let { lookRows(refs, at, ::held)?.let { rows -> LookInput(rows, readings.own) } })
        val goesOff = refs.mapNotNull { held(it)?.expiry }.filter { it > at }.minOrNull() ?: awaitCancellation()
        delay(goesOff - at)
    }
}
