package app.fresence.client.delivery.publish

import app.fresence.client.TestEpoch
import app.fresence.client.crypto.wireOf
import app.fresence.client.runtime.RoomElements
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.RoomId
import fresence.content.v1.Accessory
import fresence.content.v1.Battery
import fresence.content.v1.Element
import fresence.local.v1.LastBattery
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import com.squareup.wire.Duration as WireDuration

private val Room = RoomId("room".encodeUtf8())
private val Friend = AccountId("friend".encodeUtf8())
private val Phone = DeviceId("phone".encodeUtf8())
private val HalfAnHour = WireDuration.ofSeconds(1800, 0)

private val PhoneCharge = Element(id = "battery", observed_at = wireOf(TestEpoch), valid_for = HalfAnHour, battery = Battery(level = 0.4f))
private val Headphones = Element(
    id = "accessory:1:battery",
    observed_at = wireOf(TestEpoch),
    valid_for = HalfAnHour,
    accessory = Accessory(name = "WH-1000XM4", kind = "headphones", battery = Battery(level = 0.7f)),
)

private fun shared(vararg elements: Element): RoomElements = mapOf(Room to mapOf(Friend to mapOf(Phone to elements.associateBy { ElementId(it.id) })))

private fun List<LastBattery>.after(vararg elements: Element) = updatedFrom(shared(*elements), TestEpoch + 1.minutes)

private fun List<LastBattery>.shownWhileAway() = shared().withLast(byRoom(this)).getValue(Room).getValue(Friend).getValue(Phone).values.toSet()

class LastBatteriesTest {
    @Test
    fun headphonesKeepTheirChargeWithThePhoneOffline() {
        val kept = emptyList<LastBattery>().after(PhoneCharge, Headphones).after()

        assertEquals(setOf(PhoneCharge, Headphones), kept.shownWhileAway())
    }

    @Test
    fun aHeadphonesOnlyTileKeepsTheirChargeWithThePhoneOffline() {
        assertEquals(setOf(Headphones), emptyList<LastBattery>().after(Headphones).after().shownWhileAway())
    }

    @Test
    fun headphonesTakenOffTheCardAreForgottenAndThePhoneStays() {
        val kept = emptyList<LastBattery>().after(PhoneCharge, Headphones).after(PhoneCharge)

        assertEquals(setOf(PhoneCharge), kept.shownWhileAway())
    }

    @Test
    fun aLiveChargeWinsOverTheKeptOne() {
        val newer = PhoneCharge.copy(observed_at = wireOf(TestEpoch + 1.minutes), battery = Battery(level = 0.3f))
        val kept = emptyList<LastBattery>().after(PhoneCharge)

        assertEquals(newer, shared(newer).withLast(byRoom(kept)).getValue(Room).getValue(Friend).getValue(Phone)[ElementId("battery")])
    }
}
