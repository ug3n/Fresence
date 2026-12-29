package app.fresence.ui.media.capture

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.media.MAX_POSTS
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.ClipResult
import app.fresence.ui.platform.DetachedClip
import app.fresence.ui.platform.StillShot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class CaptureShotsTest : MainClockTest() {
    private val clock = DemoClock()
    private val sample = SampleAgent(clock)
    private val postGate = CompletableDeferred<Unit>()
    private var postWaits = false
    private var takeBackFails = false
    private var roomsFail = false

    private val agent = object : Agent by sample {
        override suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId {
            if (postWaits) postGate.await()
            return sample.post(file, kind, rooms, ttl, notify)
        }

        override suspend fun takeBackUpload(id: UploadId) = if (takeBackFails) throw ClientError.Offline else sample.takeBackUpload(id)

        override suspend fun setMediaRooms(media: MediaId, rooms: Set<RoomId>) =
            if (roomsFail) throw ClientError.Offline else sample.setMediaRooms(media, rooms)
    }

    private class Clip : DetachedClip {
        val ready = CompletableDeferred<Unit>()
        var fails = false
        var deliveries = 0
        var discards = 0

        override suspend fun finish(): ClipResult<String> {
            ready.await()
            return if (fails) ClipResult.Failed else ClipResult.Done("/tmp/clip.mp4")
        }

        override suspend fun delivered() {
            deliveries++
        }

        override suspend fun discard() {
            discards++
        }
    }

    private val myPosts get() = sample.model.value.let { model ->
        model.media.items.values.flatten().filter { it.owner == model.me?.account }.map { it.ref.id }.toSet()
    }

    private fun TestScope.shots() = closing(CaptureShots(agent, clock)).also { runCurrent() }

    private fun finished() = Clip().apply { ready.complete(Unit) }

    private fun CaptureShots.take(clip: Clip) = add(ClipShot(clip), Sample.friends, cover = null)

    private fun CaptureShots.phase(key: ShotKey) = ui.shots.first { it.key == key }.phase

    @Test
    fun aShotIsShownAtOnceAndTheNextOneNeedsNoWait() = runTestOnMain {
        val shots = shots()
        val first = shots.take(Clip())
        val second = shots.take(Clip())
        runCurrent()
        assertEquals(listOf(second, first), shots.ui.shots.map { it.key })
        assertEquals(ShotPhase.Finishing, shots.phase(second))
    }

    @Test
    fun aFinishedClipIsPostedToTheOpenRoomAndItsFilesAreLetGo() = runTestOnMain {
        val shots = shots()
        val before = myPosts
        val clip = finished()
        val key = shots.take(clip)
        runCurrent()
        val media = assertIs<ShotPhase.Posted>(shots.phase(key)).media
        assertEquals(setOf(media), myPosts - before)
        assertEquals(1, clip.deliveries)
        assertEquals(before.size + 1, shots.ui.items.size, "a posted shot is listed once")
    }

    @Test
    fun aPhotoWaitingToBeSentKeepsItsFileUntilTheShotIsLeftBehind() = runTestOnMain {
        val shots = shots()
        val deleted = mutableListOf<String>()
        sample.uploadsHeld = true
        shots.add(PhotoShot(StillShot("/tmp/photo.jpg"), deleted::add), Sample.friends, cover = null)
        runCurrent()
        assertEquals(emptyList(), deleted)

        sample.uploadsHeld = false
        runCurrent()
        shots.endVisit()
        runCurrent()
        assertEquals(listOf("/tmp/photo.jpg"), deleted)
    }

    @Test
    fun undoOfAQueuedClipLetsItsFileGo() = runTestOnMain {
        val shots = shots()
        sample.uploadsHeld = true
        val clip = finished()
        val key = shots.take(clip)
        runCurrent()
        shots.undo(key)
        runCurrent()
        assertEquals(1, clip.discards)
    }

    @Test
    fun undoBeforeTheClipIsFinishedSendsNothing() = runTestOnMain {
        val shots = shots()
        val before = myPosts
        val clip = Clip()
        shots.undo(shots.take(clip))
        clip.ready.complete(Unit)
        runCurrent()
        assertEquals(before, myPosts)
        assertEquals(1, clip.discards)
        assertTrue(shots.ui.shots.isEmpty())
    }

    @Test
    fun undoWhileTheUploadIsBeingQueuedLeavesNoPost() = runTestOnMain {
        val shots = shots()
        val before = myPosts
        postWaits = true
        val key = shots.take(finished())
        runCurrent()
        shots.undo(key)
        runCurrent()
        postGate.complete(Unit)
        runCurrent()
        assertEquals(before, myPosts)
        assertTrue(shots.ui.shots.isEmpty())
    }

    @Test
    fun undoOfAQueuedUploadAndOfAPostRemovesBoth() = runTestOnMain {
        val shots = shots()
        val before = myPosts
        val untouched = shots.ui.count
        val posted = shots.take(finished())
        runCurrent()
        sample.uploadsHeld = true
        val queued = shots.take(finished())
        runCurrent()
        assertEquals(ShotPhase.Waiting, shots.phase(queued))
        shots.undo(queued)
        shots.undo(posted)
        sample.uploadsHeld = false
        runCurrent()
        assertEquals(before, myPosts)
        assertEquals(untouched, shots.ui.count)
    }

    @Test
    fun aRefusedUndoBringsTheShotBackWithTheReason() = runTestOnMain {
        val shots = shots()
        val key = shots.take(finished())
        runCurrent()
        takeBackFails = true
        shots.undo(key)
        runCurrent()
        val shot = shots.ui.shots.single()
        assertEquals(key, shot.key)
        assertEquals(ClientError.Offline, shot.refusal)
        assertIs<ShotPhase.Posted>(shot.phase)

        takeBackFails = false
        shots.undo(key)
        runCurrent()
        assertTrue(shots.ui.shots.isEmpty())
    }

    @Test
    fun aClipThatCouldNotBeFinishedIsRetriedFromItsParts() = runTestOnMain {
        val shots = shots()
        val clip = finished().apply { fails = true }
        val key = shots.take(clip)
        runCurrent()
        assertIs<ShotPhase.Failed>(shots.phase(key))
        assertEquals(0, clip.discards)

        shots.endVisit()
        runCurrent()
        assertEquals(key, shots.ui.shots.single().key, "only this list knows the clip")

        clip.fails = false
        shots.retry(key)
        runCurrent()
        assertEquals(1, clip.deliveries)
    }

    @Test
    fun aRefusedUploadIsRetried() = runTestOnMain {
        val shots = shots()
        sample.uploadRefusal = ClientError.Limit("posts", retryAfter = null)
        val key = shots.take(finished())
        runCurrent()
        assertIs<ShotPhase.Failed>(shots.phase(key))
        sample.uploadRefusal = null
        shots.retry(key)
        runCurrent()
        assertEquals(ShotPhase.Waiting, shots.phase(key))
    }

    @Test
    fun aFailedClipDoesNotHoldBackTheNextOne() = runTestOnMain {
        val shots = shots()
        shots.take(finished().apply { fails = true })
        val next = shots.take(finished())
        runCurrent()
        assertIs<ShotPhase.Posted>(shots.phase(next))
    }

    @Test
    fun shotsOnTheirWayCountTowardsTheLimitAndUndoFreesAPlace() = runTestOnMain {
        val shots = shots()
        val keys = List(MAX_POSTS - shots.ui.count) { shots.take(Clip()) }
        runCurrent()
        assertTrue(shots.ui.full)
        shots.undo(keys.last())
        runCurrent()
        assertEquals(MAX_POSTS - 1, shots.ui.count)
    }

    @Test
    fun aPostIsNotCountedTwiceWhileItLands() = runTestOnMain {
        val shots = shots()
        val before = shots.ui.count
        sample.uploadsHeld = true
        shots.take(finished())
        runCurrent()
        assertEquals(before + 1, shots.ui.count)
        sample.uploadsHeld = false
        runCurrent()
        assertEquals(before + 1, shots.ui.count)
    }

    @Test
    fun roomsAddedBeforeTheUploadEndedAreAppliedToThePost() = runTestOnMain {
        val shots = shots()
        val both = setOf(Sample.friends, Sample.weekend)
        sample.uploadsHeld = true
        val key = shots.take(finished())
        runCurrent()
        shots.setRooms(key, both)
        sample.uploadsHeld = false
        runCurrent()
        val media = assertIs<ShotPhase.Posted>(shots.phase(key)).media
        assertEquals(both, sample.model.value.media.items.filterValues { items -> items.any { it.ref.id == media } }.keys)
    }

    @Test
    fun refusedRoomsGoBackToWhereThePostIs() = runTestOnMain {
        val shots = shots()
        val key = shots.take(finished())
        runCurrent()
        roomsFail = true
        shots.setRooms(key, setOf(Sample.friends, Sample.weekend))
        runCurrent()
        val shot = shots.ui.shots.single()
        assertEquals(setOf(Sample.friends), shot.rooms)
        assertEquals(ClientError.Offline, shot.refusal)
    }

    @Test
    fun aPostDeletedElsewhereLeavesTheList() = runTestOnMain {
        val shots = shots()
        val key = shots.take(finished())
        runCurrent()
        sample.deleteMedia(assertIs<ShotPhase.Posted>(shots.phase(key)).media)
        runCurrent()
        assertTrue(shots.ui.shots.isEmpty())
        advanceTimeBy(5.seconds)
        assertTrue(shots.ui.shots.isEmpty())
    }

    @Test
    fun afterTheVisitTheSamePostStaysInTheStripWithoutUndo() = runTestOnMain {
        val shots = shots()
        val key = shots.take(finished())
        runCurrent()
        val media = assertIs<ShotPhase.Posted>(shots.phase(key)).media
        assertEquals(key, shots.ui.undoable?.key)
        shots.endVisit()
        runCurrent()
        assertNull(shots.ui.undoable)
        assertEquals(1, shots.ui.items.count { it is StripItem.Post && it.ref.id == media })
    }

    @Test
    fun aShotThatPostsWhileOpenOnTheShotPageKeepsItsPlace() = runTestOnMain {
        val shots = shots()
        sample.uploadsHeld = true
        val key = shots.take(finished())
        runCurrent()
        shots.endVisit()
        sample.uploadsHeld = false
        runCurrent()
        assertIs<StripItem.Post>(shots.ui.items.first())
        assertEquals(key, shots.ui.items.first().id)

        shots.undo(shots.take(Clip()))
        runCurrent()
        assertEquals(key, shots.ui.items.first().id)
    }

    @Test
    fun aShotTakenBeforeLeavingIsStillSent() = runTestOnMain {
        val shots = shots()
        val before = myPosts
        val clip = Clip()
        shots.take(clip)
        runCurrent()
        shots.endVisit()
        clip.ready.complete(Unit)
        runCurrent()
        assertEquals(before.size + 1, myPosts.size)
        assertTrue(shots.ui.shots.isEmpty())
    }
}
