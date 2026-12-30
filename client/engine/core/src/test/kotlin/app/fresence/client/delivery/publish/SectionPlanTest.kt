package app.fresence.client.delivery.publish

import app.fresence.client.TestEpoch
import app.fresence.client.crypto.wireOf
import app.fresence.model.RoomId
import fresence.content.v1.Battery
import fresence.content.v1.Element
import fresence.content.v1.Load
import fresence.content.v1.SectionContent
import fresence.content.v1.Steps
import fresence.content.v1.TextValue
import fresence.content.v1.Value
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private fun room(n: Int) = RoomId(ByteArray(32) { n.toByte() }.toByteString())

private fun wire(d: Duration) = com.squareup.wire.Duration.ofSeconds(d.inWholeSeconds, 0)

private fun element(id: String, at: Instant, validFor: Duration, body: (Element) -> Element) =
    body(Element(id = id, observed_at = wireOf(at), valid_for = wire(validFor)))

private fun battery(at: Instant, level: Float) = element("battery", at, 30.minutes) { it.copy(battery = Battery(level = level)) }

private fun cpu(at: Instant, fraction: Float) = element("cpu", at, 3.minutes) { it.copy(load = Load(fraction = fraction)) }

private fun steps(at: Instant) = element("steps", at, 1.hours) { it.copy(steps = Steps(count = 10)) }

private fun entry(element: Element, vararg rooms: Int, observed: Boolean = true) = Entry(element, rooms.map(::room).toSet(), observed)

class SectionPlanTest {
    private val published = mutableMapOf<RoomId, SectionContent>()
    private val t0 = TestEpoch

    private fun plan(now: Instant, entries: List<Entry>): Map<RoomId, SectionContent> = plan(now, entries, published).also { published += it }

    @Test
    fun anUnchangedBatteryIsResentOnlyWhenHalfItsLifeIsGone() {
        plan(t0, listOf(entry(battery(t0, 0.8f), 1)))

        val soon = t0 + 14.minutes
        assertTrue(plan(soon, listOf(entry(battery(soon, 0.8f), 1))).isEmpty(), "same reading, half life not reached")

        val due = t0 + 15.minutes
        val resent = plan(due, listOf(entry(battery(due, 0.8f), 1))).getValue(room(1))
        assertEquals(wireOf(due), resent.elements.single().observed_at)
    }

    @Test
    fun aBatteryDueInOneRoomIsRenewedInEveryRoomSoThatAllSeeThePhoneGoOffAtOnce() {
        plan(t0, listOf(entry(battery(t0, 0.8f), 1)))
        val joined = t0 + 10.minutes
        plan(joined, listOf(entry(battery(joined, 0.8f), 1, 2)))

        val due = t0 + 15.minutes
        plan(due, listOf(entry(battery(due, 0.8f), 1, 2)))

        assertEquals(setOf(wireOf(due)), published.values.map { it.elements.single().observed_at }.toSet())
    }

    @Test
    fun anUnchangedElementThatTheSourceDidNotObserveAgainIsNotResent() {
        plan(t0, listOf(entry(battery(t0, 0.8f), 1)))
        val later = t0 + 20.minutes

        assertTrue(plan(later, listOf(entry(battery(t0, 0.8f), 1, observed = false))).isEmpty())
    }

    @Test
    fun aChangedBodyIsSentAtOnce() {
        plan(t0, listOf(entry(battery(t0, 0.8f), 1)))
        val next = t0 + 1.minutes

        val sent = plan(next, listOf(entry(battery(next, 0.79f), 1))).getValue(room(1))
        assertEquals(0.79f, sent.elements.single().battery?.level)
    }

    @Test
    fun aPostWhoseRoomsWereChosenAgainIsWrittenOnceIntoAllOfThemWithItsNewStamp() {
        val photo = { at: Instant -> entry(element("photo:m", at, 1.hours) { it }, 1, 2, observed = false) }
        plan(t0, listOf(photo(t0)))
        val now = t0 + 2.minutes

        val sent = plan(now, listOf(photo(now)))
        assertEquals(setOf(room(1), room(2)), sent.keys)
        assertTrue(sent.values.all { it.elements.single().observed_at == wireOf(now) })
        assertTrue(plan(now, listOf(photo(now))).isEmpty(), "written once")
    }

    @Test
    fun aDirtyElementResendsTheRoomSectionWithTheOthersAsPublished() {
        val entries = { at: Instant, level: Float -> listOf(entry(battery(at, level), 1), entry(cpu(t0, 0.2f), 1, observed = false)) }
        plan(t0, entries(t0, 0.8f))

        val next = t0 + 1.minutes
        val sent = plan(next, entries(next, 0.7f)).getValue(room(1))
        assertEquals(listOf("battery", "cpu"), sent.elements.map { it.id })
        assertEquals(wireOf(t0), sent.elements.single { it.id == "cpu" }.observed_at)
    }

    @Test
    fun anElementLeavesTheRoomsThatNoLongerReferenceIt() {
        val first = plan(t0, listOf(entry(steps(t0), 1, 2)))
        assertEquals(setOf(room(1), room(2)), first.keys)

        val next = t0 + 1.minutes
        val second = plan(next, listOf(entry(steps(next), 1)))
        assertEquals(mapOf(room(2) to SectionContent()), second, "only the room that lost the audience is rewritten, empty")
    }

    private fun pushed(setAt: Instant, lifetime: Duration?, text: String = "passed") = Element(
        id = "build",
        value_ = Value(text = TextValue(text = text)),
        observed_at = wireOf(setAt),
        valid_for = lifetime?.let(::wire),
    )

    private fun planPushed(now: Instant, stored: Element?) = plan(now, listOfNotNull(stored?.let { pushedEntry(now, "set_build", it, setOf(room(1))) }))

    private fun publishedPush() = published.getValue(room(1)).elements.single()

    @Test
    fun aValuePushedOnceIsPublishedOnceUntilItExpires() {
        val value = pushed(t0, 2.hours)

        assertEquals(wire(2.hours), planPushed(t0, value).getValue(room(1)).elements.single().valid_for)
        for (minute in listOf(1, 61, 119)) assertTrue(planPushed(t0 + minute.minutes, value).isEmpty(), "at minute $minute")
    }

    @Test
    fun anExpiredPushedValueLeavesItsSectionWrittenEmpty() {
        val value = pushed(t0, 2.minutes)
        planPushed(t0, value)

        assertEquals(mapOf(room(1) to SectionContent()), planPushed(t0 + 2.minutes, value))
        assertTrue(planPushed(t0 + 3.minutes, null).isEmpty())
    }

    @Test
    fun aPushedValueClearedAfterItsPublishedCopyExpiredIsStillRemoved() {
        planPushed(t0, pushed(t0, 2.minutes))

        assertEquals(mapOf(room(1) to SectionContent()), planPushed(t0 + 5.minutes, null))
    }

    @Test
    fun aShorterLifetimeOfTheSameValueIsPublished() {
        planPushed(t0, pushed(t0, 24.hours))
        val again = t0 + 1.minutes

        val sent = planPushed(again, pushed(again, 2.minutes)).getValue(room(1)).elements.single()

        assertEquals(wireOf(again) to wire(2.minutes), sent.observed_at to sent.valid_for)
    }

    @Test
    fun aValueSetAgainUnchangedIsRepublishedOnlyWhenThePublishedCopyRunsOut() {
        var sent = 0
        for (step in 0..20) {
            val now = t0 + (step * 30).seconds
            sent += planPushed(now, pushed(now, 4.minutes)).size
            assertTrue(publishedPush().liveAt(now))
        }

        assertEquals(6, sent)
    }

    @Test
    fun aValueWithNoExpiryStaysCurrentForDays() {
        val value = pushed(t0, null)
        var sent = 0
        for (hour in 0..72) {
            val now = t0 + hour.hours
            sent += planPushed(now, value).size
            assertTrue(publishedPush().liveAt(now), "at hour $hour")
        }

        assertEquals(6 + 1, sent)
    }

    @Test
    fun aValueOlderThanADayIsPublishedAsOfNow() {
        val now = t0 + 48.hours

        val sent = planPushed(now, pushed(t0, 72.hours)).getValue(room(1)).elements.single()

        assertEquals(wireOf(now) to wire(24.hours), sent.observed_at to sent.valid_for)
    }

    @Test
    fun anElementWithNoRoomIsNotPublishedAndTheOldSectionIsWrittenEmpty() {
        plan(t0, listOf(entry(steps(t0), 1)))

        val next = plan(t0 + 1.minutes, listOf(entry(steps(t0 + 1.minutes))))
        assertEquals(mapOf(room(1) to SectionContent()), next)
    }
}
