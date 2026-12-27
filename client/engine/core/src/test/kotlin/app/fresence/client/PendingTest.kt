package app.fresence.client

import app.fresence.client.delivery.Network
import app.fresence.model.ClientError
import app.fresence.model.Connection
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.RoomId
import app.fresence.model.SessionState
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.Note
import fresence.content.v1.Photo
import fresence.content.v1.SectionContent
import fresence.content.v1.Sticker
import fresence.content.v1.Tombstone
import fresence.local.v1.ContentWrite
import fresence.local.v1.Outbox
import fresence.local.v1.WantedMedia
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PendingTest {
    private val room = "room".encodeUtf8()
    private val box =
        Outbox(writes = listOf(ContentWrite(room, Content.ADAPTER.encodeByteString(Content(note = Note(sticker = Sticker(id = "sticker".encodeUtf8())))))))

    private fun stickerStates(halted: ClientError?) =
        pendingOf(box, emptyList(), emptyList(), emptyList(), emptyList(), halted = halted).filter { it.kind == PendingKind.Sticker }.map { it.state }

    @Test
    fun aServerThatAnswersIsNotCalledNoInternetWhateverTheSystemSays() {
        val noNetwork = Network(available = false, metered = false)
        assertEquals(Connection.Connected, connectionOf(noNetwork, SessionState.Online, streamUp = true))
        assertEquals(Connection.NoNetwork, connectionOf(noNetwork, SessionState.Online, streamUp = false))
    }

    @Test
    fun aStickerWriteWaitsWhileTheSessionRuns() {
        assertEquals(listOf<PendingState>(PendingState.Waiting), stickerStates(null))
    }

    @Test
    fun aSecondCancelOnAStaleStickerRowDoesNotReachTheQueuedRemoval() {
        val put = box.writes.single()
        val removal = put.copy(content = Content(tombstone = Tombstone(removed = Content.ADAPTER.decode(put.content))).encodeByteString())
        val stale = pendingOf(box, emptyList(), emptyList(), emptyList(), emptyList()).single()

        assertTrue(isShownAs(put, stale))
        assertFalse(isShownAs(removal, stale))
    }

    @Test
    fun aStickerWriteThatCannotBeSentUntilTheBuildIsUpgradedIsFailed() {
        val halted = ClientError.UpgradeRequired("9.9")
        assertEquals(listOf<PendingState>(PendingState.Failed(halted)), stickerStates(halted))
    }

    @Test
    fun aDeletionWrittenAgainForAnAddedDeviceIsNoPendingRemoval() {
        val note = Content(note = Note(sticker = Sticker(id = "sticker".encodeUtf8())))
        val removal = Content(tombstone = Tombstone(removed = note))
        fun pending(content: Content): List<PendingKind> {
            val queued = Outbox(writes = listOf(ContentWrite(room, content.encodeByteString())))
            return pendingOf(queued, emptyList(), emptyList(), emptyList(), emptyList()).map { it.kind }
        }

        assertEquals(listOf(PendingKind.StickerRemoval), pending(removal))
        assertEquals(emptyList(), pending(removal.copy(repeats_seq = 2)))
    }

    @Test
    fun aQueuedSectionOfARoomStandsInForTheLogsSectionWhenItAlreadyCarriesTheWantedNotify() {
        val a = "room-a".encodeUtf8()
        val older = Element(id = "photo:m", photo = Photo(media_id = "m".encodeUtf8(), notify_at = java.time.Instant.ofEpochSecond(100)))
        val newer = older.copy(photo = older.photo?.copy(notify_at = java.time.Instant.ofEpochSecond(200)))
        val queued = ContentWrite(a, Content.ADAPTER.encodeByteString(Content(section = SectionContent(elements = listOf(newer)))))
        val box = Outbox(writes = listOf(queued), media = listOf(WantedMedia(key = older.id, element = newer, rooms = listOf(a))))
        val held = mapOf(RoomId(a) to SectionContent(elements = listOf(older)))
        assertEquals(emptyList(), unconfirmedPostsOf(box, { held }, setOf(RoomId(a))).map { it.kind })
        assertEquals(listOf(PendingKind.Notify), unconfirmedPostsOf(box.copy(writes = emptyList()), { held }, setOf(RoomId(a))).map { it.kind })
    }

    @Test
    fun aSectionSentButNotYetEchoedCountsAsPublishedSoAMovedPostShowsItsAudienceRow() {
        val a = "room-a".encodeUtf8()
        val b = "room-b".encodeUtf8()
        val element = Element(id = "photo:m", photo = Photo(media_id = "m".encodeUtf8()))
        val sent = ContentWrite(a, Content.ADAPTER.encodeByteString(Content(section = SectionContent(elements = listOf(element)))))
        val moved = Outbox(writes = listOf(sent), media = listOf(WantedMedia(key = element.id, element = element, rooms = listOf(b))))
        val rows = unconfirmedPostsOf(moved, { emptyMap() }, setOf(RoomId(a), RoomId(b)))
        assertEquals(listOf(PendingKind.Audience), rows.map { it.kind })
    }
}
