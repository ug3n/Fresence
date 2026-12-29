package app.fresence.client.delivery

import app.fresence.client.crypto.wireOf
import app.fresence.client.store.refusalOf
import app.fresence.model.ClientError
import app.fresence.model.RoomId
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.Photo
import fresence.content.v1.SectionContent
import fresence.local.v1.ContentWrite
import fresence.local.v1.Outbox
import fresence.local.v1.WantedMedia
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val start = Instant.fromEpochSeconds(1_800_000_000)
private val den = "den".encodeUtf8()
private val home = "home".encodeUtf8()
private val work = "work".encodeUtf8()

private fun copy(at: Instant, expires: Instant = start + 24.hours, deleted: Boolean = false) =
    Element(id = "photo:aa", observed_at = wireOf(at), photo = Photo(expires_at = wireOf(expires)), deleted = deleted)

private fun withdrawn(at: Instant, deleted: Boolean = false) = copy(at, expires = at, deleted = deleted)

private fun otherDevice(vararg sections: Pair<okio.ByteString, Element>) =
    listOf(sections.associate { (room, element) -> room to SectionContent(elements = listOf(element)) })

private fun wanted(observed: Instant, roomsAt: Instant? = null) =
    Outbox(media = listOf(WantedMedia("photo:aa", copy(observed), listOf(den, home, work), rooms_at = roomsAt?.let(::wireOf))))

private fun Outbox.roomsAfter(others: List<Map<okio.ByteString, SectionContent>>, conclude: (WantedMedia) -> Boolean = { false }) =
    withoutWithdrawn(others, conclude).media.flatMap { it.rooms }

class WithdrawnPostsTest {
    @Test
    fun aRoomTheOtherDeviceNeverSawThePostInIsKept() {
        val others = otherDevice(den to copy(start + 2.minutes), work to withdrawn(start + 2.minutes))

        assertEquals(listOf(den, home), wanted(start).roomsAfter(others))
    }

    @Test
    fun aPostTheOtherDeviceKeepsInNoneOfTheRoomsLeavesThemAll() {
        val others = otherDevice(den to withdrawn(start + 1.minutes))

        assertEquals(emptyList(), wanted(start).roomsAfter(others) { true })
    }

    @Test
    fun aRemovalReadBeforeTheOtherRoomsDropsOnlyItsOwnRoom() {
        val others = otherDevice(work to withdrawn(start + 1.minutes))

        assertEquals(listOf(den, home), wanted(start).roomsAfter(others))
        assertEquals(setOf("photo:aa"), wanted(start).doubtful(others))
        assertEquals(emptyList(), wanted(start).roomsAfter(others) { true })
    }

    @Test
    fun aPostTheOtherDeviceStillShowsSomewhereIsNotInDoubt() {
        val others = otherDevice(den to copy(start + 2.minutes), work to withdrawn(start + 2.minutes))

        assertEquals(emptySet(), wanted(start).doubtful(others))
        assertEquals(listOf(den, home), wanted(start).roomsAfter(others) { true })
    }

    @Test
    fun aRestampMadeAfterAWithdrawalDoesNotHideIt() {
        val others = otherDevice(den to withdrawn(start + 1.minutes))

        assertEquals(emptyList(), wanted(start + 2.minutes, roomsAt = start).roomsAfter(others) { true })
    }

    @Test
    fun aDeleteDropsAPostWhoseRoomsWereChosenLater() {
        val others = otherDevice(den to withdrawn(start + 1.minutes, deleted = true))

        assertEquals(emptyList(), wanted(start + 2.minutes, roomsAt = start + 2.minutes).roomsAfter(others))
    }

    @Test
    fun aWithdrawalOlderThanTheChoiceOfRoomsIsIgnored() {
        val others = otherDevice(den to withdrawn(start + 1.minutes))

        assertEquals(listOf(den, home, work), wanted(start + 2.minutes).roomsAfter(others))
    }

    @Test
    fun aPostPutBackWhereAnotherDeviceTookItOutIsRefusedWhenTheSectionIsTooLarge() {
        val refusal = refusalOf(ClientError.Limit("message_too_large", null))
        val logged = mapOf(RoomId(den) to SectionContent(elements = listOf(copy(start))))
        val planned = mapOf(RoomId(den) to SectionContent(elements = listOf(copy(start + 2.minutes))))
        fun refusedIn(others: List<Map<okio.ByteString, SectionContent>>) =
            wanted(start + 2.minutes).withPostsRefused(planned, logged, others, refusal).media.single().refusals.map { it.room }

        assertEquals(listOf(den), refusedIn(otherDevice(den to withdrawn(start + 1.minutes))))
        assertEquals(emptyList(), refusedIn(otherDevice(den to copy(start + 1.minutes))), "the friends still see the copy there")
        assertEquals(emptyList(), refusedIn(emptyList()))
    }

    @Test
    fun aHeldBackPostKeepsItsWrittenCopyAndTheRestOfTheSectionGoes() {
        val app = Element(id = "app", observed_at = wireOf(start))
        val logged = listOf(den, home).associate { RoomId(it) to SectionContent(elements = listOf(copy(start))) }
        val pinged = copy(start + 1.minutes)
        val planned = mapOf(RoomId(den) to SectionContent(elements = listOf(pinged)), RoomId(home) to SectionContent(elements = listOf(pinged, app)))

        assertEquals(setOf("photo:aa"), Outbox().changedPosts(planned, logged) { setOf("photo:aa") })
        assertEquals(emptySet(), Outbox().changedPosts(planned, emptyMap()) { emptySet() }, "a new post")
        assertEquals(mapOf(RoomId(home) to SectionContent(elements = listOf(copy(start), app))), planned.holdingBack(setOf("photo:aa"), logged))
        assertEquals(emptyMap(), (planned - RoomId(home)).holdingBack(setOf("photo:aa"), emptyMap()))
    }

    @Test
    fun aTakenSectionWithANewerOneQueuedOverItDoesNotCountAsPublished() {
        val app = SectionContent(elements = listOf(Element(id = "app", observed_at = wireOf(start))))
        val empty = SectionContent()
        fun row(room: okio.ByteString, section: SectionContent) = ContentWrite(room, Content(section = section).encodeByteString())
        val taken = mapOf(RoomId(den) to empty, RoomId(home) to empty)
        val box = Outbox(writes = listOf(row(den, empty), row(home, empty), row(home, app)))

        assertEquals(mapOf(RoomId(den) to empty), taken.notQueuedOver(box))
    }

    @Test
    fun anOwedRoomGetsThePublishedCopyOfAHeldBackPostAndWaitsForANewOne() {
        val section = SectionContent(elements = listOf(copy(start + 1.minutes)))
        val published = SectionContent(elements = listOf(copy(start)))
        val planned = mapOf(RoomId(den) to section, RoomId(home) to section)

        val sent = planned.holdingBack(setOf("photo:aa"), mapOf(RoomId(den) to published), owed = planned.keys)
        assertEquals(mapOf(RoomId(den) to published), sent)
    }

    @Test
    fun theRoomAPostMovedToIsWrittenBeforeTheOneItLeft() {
        val moved = mapOf(
            RoomId(den) to SectionContent(elements = listOf(withdrawn(start))),
            RoomId(work) to SectionContent(elements = listOf(copy(start))),
        )

        assertEquals(listOf(RoomId(work), RoomId(den)), moved.withdrawalsLast(emptyMap()).map { it.first })
    }

    @Test
    fun aMoveThatHasToWaitStillTakesThePostOutOfTheRoomItLeft() {
        val live = SectionContent(elements = listOf(copy(start)))
        val moved = SectionContent(elements = listOf(copy(start + 1.minutes)))
        val gone = SectionContent(elements = listOf(withdrawn(start + 1.minutes)))
        val planned = mapOf(RoomId(den) to gone, RoomId(home) to moved, RoomId(work) to moved)

        assertEquals(mapOf(RoomId(den) to gone), planned.holdingBack(setOf("photo:aa"), mapOf(RoomId(den) to live, RoomId(home) to live)))
        assertEquals(mapOf(RoomId(den) to gone), planned.holdingBack(setOf("photo:aa"), emptyMap()))
    }

    @Test
    fun aRemovalAlreadyWrittenDoesNotPutItsSectionLast() {
        val old = withdrawn(start).copy(id = "photo:old")
        val copies = SectionContent(elements = listOf(copy(start), old))
        val gone = SectionContent(elements = listOf(withdrawn(start + 1.minutes)))
        val planned = mapOf(RoomId(den) to gone, RoomId(home) to copies)

        assertEquals(listOf(RoomId(home), RoomId(den)), planned.withdrawalsLast(mapOf(RoomId(home) to SectionContent(elements = listOf(old)))).map { it.first })
    }
}
