package app.fresence.ui.room.sticker

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.card.sticker.ExchangeFace
import app.fresence.model.StickerId
import app.fresence.ui.model.StickerUi
import app.fresence.ui.onboarding.sample.sampleStickerId
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.StillCamera
import app.fresence.ui.platform.StillSession
import app.fresence.ui.platform.StillShot
import fresence.content.v1.Sticker
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

private val Frame = 16.milliseconds
private val NOTE = sampleStickerId(400)
private val Photo = ImageBitmap(1, 1)

private fun note(face: ExchangeFace) = StickerUi(Sticker(id = NOTE), by = "Maya", exchange = face)

private class FakeCamera(override var permitted: Boolean, private val grants: Boolean) : StillCamera {
    override var camera = ClipCamera.BACK
    var asked = 0

    override suspend fun requestPermission(): Boolean {
        asked++
        permitted = grants
        return grants
    }

    @Composable
    override fun rememberSession(): StillSession = error("not composed here")
}

private class FakeSession : StillSession {
    override var ready = true
    var works = true
    var shots = 0
    val used = mutableListOf<ClipCamera>()
    var developing: CompletableDeferred<Unit>? = null

    @Composable
    override fun Viewfinder(modifier: Modifier) = Unit

    override suspend fun use(camera: ClipCamera): Boolean {
        used += camera
        return works
    }

    override suspend fun shoot(): StillShot {
        val name = "shot-${++shots}"
        developing?.await()
        return StillShot(name)
    }
}

private class Files : ShotFiles {
    val deleted = mutableListOf<String>()
    var readable = true

    override suspend fun picture(file: String): ImageBitmap? = Photo.takeIf { readable }

    override suspend fun delete(file: String) {
        deleted += file
    }
}

private class Answering(private val test: TestScope, permitted: Boolean = true, grants: Boolean = true) {
    val camera = FakeCamera(permitted, grants)
    val session = FakeSession()
    val files = Files()
    val sent = mutableListOf<String>()
    var deletedWhenSent: List<String>? = null
    var reply: suspend () -> Boolean = { true }
    var withoutCamera = 0
    val answer = ExchangeAnswer(StickerId(NOTE), camera, session, files, { withoutCamera++ }) { file ->
        sent += file
        reply().also { deletedWhenSent = files.deleted.toList() }
    }

    private val frames = BroadcastFrameClock()
    private var now = Duration.ZERO

    fun frame(after: Duration) {
        now += after
        frames.sendFrame(now.inWholeNanoseconds)
        test.runCurrent()
    }

    fun start() {
        answer.start(test.backgroundScope + frames)
        test.runCurrent()
    }

    fun shoot() {
        answer.shoot()
        test.runCurrent()
    }

    fun pass(time: Duration) {
        test.runCurrent()
        val until = now + time
        while (now < until) frame(minOf(Frame, until - now))
    }
}

class ExchangeAnswerTest {
    private fun answering(permitted: Boolean = true, grants: Boolean = true, check: Answering.() -> Unit) = runTest {
        Answering(this, permitted, grants).check()
    }

    @Test
    fun aRefusedCameraClosesTheAnswer() = answering(permitted = false, grants = false) {
        start()
        assertEquals(1, camera.asked)
        assertEquals(AnswerStage.Closed, answer.stage)
        assertEquals(emptyList(), session.used)
        assertEquals(1, withoutCamera)
    }

    @Test
    fun aGrantedCameraIsOpenedAtOnce() = answering(permitted = false) {
        start()
        assertEquals(AnswerStage.Framing, answer.stage)
        assertEquals(listOf(ClipCamera.BACK), session.used)
    }

    @Test
    fun nothingIsShotWhileTheViewfinderIsCovered() = answering {
        session.ready = false
        start()
        shoot()
        assertTrue(answer.covered)
        assertFalse(answer.canShoot)
        assertEquals(0, session.shots)
    }

    @Test
    fun aDoubleTapOnTheShutterTakesOnePhoto() = answering {
        session.developing = CompletableDeferred()
        start()
        answer.shoot()
        answer.shoot()
        pass(1.milliseconds)
        assertFalse(answer.canShoot)
        shoot()
        session.developing?.complete(Unit)
        pass(1.milliseconds)
        assertIs<AnswerStage.Held>(answer.stage)
        assertEquals(1, session.shots)
    }

    @Test
    fun aPhotoLeftAloneIsSentAndItsFileGoesAfterwards() = answering {
        start()
        shoot()
        pass(RetakeFor - 200.milliseconds)
        assertEquals(emptyList(), sent)
        assertTrue(answer.ring in 0.8f..<1f, "the ring is at ${answer.ring}")
        pass(400.milliseconds)
        assertEquals(listOf("shot-1"), sent)
        assertEquals(emptyList(), deletedWhenSent)
        assertEquals(listOf("shot-1"), files.deleted)
        assertIs<AnswerStage.Sent>(answer.stage)
    }

    @Test
    fun aRetakenPhotoIsNeverSent() = answering {
        start()
        shoot()
        pass(RetakeFor / 2)
        answer.retake()
        pass(1.milliseconds)
        assertEquals(AnswerStage.Framing, answer.stage)
        assertEquals(listOf("shot-1"), files.deleted)
        pass(RetakeFor * 2)
        assertEquals(emptyList(), sent)
        shoot()
        assertEquals(0f, answer.ring)
        pass(RetakeFor + 200.milliseconds)
        assertEquals(listOf("shot-2"), sent)
    }

    @Test
    fun notNowDropsThePhotoAndSendsNothing() = answering {
        start()
        shoot()
        answer.notNow()
        pass(RetakeFor * 2)
        assertEquals(AnswerStage.Closed, answer.stage)
        assertEquals(listOf("shot-1"), files.deleted)
        assertEquals(emptyList(), sent)
    }

    @Test
    fun aPhotoStillBeingTakenAtNotNowIsDeleted() = answering {
        session.developing = CompletableDeferred()
        start()
        shoot()
        answer.notNow()
        session.developing?.complete(Unit)
        pass(RetakeFor * 2)
        assertEquals(listOf("shot-1"), files.deleted)
        assertEquals(emptyList(), sent)
    }

    @Test
    fun aHiddenAppDoesNotSendThePhoto() = answering {
        start()
        shoot()
        frame(Frame)
        repeat(3) { frame(1.hours) }
        assertIs<AnswerStage.Held>(answer.stage)
        assertEquals(emptyList(), sent)
    }

    @Test
    fun anAnswerThatCouldNotBeSentClosesAndLeavesNoFile() = answering {
        reply = { false }
        start()
        shoot()
        pass(RetakeFor * 2)
        assertEquals(AnswerStage.Closed, answer.stage)
        assertEquals(listOf("shot-1"), files.deleted)
    }

    @Test
    fun anUnreadableShotReturnsToTheViewfinder() = answering {
        files.readable = false
        start()
        shoot()
        assertEquals(AnswerStage.Framing, answer.stage)
        assertEquals(listOf("shot-1"), files.deleted)
    }

    @Test
    fun aFailedFlipKeepsTheLensInUse() = answering {
        start()
        session.works = false
        answer.flip()
        pass(1.milliseconds)
        assertEquals(ClipCamera.BACK, camera.camera)
        session.works = true
        answer.flip()
        pass(1.milliseconds)
        assertEquals(ClipCamera.FRONT, camera.camera)
        assertEquals(AnswerStage.Framing, answer.stage)
    }

    @Test
    fun theAnswerClosesWhenTheNoteLeavesThePileOrIsAnsweredElsewhere() {
        for (after in listOf(null, note(ExchangeFace(answered = true)))) {
            answering {
                start()
                shoot()
                answer.follow(note(ExchangeFace()))
                assertIs<AnswerStage.Held>(answer.stage)
                answer.follow(after)
                pass(RetakeFor * 2)
                assertEquals(AnswerStage.Closed, answer.stage)
                assertEquals(listOf("shot-1"), files.deleted)
                assertEquals(emptyList(), sent)
            }
        }
    }

    @Test
    fun theSentPictureStaysUntilItLandedAndTheNoteDrawsThePhoto() {
        val drawn = note(ExchangeFace(friend = Photo, answered = true))
        for (landsFirst in listOf(true, false)) {
            answering {
                start()
                shoot()
                pass(RetakeFor * 2)
                answer.follow(note(ExchangeFace(answered = true)))
                if (landsFirst) answer.landed() else answer.follow(drawn)
                assertIs<AnswerStage.Sent>(answer.stage)
                if (landsFirst) answer.follow(drawn) else answer.landed()
                assertEquals(AnswerStage.Closed, answer.stage)
            }
        }
    }
}
