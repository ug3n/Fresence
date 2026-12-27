package app.fresence.client.delivery

import app.fresence.client.crypto.wireOf
import fresence.content.v1.Element
import fresence.content.v1.Photo
import fresence.content.v1.SectionContent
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

private fun Outbox.roomsAfter(others: List<Map<okio.ByteString, SectionContent>>) = withoutWithdrawn(others).media.flatMap { it.rooms }

class WithdrawnPostsTest {
    @Test
    fun aRoomTheOtherDeviceNeverSawThePostInIsKept() {
        val others = otherDevice(den to copy(start + 2.minutes), work to withdrawn(start + 2.minutes))

        assertEquals(listOf(den, home), wanted(start).roomsAfter(others))
    }

    @Test
    fun aPostTheOtherDeviceKeepsInNoneOfTheRoomsLeavesThemAll() {
        val others = otherDevice(den to withdrawn(start + 1.minutes))

        assertEquals(emptyList(), wanted(start).roomsAfter(others))
    }

    @Test
    fun aRestampMadeAfterAWithdrawalDoesNotHideIt() {
        val others = otherDevice(den to withdrawn(start + 1.minutes))

        assertEquals(emptyList(), wanted(start + 2.minutes, roomsAt = start).roomsAfter(others))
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
}
