package app.fresence.client

import app.fresence.client.crypto.wireDuration
import app.fresence.client.crypto.wireOf
import app.fresence.client.delivery.Network
import app.fresence.client.delivery.publish.withdrawnKey
import app.fresence.client.store.refusalOf
import app.fresence.model.ClientError
import app.fresence.model.Connection
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingWrite
import app.fresence.model.RoomId
import app.fresence.model.SessionState
import fresence.content.v1.AccountContent
import fresence.content.v1.AccountEntry
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.Hidden
import fresence.content.v1.Note
import fresence.content.v1.Photo
import fresence.content.v1.SectionContent
import fresence.content.v1.Sticker
import fresence.content.v1.Tombstone
import fresence.local.v1.ContentWrite
import fresence.local.v1.Outbox
import fresence.local.v1.RoomRefusal
import fresence.local.v1.WantedMedia
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class PendingTest {
    private val room = "room".encodeUtf8()
    private val box =
        Outbox(writes = listOf(ContentWrite(room, Content.ADAPTER.encodeByteString(Content(note = Note(sticker = Sticker(id = "sticker".encodeUtf8())))))))

    private val now = Instant.fromEpochSeconds(1_000)

    private fun stickerStates(halted: ClientError?): List<PendingState> {
        val rows = pendingOf(box, emptyList(), emptyList(), emptyList(), emptyList(), holds = WriteHolds(halted))
        return rows.filter { it.kind == PendingKind.Sticker }.map { it.state }
    }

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

    private val serverFull = ClientError.Limit("room_log_server_quota", null)
    private val sticker = Content(note = Note(sticker = Sticker(id = "sticker".encodeUtf8())))
    private val accountEdit = Content(account = AccountEntry(name = "main_card", content = AccountContent()))

    private fun rowOnAFullServer(content: Content, refused: ClientError? = null, halted: ClientError? = null, full: ByteString = room): PendingWrite {
        val queued = Outbox(writes = listOf(ContentWrite(room, content.encodeByteString(), refused = refused?.let(::refusalOf))))
        return pendingOf(queued, emptyList(), emptyList(), emptyList(), emptyList(), holds = WriteHolds(halted, mapOf(full to serverFull))).single()
    }

    @Test
    fun aStickerOnAFullServerSaysTheServerIsFull() {
        val row = rowOnAFullServer(sticker)
        assertEquals(PendingKind.Sticker to PendingState.Held(serverFull), row.kind to row.state)
    }

    @Test
    fun aStickerRemovalOnAFullServerSaysTheServerIsFull() {
        for (removal in listOf(Content(tombstone = Tombstone(removed = sticker)), Content(hidden = Hidden()))) {
            val row = rowOnAFullServer(removal)
            assertEquals(PendingKind.StickerRemoval to PendingState.Held(serverFull), row.kind to row.state)
        }
    }

    @Test
    fun anAccountEditOnAFullServerSaysTheServerIsFull() {
        val row = rowOnAFullServer(accountEdit)
        assertEquals(PendingKind.Account to PendingState.Held(serverFull), row.kind to row.state)
    }

    @Test
    fun aWriteThatWaitsInAnotherRoomDoesNotSayTheServerIsFull() {
        assertEquals(PendingState.Waiting, rowOnAFullServer(sticker, full = "other".encodeUtf8()).state)
    }

    @Test
    fun aRefusalForGoodThenAnOldBuildAreShownOverAFullServer() {
        val forGood = ClientError.Limit("message_too_large", null)
        val oldBuild = ClientError.UpgradeRequired("9.9")
        for (content in listOf(sticker, Content(tombstone = Tombstone(removed = sticker)), accountEdit)) {
            assertEquals(PendingState.Failed(forGood), rowOnAFullServer(content, refused = forGood, halted = oldBuild).state)
            assertEquals(PendingState.Failed(oldBuild), rowOnAFullServer(content, halted = oldBuild).state)
        }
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
        fun kinds(box: Outbox, posted: Map<RoomId, SectionContent>) = unconfirmedPostsOf(box, { held }, setOf(RoomId(a)), now, posted).map { it.kind }
        assertEquals(emptyList(), kinds(box, posted = mapOf(RoomId(a) to SectionContent(elements = listOf(newer)))))
        assertEquals(listOf(PendingKind.Notify), kinds(box.copy(writes = emptyList()), posted = emptyMap()))
        assertEquals(listOf(PendingKind.Notify), kinds(box, posted = emptyMap()))
    }

    private fun photoRows(refusals: List<RoomRefusal> = emptyList(), logged: Set<String> = emptySet()): List<Pair<PendingKind, PendingState>> {
        val rooms = listOf("room-a", "room-b").map { it.encodeUtf8() }
        val element = Element(id = "photo:m", photo = Photo(media_id = "m".encodeUtf8()))
        val box = Outbox(media = listOf(WantedMedia(key = element.id, element = element, rooms = rooms, refusals = refusals)))
        val sections = logged.associate { RoomId(it.encodeUtf8()) to SectionContent(elements = listOf(element)) }
        return unconfirmedPostsOf(box, { sections }, rooms.map(::RoomId).toSet(), now, emptyMap()).map { it.kind to it.state }
    }

    @Test
    fun aPostWithNoQueuedSectionAfterARestartOfflineIsAWaitingPhoto() {
        assertEquals(listOf(PendingKind.Photo to PendingState.Waiting), photoRows())
    }

    @Test
    fun aPostOneOfTwoRoomsHasIsAWaitingPhotoAfterARestartOffline() {
        assertEquals(listOf(PendingKind.Photo to PendingState.Waiting), photoRows(logged = setOf("room-a")))
        assertEquals(emptyList(), photoRows(logged = setOf("room-a", "room-b")))
    }

    @Test
    fun aPostPastItsTimeHasNoRow() {
        val posted = Element(
            id = "photo:m",
            photo = Photo(media_id = "m".encodeUtf8()),
            observed_at = wireOf(now - 1.hours),
            valid_for = wireDuration(1.hours),
        )
        val box = Outbox(media = listOf(WantedMedia(key = posted.id, element = posted, rooms = listOf(room))))
        fun rows(at: Instant) = unconfirmedPostsOf(box, { emptyMap() }, setOf(RoomId(room)), at, emptyMap()).map { it.state }
        assertEquals(listOf(PendingState.Waiting), rows(now - 1.seconds))
        assertEquals(emptyList(), rows(now))
    }

    @Test
    fun aRefusalForGoodInOneRoomIsShownOverAFullOtherRoom() {
        val full = ClientError.Limit("room_log_quota", null)
        val tooLarge = ClientError.Limit("message_too_large", null)
        val refusals = listOf(RoomRefusal("room-a".encodeUtf8(), refusalOf(full)), RoomRefusal("room-b".encodeUtf8(), refusalOf(tooLarge)))
        assertEquals(listOf(PendingKind.Photo to PendingState.Failed(tooLarge)), photoRows(refusals))
        assertEquals(listOf(PendingKind.Photo to PendingState.Failed(tooLarge)), photoRows(refusals.reversed()))
    }

    @Test
    fun aNewPostStillQueuedForOneOfItsRoomsIsOneWaitingPhotoAndNoChangeOfAudience() {
        val a = "room-a".encodeUtf8()
        val b = "room-b".encodeUtf8()
        val element = Element(id = "photo:m", photo = Photo(media_id = "m".encodeUtf8()))
        val section = SectionContent(elements = listOf(element))
        val queued = ContentWrite(b, Content(section = section).encodeByteString())
        val box = Outbox(writes = listOf(queued), media = listOf(WantedMedia(key = element.id, element = element, rooms = listOf(a, b))))
        val rows = unconfirmedPostsOf(box, { mapOf(RoomId(a) to section) }, setOf(RoomId(a), RoomId(b)), now, accepted = emptyMap())
        assertEquals(listOf(PendingKind.Photo to PendingState.Waiting), rows.map { it.kind to it.state })
    }

    @Test
    fun aSectionSentButNotYetEchoedCountsAsPublishedSoAMovedPostShowsItsAudienceRow() {
        val a = "room-a".encodeUtf8()
        val b = "room-b".encodeUtf8()
        val element = Element(id = "photo:m", photo = Photo(media_id = "m".encodeUtf8()))
        val sent = ContentWrite(a, Content.ADAPTER.encodeByteString(Content(section = SectionContent(elements = listOf(element)))))
        val moved = Outbox(writes = listOf(sent), media = listOf(WantedMedia(key = element.id, element = element, rooms = listOf(b))))
        val rows =
            unconfirmedPostsOf(moved, {
                emptyMap()
            }, setOf(RoomId(a), RoomId(b)), now, accepted = mapOf(RoomId(a) to SectionContent(elements = listOf(element))))
        assertEquals(listOf(PendingKind.Audience), rows.map { it.kind })
    }

    private val a = "room-a".encodeUtf8()
    private val b = "room-b".encodeUtf8()
    private val posted = Element(
        id = "photo:m",
        photo = Photo(media_id = "m".encodeUtf8(), posted_at = wireOf(now - 1.hours), expires_at = wireOf(now + 1.hours)),
        observed_at = wireOf(now - 1.hours),
        valid_for = wireDuration(2.hours),
    )
    private val notified = posted.copy(photo = posted.photo?.copy(notify_at = wireOf(now)), observed_at = wireOf(now), valid_for = wireDuration(1.hours))
    private val takenOff = posted.copy(photo = posted.photo?.copy(expires_at = wireOf(now)), observed_at = wireOf(now), valid_for = wireDuration(1.hours))

    private fun kindsOf(
        media: List<WantedMedia>,
        here: Map<ByteString, Element> = emptyMap(),
        elsewhere: Map<ByteString, Element> = emptyMap(),
    ): List<PendingKind> {
        val sections = here.entries.associate { (room, element) -> RoomId(room) to SectionContent(elements = listOf(element)) }
        val others = listOf(elsewhere.mapValues { (_, element) -> SectionContent(elements = listOf(element)) })
        return unconfirmedPostsOf(Outbox(media = media), { sections }, setOf(RoomId(a), RoomId(b)), now, emptyMap(), elsewhere = { others }).map { it.kind }
    }

    @Test
    fun aNotifyOfAPostAnotherOwnDevicePublishedIsARowOfTheNotifyAndNotOfThePhoto() {
        val wanted = listOf(WantedMedia(key = posted.id, element = notified, rooms = listOf(a), rooms_at = posted.observed_at))
        assertEquals(listOf(PendingKind.Notify), kindsOf(wanted, elsewhere = mapOf(a to posted)))
        assertEquals(emptyList(), kindsOf(wanted, here = mapOf(a to notified), elsewhere = mapOf(a to posted)))
    }

    @Test
    fun aMoveOfAPostAnotherOwnDevicePublishedIsARowOfTheAudienceUntilBothRoomsHaveIt() {
        val moved = posted.copy(observed_at = wireOf(now), valid_for = wireDuration(1.hours))
        val wanted = listOf(
            WantedMedia(key = posted.id, element = moved, rooms = listOf(b), rooms_at = moved.observed_at),
            WantedMedia(key = withdrawnKey(posted.id), element = takenOff, rooms = listOf(a)),
        )
        assertEquals(listOf(PendingKind.Audience), kindsOf(wanted, elsewhere = mapOf(a to posted)))
        assertEquals(listOf(PendingKind.Audience), kindsOf(wanted, here = mapOf(b to moved), elsewhere = mapOf(a to posted)))
        assertEquals(emptyList(), kindsOf(wanted, here = mapOf(a to takenOff, b to moved), elsewhere = mapOf(a to posted)))
    }

    @Test
    fun aRoomOrANotifyAnotherOwnDeviceAddedToThePostIsNoWaitingChangeOfThisOne() {
        val wanted = listOf(WantedMedia(key = posted.id, element = posted, rooms = listOf(a)))
        assertEquals(emptyList(), kindsOf(wanted, here = mapOf(a to posted), elsewhere = mapOf(a to notified, b to notified)))
        val pinged = listOf(WantedMedia(key = posted.id, element = notified, rooms = listOf(a), rooms_at = posted.observed_at))
        val later = notified.copy(photo = notified.photo?.copy(notify_at = wireOf(now + 1.seconds)), observed_at = wireOf(now + 1.seconds))
        assertEquals(emptyList(), kindsOf(pinged, here = mapOf(a to notified), elsewhere = mapOf(a to later)))
    }

    @Test
    fun aNotifyOfANewPostOneOfItsRoomsLacksKeepsThePhotoRow() {
        val wanted = listOf(WantedMedia(key = posted.id, element = notified, rooms = listOf(a, b), rooms_at = posted.observed_at))
        assertEquals(listOf(PendingKind.Photo, PendingKind.Notify), kindsOf(wanted, here = mapOf(a to posted)))
        assertEquals(listOf(PendingKind.Photo), kindsOf(wanted, here = mapOf(a to notified)))
    }

    @Test
    fun aPostNotifiedUnderAClockThatWentBackHasNoRowOnceThePhotoIsGone() {
        val expired = notified.copy(photo = notified.photo?.copy(expires_at = wireOf(now)))
        assertEquals(emptyList(), kindsOf(listOf(WantedMedia(key = posted.id, element = expired, rooms = listOf(a)))))
    }

    @Test
    fun aRefusedNotifyOfAPostFriendsHaveFromAnotherOwnDeviceIsNoFailedPhoto() {
        val refusal = RoomRefusal(a, refusalOf(ClientError.Limit("message_too_large", null)))
        val wanted = WantedMedia(key = posted.id, element = notified, rooms = listOf(a), rooms_at = posted.observed_at, refusals = listOf(refusal))
        assertEquals(listOf(PendingKind.Notify), kindsOf(listOf(wanted), elsewhere = mapOf(a to posted)))
        assertEquals(listOf(PendingKind.Photo), kindsOf(listOf(wanted)))
    }

    @Test
    fun aRoomAnotherOwnDeviceTookThePostOutOfIsNoWaitingChangeOfThisOne() {
        val here = mapOf(a to posted, b to posted)
        val both = WantedMedia(key = posted.id, element = posted, rooms = listOf(a, b))
        assertEquals(emptyList(), kindsOf(listOf(both), here = here, elsewhere = mapOf(a to takenOff)))
        assertEquals(emptyList(), kindsOf(listOf(both.copy(rooms = listOf(b))), here = here, elsewhere = mapOf(a to takenOff)))
    }

    @Test
    fun aPostPutBackIntoARoomAnotherOwnDeviceTookItOutOfWaitsUntilTheRoomHasIt() {
        val putBack = posted.copy(observed_at = wireOf(now + 1.seconds))
        val wanted = listOf(WantedMedia(key = posted.id, element = putBack, rooms = listOf(a, b), rooms_at = putBack.observed_at))
        val here = mapOf(a to posted, b to posted)
        assertEquals(listOf(PendingKind.Audience), kindsOf(wanted, here = here, elsewhere = mapOf(a to takenOff)))
        assertEquals(emptyList(), kindsOf(wanted, here = here + (a to putBack), elsewhere = mapOf(a to takenOff)))
    }
}
