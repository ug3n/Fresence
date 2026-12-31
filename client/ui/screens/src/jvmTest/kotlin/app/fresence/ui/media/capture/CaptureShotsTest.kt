package app.fresence.ui.media.capture

import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.REASON_ROOM_NOT_FOUND
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.model.UploadView
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.media.CATCH_UP
import app.fresence.ui.media.MAX_POSTS
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.ClipResult
import app.fresence.ui.platform.DetachedClip
import app.fresence.ui.platform.StillShot
import app.fresence.ui.platform.VideoFile
import fresence.media.v1.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
    private var postFailure: ClientError? = null
    private var takeBackFails = false
    private var roomsFail = false

    private var holdFails = false
    private var cutFails = false
    private val cuts = mutableListOf<ClipCut>()
    private val held = mutableSetOf<UploadId>()
    private val maker = Maker()

    private val agent = object : Agent by sample {
        override suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId {
            if (postWaits) postGate.await()
            postFailure?.let { throw it }
            return sample.post(file, kind, rooms, ttl, notify)
        }

        override suspend fun postHeld(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId {
            if (holdFails) throw ClientError.Offline
            return sample.postHeld(file, kind, rooms, ttl, notify).also { held += it }
        }

        override suspend fun releaseUpload(id: UploadId) {
            held -= id
            sample.releaseUpload(id)
        }

        override suspend fun sendTrimmed(id: UploadId, start: Duration, end: Duration, muted: Boolean) {
            if (cutFails) throw ClientError.Offline
            held -= id
            cuts += ClipCut(start, end, muted)
            sample.sendTrimmed(id, start, end, muted)
        }

        override suspend fun cancelUpload(id: UploadId) {
            held -= id
            sample.cancelUpload(id)
        }

        override suspend fun takeBackUpload(id: UploadId) {
            if (takeBackFails) throw ClientError.Offline
            held -= id
            sample.takeBackUpload(id)
        }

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

    private class Maker : ClipMaker {
        override suspend fun open(file: String) = VideoFile(file, 5.seconds, 720, 720)

        override fun frames(file: String, times: List<Duration>, side: Int) = emptyFlow<ImageBitmap?>()

        override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T =
            error("the core makes the cut")
    }

    private fun TestScope.editing(shots: CaptureShots, clip: Clip = finished()): ShotKey {
        val key = shots.take(clip)
        runCurrent()
        shots.edit(key, maker)
        runCurrent()
        return key
    }

    private fun CaptureShots.trim() = ui.editing!!.editor.let { it.edits = it.edits.toggleSound() }

    @Test
    fun editTakesAPostBackAndKeepsItsFileAndPlace() = runTestOnMain {
        val shots = shots()
        val before = myPosts
        val count = shots.ui.count
        val clip = finished()
        val older = shots.take(clip)
        val newer = shots.take(finished())
        runCurrent()
        shots.edit(older, maker)
        runCurrent()
        assertEquals(older, shots.ui.editing?.key)
        assertEquals(ShotPhase.Editing, shots.phase(older))
        assertEquals(listOf(newer, older), shots.ui.shots.map { it.key })
        assertEquals(1, (myPosts - before).size, "only the newer clip stays posted")
        assertEquals(count + 2, shots.ui.count)
        assertEquals(1, held.size)
        assertEquals(0, clip.discards)
    }

    @Test
    fun editOfAQueuedClipHoldsItInsteadOfSendingIt() = runTestOnMain {
        val shots = shots()
        val before = myPosts
        sample.uploadsHeld = true
        val key = editing(shots)
        sample.uploadsHeld = false
        runCurrent()
        assertEquals(before, myPosts)
        assertEquals(ShotPhase.Editing, shots.phase(key))
    }

    @Test
    fun editTappedBeforeTheClipIsFinishedOpensOnceItIsQueued() = runTestOnMain {
        val shots = shots()
        val clip = Clip()
        val key = shots.take(clip)
        shots.edit(key, maker)
        runCurrent()
        assertNull(shots.ui.editing)
        clip.ready.complete(Unit)
        runCurrent()
        assertEquals(key, shots.ui.editing?.key)
    }

    @Test
    fun backFromTheEditorSendsTheClipAsItWas() = runTestOnMain {
        val shots = shots()
        val before = myPosts
        val key = editing(shots)
        assertTrue(shots.keepEdit())
        runCurrent()
        assertNull(shots.ui.editing)
        assertIs<ShotPhase.Posted>(shots.phase(key))
        assertEquals(1, (myPosts - before).size)
        assertTrue(held.isEmpty())
    }

    @Test
    fun sendWithAnUnchangedCutExportsNothing() = runTestOnMain {
        val shots = shots()
        val key = editing(shots)
        shots.sendEdit()
        runCurrent()
        assertTrue(cuts.isEmpty())
        assertIs<ShotPhase.Posted>(shots.phase(key))
        assertTrue(held.isEmpty())
    }

    @Test
    fun sendWithAChangedCutHandsTheCutToTheHeldPost() = runTestOnMain {
        val shots = shots()
        val before = myPosts
        val clip = finished()
        val key = editing(shots, clip)
        shots.trim()
        shots.sendEdit()
        runCurrent()
        assertEquals(listOf(ClipCut(Duration.ZERO, 5.seconds, muted = true)), cuts)
        assertEquals(1, (myPosts - before).size)
        assertTrue(held.isEmpty())
        assertEquals(1, clip.discards)
        assertIs<ShotPhase.Posted>(shots.phase(key))
        assertFalse(shots.ui.shots.single().editable)
        shots.undo(key)
        runCurrent()
        assertEquals(before, myPosts)
        assertEquals(1, clip.discards)
    }

    @Test
    fun aCutThatCannotBeStoredReturnsToTheEditorWithTheClipStillHeld() = runTestOnMain {
        val shots = shots()
        val before = myPosts
        val key = editing(shots)
        shots.trim()
        cutFails = true
        shots.sendEdit()
        runCurrent()
        assertEquals(key, shots.ui.editing?.key)
        assertEquals(ClientError.Offline, shots.ui.shots.single().refusal)
        assertEquals(before, myPosts)
        assertEquals(1, held.size)
    }

    @Test
    fun leavingAfterACutThatCouldNotBeStoredSendsTheCutAndNotTheWholeClip() = runTestOnMain {
        for (leave in listOf<(CaptureShots) -> Unit>({ it.keepEdit() }, { it.endVisit() })) {
            cuts.clear()
            val shots = shots()
            editing(shots)
            shots.trim()
            cutFails = true
            shots.sendEdit()
            runCurrent()
            leave(shots)
            runCurrent()
            assertEquals(1, held.size, "still not stored, still not sent")
            cutFails = false
            leave(shots)
            runCurrent()
            assertEquals(listOf(ClipCut(Duration.ZERO, 5.seconds, muted = true)), cuts)
            assertTrue(held.isEmpty())
        }
    }

    @Test
    fun aTrimThatFailsLeavesAFailedShotWithRetryAndLeavingTheCameraSendsNothing() = runTestOnMain {
        val shots = shots()
        val before = myPosts
        val key = editing(shots)
        shots.trim()
        sample.uploadRefusal = ClientError.Failed("clip_trim_failed")
        shots.sendEdit()
        runCurrent()
        assertNull(shots.ui.editing)
        assertIs<ShotPhase.Failed>(shots.phase(key))
        assertTrue(shots.ui.shots.single().retryable)
        shots.endVisit()
        runCurrent()
        assertEquals(before, myPosts)
    }

    @Test
    fun deleteInTheEditorCancelsThePostAndDiscardsTheFile() = runTestOnMain {
        val shots = shots()
        val before = myPosts
        val clip = finished()
        editing(shots, clip)
        shots.deleteEdit()
        runCurrent()
        assertNull(shots.ui.editing)
        assertTrue(shots.ui.shots.isEmpty())
        assertEquals(before, myPosts)
        assertTrue(held.isEmpty())
        assertEquals(1, clip.discards)
    }

    @Test
    fun aRefusedHoldOrTakeBackLeavesTheClipSentAndNothingHeld() = runTestOnMain {
        val shots = shots()
        val before = myPosts
        holdFails = true
        val key = editing(shots)
        fun assertStillSent() {
            assertNull(shots.ui.editing)
            assertIs<ShotPhase.Posted>(shots.phase(key))
            assertEquals(ClientError.Offline, shots.ui.shots.single().refusal)
            assertEquals(1, (myPosts - before).size)
            assertTrue(held.isEmpty())
        }
        assertStillSent()

        holdFails = false
        takeBackFails = true
        shots.edit(key, maker)
        runCurrent()
        assertStillSent()
    }

    @Test
    fun leavingTheCameraWithTheEditorOpenSendsTheClipAsItWas() = runTestOnMain {
        val shots = shots()
        val before = myPosts
        val clip = finished()
        editing(shots, clip)
        shots.endVisit()
        runCurrent()
        assertNull(shots.ui.editing)
        assertTrue(shots.ui.shots.isEmpty())
        assertEquals(1, (myPosts - before).size)
        assertTrue(held.isEmpty())
        assertEquals(1, clip.discards)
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
        shots.add(PhotoShot(CompletableDeferred(StillShot("/tmp/photo.jpg")), deleted::add), Sample.friends, cover = null)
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
    fun aShotWhoseRoomIsGoneOffersNoRetry() = runTestOnMain {
        val shots = shots()
        sample.uploadRefusal = ClientError.NotFound(REASON_ROOM_NOT_FOUND)
        val queued = shots.take(finished())
        runCurrent()
        assertIs<ShotPhase.Failed>(shots.phase(queued))
        assertFalse(shots.ui.shots.single().retryable)
    }

    @Test
    fun aShotThatFoundNoRoomToPostToOffersRetryOnlyInARoomThatIsThere() = runTestOnMain {
        val shots = shots()
        postFailure = ClientError.NotFound(REASON_ROOM_NOT_FOUND)
        val key = shots.add(ClipShot(finished()), RoomId("gone".encodeUtf8()), cover = null)
        runCurrent()
        assertFalse(shots.ui.shots.single().retryable)

        postFailure = null
        shots.setRooms(key, setOf(Sample.friends))
        runCurrent()
        assertTrue(shots.ui.shots.single().retryable)
        shots.retry(key)
        runCurrent()
        assertIs<ShotPhase.Posted>(shots.phase(key))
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
    fun aFailedShotKeepsItsRetryButCannotTakeItWhileTheLimitIsReached() = runTestOnMain {
        val shots = shots()
        postFailure = ClientError.Offline
        val failed = shots.take(finished())
        runCurrent()
        postFailure = null
        val keys = List(MAX_POSTS - shots.ui.count) { shots.take(Clip()) }
        runCurrent()

        shots.retry(failed)
        runCurrent()
        assertEquals(MAX_POSTS, shots.ui.count)
        assertIs<ShotPhase.Failed>(shots.phase(failed))
        assertTrue(shots.ui.shots.first { it.key == failed }.retryWaits)

        shots.undo(keys.last())
        runCurrent()
        assertTrue(shots.ui.shots.first { it.key == failed }.let { it.retryable && !it.noPlace })
    }

    private fun TestScope.twoRefusedAtOneFreePlace(shots: CaptureShots): List<ShotKey> {
        sample.uploadRefusal = ClientError.Limit("posts", retryAfter = null)
        val refused = List(2) { shots.take(finished()) }
        runCurrent()
        repeat(MAX_POSTS - 1 - shots.ui.count) { shots.take(Clip()) }
        runCurrent()
        return refused
    }

    @Test
    fun twoQuickRetriesAtTheLastPlaceDoNotPassTheLimit() = runTestOnMain {
        val shots = shots()
        val (first, second) = twoRefusedAtOneFreePlace(shots)
        sample.uploadRefusal = null

        shots.retry(first)
        shots.retry(second)
        runCurrent()

        assertEquals(MAX_POSTS, shots.ui.count)
        assertIs<ShotPhase.Failed>(shots.phase(second))
    }

    @Test
    fun aRetryThatStaysFailedGivesItsPlaceBack() = runTestOnMain {
        val shots = shots()
        val (first, second) = twoRefusedAtOneFreePlace(shots)

        shots.retry(first)
        runCurrent()
        assertTrue(shots.ui.shots.first { it.key == second }.noPlace)
        assertTrue(shots.ui.shots.first { it.key == first }.retryWaits, "a tap on the shot being resent does nothing, so it looks so")

        advanceTimeBy(CATCH_UP)
        runCurrent()
        assertEquals(MAX_POSTS - 1, shots.ui.count)
        assertFalse(shots.ui.shots.first { it.key == second }.noPlace)
        assertFalse(shots.ui.shots.first { it.key == first }.retryWaits)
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
    fun aPostThatShowsUpLateIsStillThePictureThatWasTaken() = runTestOnMain {
        val late = MutableStateFlow(false)
        val lagging = object : Agent by agent {
            override val model = combine(sample.model, late) { model, hidden ->
                if (hidden) model.copy(media = model.media.copy(items = emptyMap())) else model
            }.stateIn(backgroundScope, SharingStarted.Eagerly, sample.model.value)
        }
        val shots = closing(CaptureShots(lagging, clock))
        runCurrent()
        sample.uploadsHeld = true
        val keys = List(2) { shots.take(finished()) }
        runCurrent()

        late.value = true
        sample.uploadsHeld = false
        runCurrent()
        advanceTimeBy(5.seconds)
        late.value = false
        runCurrent()

        assertEquals(keys.toSet<Any>(), shots.ui.items.take(2).map { it.id }.toSet())
    }

    @Test
    fun aFailedShotSentAfterTheVisitIsStillThePictureThatWasTaken() = runTestOnMain {
        val failed = MutableStateFlow<UploadId?>(null)
        val failing = object : Agent by agent {
            override val model = combine(sample.model, failed) { model, id ->
                if (id == null) return@combine model
                val upload = UploadView(id, Kind.KIND_CLIP, setOf(Sample.friends), UploadStatus.Failed(ClientError.Offline))
                model.copy(media = model.media.copy(items = emptyMap(), uploads = listOf(upload), postIds = emptyMap()))
            }.stateIn(backgroundScope, SharingStarted.Eagerly, sample.model.value)
        }
        val shots = closing(CaptureShots(failing, clock))
        runCurrent()
        sample.uploadsHeld = true
        val key = shots.take(finished())
        runCurrent()
        failed.value = shots.ui.shots.single().upload
        runCurrent()
        shots.endVisit()
        runCurrent()

        failed.value = null
        sample.uploadsHeld = false
        runCurrent()

        assertEquals(key, shots.ui.items.first().id)
    }

    @Test
    fun aShotSentLateDoesNotJumpAboveOneTakenAfterIt() = runTestOnMain {
        val shots = shots()
        postWaits = true
        val first = shots.take(finished())
        runCurrent()
        clock.advance(1.seconds)
        val second = shots.take(Clip())
        runCurrent()
        shots.endVisit()
        clock.advance(1.seconds)

        postGate.complete(Unit)
        runCurrent()

        assertEquals(listOf<Any>(second, first), shots.ui.items.take(2).map { it.id })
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
