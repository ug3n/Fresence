package app.fresence.client.collect

import app.fresence.model.ACCESSORY_HEADPHONES
import app.fresence.model.isAccessoryBattery
import app.fresence.model.toWire
import fresence.content.v1.Element
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val ADDRESS = "AA:BB:CC:DD:EE:FF"

private class MapStore : AccessoryStore {
    val texts = mutableMapOf<String, String>()

    override fun load() = texts.toMap()

    override fun put(id: String, text: String) {
        texts[id] = text
    }

    override fun clear() = texts.clear()
}

class AccessoryTrackerTest {
    private val disk = MapStore()
    private val start = Instant.parse("2026-12-28T12:00:00Z")
    private var now = start
    private var paired = listOf(headphones(70))
    private val tracker = started()

    private fun headphones(percent: Int?, name: String = "Studio") = NearbyAccessory(ADDRESS, name, percent)

    private fun started() = AccessoryTracker(
        ACCESSORY_HEADPHONES,
        disk,
        object : Clock {
            override fun now() = this@AccessoryTrackerTest.now
        },
    ) { paired }

    private fun AccessoryTracker.only(id: String): Element = read(setOf(id)).single()

    @Test
    fun `connected headphones carry their charge and no time`() {
        val id = tracker.add(tracker.offers().single())

        val read = assertNotNull(tracker.only(id).accessory)

        assertTrue(isAccessoryBattery(id))
        assertEquals("Studio", read.name)
        assertEquals("headphones", read.kind)
        assertEquals(0.7f, read.battery?.level)
        assertNull(read.seen_at)
    }

    @Test
    fun `disconnected headphones keep the last charge and its time across a restart`() {
        val id = tracker.add(tracker.offers().single())
        paired = listOf(headphones(null))
        now += 3.hours

        for (phone in listOf(tracker, started())) {
            val read = assertNotNull(phone.only(id).accessory)
            assertEquals(0.7f, read.battery?.level)
            assertEquals(start.toWire(), read.seen_at)
        }
    }

    @Test
    fun `unpaired headphones and a missing permission read as disconnected`() {
        val id = tracker.add(tracker.offers().single())
        paired = emptyList()

        assertEquals(start.toWire(), tracker.only(id).accessory?.seen_at)
    }

    @Test
    fun `headphones added before any reading have a name and no charge`() {
        paired = listOf(headphones(null))
        val id = tracker.add(tracker.offers().single())

        val read = assertNotNull(tracker.only(id).accessory)

        assertEquals("Studio", read.name)
        assertNull(read.battery)
        assertNull(read.seen_at)
    }

    @Test
    fun `added headphones are not offered again and keep their id`() {
        val offer = tracker.offers().single()
        val id = tracker.add(offer)

        assertEquals(emptyList(), tracker.offers())
        assertEquals(id, tracker.add(offer))
    }

    @Test
    fun `an id of another phone reads nothing`() {
        assertEquals(emptyList(), tracker.read(setOf("accessory:other:battery")))
    }

    @Test
    fun `forgotten headphones come back under another id`() {
        val id = tracker.add(tracker.offers().single())

        tracker.forget()

        assertEquals(emptyList(), started().read(setOf(id)))
        assertNotEquals(id, tracker.add(tracker.offers().single()))
    }

    @Test
    fun `the address is in no element`() {
        val id = tracker.add(tracker.offers().single())

        val sent = tracker.only(id)

        assertFalse(ADDRESS in sent.toString())
        assertFalse(ADDRESS in sent.encodeByteString().utf8())
        assertFalse(ADDRESS in paired.single().toString())
    }
}
