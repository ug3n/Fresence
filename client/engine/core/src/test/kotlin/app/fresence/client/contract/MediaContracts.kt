package app.fresence.client.contract

import app.fresence.client.awaitModel
import app.fresence.model.ClientError
import app.fresence.model.CropRect
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.MediaRef
import app.fresence.model.REASON_ROOM_NOT_FOUND
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.model.avatarIn
import app.fresence.model.avatarOf
import okio.ByteString
import okio.ByteString.Companion.toByteString
import okio.buffer
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private val SHORT_LIFE = 4.seconds

abstract class AvatarEditingContract : ContractBase() {
    private val image: ByteString = checkNotNull(javaClass.getResource("/photos/avatar.webp")).readBytes().toByteString()

    @Test
    @Covers("setAvatar")
    fun aMainAvatarShowsInTheAccountContent() = contract {
        signUp()

        setAvatar(null, image)

        awaitModel(SLOW) { it.me?.content?.avatarIn() == image }
    }

    @Test
    @Covers("setAvatar")
    fun aRoomAvatarShowsForThatRoomOnly() = contract {
        signUp()
        val room = roomNamed("Home")
        val other = roomNamed("Work")

        setAvatar(room, image)

        val content = awaitModel(SLOW) { it.me?.content?.avatarIn(room) == image }.me?.content
        assertEquals(0, content?.avatarIn(other)?.size)
    }

    @Test
    @Covers("setAvatar")
    fun anEmptyImageRemovesTheAvatar() = contract {
        signUp()
        setAvatar(null, image)
        awaitModel(SLOW) { it.me?.content?.avatarIn() == image }

        setAvatar(null, ByteString.EMPTY)

        awaitModel(SLOW) { it.me?.content?.avatarIn()?.size == 0 }
    }

    @Test
    @Covers("setAvatar")
    fun bytesThatAreNotAnImageAreRejectedAndTheAvatarStays() = contract {
        signUp()
        setAvatar(null, image)
        awaitModel(SLOW) { it.me?.content?.avatarIn() == image }

        assertFailsWith<ClientError.Failed> { setAvatar(null, "not an image".encodeToByteArray().toByteString()) }

        assertEquals(image, model.value.me?.content?.avatarIn())
    }

    @Test
    @Covers("avatarPreview")
    fun thePreviewOfAPickedPhotoHasBytes() = contract {
        signUp()

        assertTrue(avatarPreview(jpegFile().path).isNotEmpty())
    }

    @Test
    @Covers("avatar")
    fun theCroppedAvatarIsOneThatSetAvatarAccepts() = contract {
        signUp()

        val bytes = avatar(jpegFile().path, CropRect(0, 0, 480)).toByteString()

        assertNotNull(avatarOf(bytes))
        setAvatar(null, bytes)
        awaitModel(SLOW) { it.me?.content?.avatarIn() == bytes }
    }
}

abstract class MediaPostingContract : ContractBase() {
    private fun unknownMedia() = MediaId(Random(5).nextBytes(32).toByteString())

    @Test
    @Covers("post")
    fun aPostedPhotoShowsInTheRoomAndLastsAsLongAsAsked() = contract {
        signUp()
        val room = roomNamed("Home")
        val ttl = 2.hours

        val item = photo(room, ttl)

        assertEquals(MediaKind.KIND_PHOTO, item.ref.kind)
        val lasts = item.expiresAt - assertNotNull(item.postedAt)
        assertTrue((lasts - ttl).absoluteValue < 2.seconds, "a post for $ttl lasts $lasts")
    }

    @Test
    @Covers("post")
    fun aPostGoesAwayWhenItsTimeIsUp() = contract {
        signUp()
        val room = roomNamed("Home")
        photo(room, SHORT_LIFE)

        timePasses(SHORT_LIFE)

        awaitModel(SLOW) { it.ownPosts(room).isEmpty() }
    }

    @Test
    @Covers("post")
    fun aPostWithoutRoomsOrWithoutLifetimeIsRejected() = contract {
        signUp()
        val room = roomNamed("Home")
        val file = jpegFile()

        assertFailsWith<ClientError.Failed> { post(file, MediaKind.KIND_PHOTO, emptySet(), 1.hours, notify = false) }
        assertFailsWith<ClientError.Failed> { post(file, MediaKind.KIND_PHOTO, setOf(room), Duration.ZERO, notify = false) }

        assertTrue(model.value.media.items.values.all { it.isEmpty() })
    }

    @Test
    @Covers("post")
    fun aPostToARoomTheUserIsNotInIsNotFound() = contract {
        signUp()
        roomNamed("Home")

        val refusal = assertFailsWith<ClientError.NotFound> {
            post(jpegFile(), MediaKind.KIND_PHOTO, setOf(RoomId(Random(9).nextBytes(32).toByteString())), 1.hours, notify = false)
        }
        assertEquals(REASON_ROOM_NOT_FOUND, refusal.reason)
    }

    @Test
    @Covers("deleteMedia")
    fun deletingAPostRemovesOnlyThatPost() = contract {
        signUp()
        val room = roomNamed("Home")
        val kept = photo(room, 1.hours)
        val doomed = photo(room, 1.hours)

        deleteMedia(doomed.ref.id)

        val ids = awaitModel(SLOW) { m -> m.ownPosts(room).none { it.ref.id == doomed.ref.id } }.ownPosts(room).map { it.ref.id }
        assertEquals(listOf(kept.ref.id), ids)
    }

    @Test
    @Covers("deleteMedia")
    fun deletingAnUnknownPostIsNotFound() = contract {
        signUp()
        roomNamed("Home")

        assertFailsWith<ClientError.NotFound> { deleteMedia(unknownMedia()) }
    }

    @Test
    @Covers("post", "cancelUpload")
    fun aCancelledPendingUploadIsNeverPublished() = sceneCase {
        val before = recipientMedia { true }
        val ownBefore = me.model.value.ownPosts(room).map { it.ref.id }
        world.holdUploads(true)
        try {
            val id = me.post(jpegFile(), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
            me.awaitModel(SLOW) { m -> m.media.uploads.any { it.id == id } }
            assertEquals(ownBefore, me.model.value.ownPosts(room).map { it.ref.id }, "a held upload shows as a post")

            me.cancelUpload(id)

            me.awaitModel(SLOW) { m -> m.media.uploads.none { it.id == id } }
        } finally {
            world.holdUploads(false)
        }
        val marker = me.photo(room, 1.hours)
        val seen = recipientMedia { marker.ref.id in it }
        assertEquals(setOf(marker.ref.id), seen - before)
        assertEquals((ownBefore + marker.ref.id).toSet(), me.model.value.ownPosts(room).map { it.ref.id }.toSet())
    }

    @Test
    @Covers("postHeld", "releaseUpload")
    fun aHeldPostGoesOutOnlyWhenReleased() = contract {
        signUp()
        val room = roomNamed("Home")

        val id = postHeld(jpegFile(), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        val later = photo(room, 1.hours)

        assertEquals(listOf(later.ref.id), model.value.ownPosts(room).map { it.ref.id })
        assertTrue(model.value.media.uploads.none { it.id == id })

        releaseUpload(id)

        awaitModel(SLOW) { it.ownPosts(room).size == 2 }
    }

    @Test
    @Covers("postHeld", "sendTrimmed")
    fun aHeldClipSentTrimmedIsPostedOnce() = contract {
        signUp()
        val room = roomNamed("Home")
        val id = postHeld(jpegFile(), MediaKind.KIND_CLIP, setOf(room), 1.hours, notify = false)

        sendTrimmed(id, 1.seconds, 3.seconds, muted = false)

        val posted = awaitModel(SLOW) { it.ownPosts(room).isNotEmpty() && it.media.uploads.isEmpty() }
        assertEquals(posted.media.postIds[id], posted.ownPosts(room).single().ref.id)
    }

    @Test
    @Covers("postHeld", "releaseUpload", "cancelUpload", "takeBackUpload")
    fun aDroppedHeldPostIsNeverPublished() = contract {
        signUp()
        val room = roomNamed("Home")
        val cancelled = postHeld(jpegFile(), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        val takenBack = postHeld(jpegFile(), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)

        cancelUpload(cancelled)
        takeBackUpload(takenBack)
        releaseUpload(cancelled)
        releaseUpload(takenBack)
        val marker = photo(room, 1.hours)

        assertEquals(listOf(marker.ref.id), model.value.ownPosts(room).map { it.ref.id })
        assertTrue(model.value.media.uploads.isEmpty())
    }

    @Test
    @Covers("post", "cancelUpload")
    fun cancellingACompletedUploadKeepsThePost() = contract {
        signUp()
        val room = roomNamed("Home")
        val id = post(jpegFile(), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        val item = awaitModel(SLOW) { m -> m.ownPosts(room).size == 1 && m.media.uploads.none { it.id == id } }.ownPosts(room).single()

        cancelUpload(id)

        assertEquals(listOf(item.ref.id), model.value.ownPosts(room).map { it.ref.id })
    }

    @Test
    @Covers("cancelUpload")
    fun cancellingAnUploadThatIsNotThereChangesNothing() = contract {
        signUp()
        val before = model.value.media.uploads

        cancelUpload(UploadId("no-such-upload"))

        assertEquals(before, model.value.media.uploads)
    }

    @Test
    @Covers("post", "takeBackUpload")
    fun takingBackACompletedUploadRemovesThePostOnce() = contract {
        signUp()
        val room = roomNamed("Home")
        val id = post(jpegFile(), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        awaitModel(SLOW) { m -> m.ownPosts(room).size == 1 && m.media.uploads.none { it.id == id } }

        takeBackUpload(id)
        awaitModel(SLOW) { m -> m.ownPosts(room).isEmpty() }
        takeBackUpload(id)

        assertEquals(emptyList(), model.value.ownPosts(room))
    }

    @Test
    @Covers("post", "notifyUpload")
    fun notifyingByAnUploadMarksItsPostAsNotified() = contract {
        signUp()
        val room = roomNamed("Home")
        val id = post(jpegFile(), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        awaitModel(SLOW) { m -> m.ownPosts(room).size == 1 && m.media.uploads.none { it.id == id } }

        notifyUpload(id)

        awaitModel(SLOW) { m -> m.ownPosts(room).single().notifyAt != null }
    }

    @Test
    @Covers("retryUpload")
    fun retryingAnUploadThatIsNotThereChangesNothing() = contract {
        signUp()
        val before = model.value.media.uploads

        retryUpload(UploadId("no-such-upload"))

        assertEquals(before, model.value.media.uploads)
    }

    @Test
    @Covers("setMediaRooms")
    fun aPostMovedToAnotherRoomLeavesTheFirstAndShowsInTheSecond() = contract {
        signUp()
        val home = roomNamed("Home")
        val work = roomNamed("Work")
        val item = photo(home, 1.hours)

        setMediaRooms(item.ref.id, setOf(work))

        val model = awaitModel(SLOW) { m -> m.ownPosts(work).isNotEmpty() && m.ownPosts(home).isEmpty() }
        assertEquals(1, model.ownPosts(work).size)
    }

    @Test
    @Covers("setMediaRooms")
    fun aPostWithNoRoomsLeftIsDeleted() = contract {
        signUp()
        val room = roomNamed("Home")
        val item = photo(room, 1.hours)

        setMediaRooms(item.ref.id, emptySet())

        awaitModel(SLOW) { it.ownPosts(room).isEmpty() }
    }

    @Test
    @Covers("setMediaRooms")
    fun movingAPostToARoomTheUserIsNotInOrMovingAnUnknownPostIsNotFound() = contract {
        signUp()
        val room = roomNamed("Home")
        val item = photo(room, 1.hours)

        assertFailsWith<ClientError.NotFound> { setMediaRooms(item.ref.id, setOf(RoomId(Random(8).nextBytes(32).toByteString()))) }
        assertFailsWith<ClientError.NotFound> { setMediaRooms(unknownMedia(), setOf(room)) }

        assertEquals(listOf(item.ref.id), model.value.ownPosts(room).map { it.ref.id })
    }

    @Test
    @Covers("openMedia")
    fun anOwnPostOpensToItsBytes() = contract {
        signUp()
        val room = roomNamed("Home")
        val item = photo(room, 1.hours)

        val bytes = openMedia(item.ref).source.buffer().readByteArray()

        assertTrue(bytes.isNotEmpty())
    }

    @Test
    @Covers("openMedia")
    fun anUnknownPostDoesNotOpen() = contract {
        signUp()

        assertFailsWith<ClientError.NotFound> { openMedia(MediaRef(unknownMedia(), MediaKind.KIND_PHOTO, ByteString.EMPTY)) }
    }

    @Test
    @Covers("mediaOnScreen")
    fun aPostOnScreenGetsALocalFile() = contract {
        signUp()
        val room = roomNamed("Home")
        val item = photo(room, 1.hours)

        mediaOnScreen(setOf(item.ref.id))

        awaitModel(SLOW) { item.ref.id in it.media.files }
    }
}
