package app.fresence.client.delivery.publish

import app.fresence.client.SeededRunner
import app.fresence.client.collect.Readings
import com.squareup.wire.GrpcStatus
import fresence.content.v1.Content
import fresence.content.v1.Note
import fresence.content.v1.Sticker
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import okio.ByteString
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val SETTLE = 10.seconds

@RunWith(SeededRunner::class)
class PublisherQueueTest {
    @Test
    fun aValueHiddenWhileItsSectionWaitsInTheQueueIsNotSentLater() = runTest {
        val rig = PublisherRig(this)
        backgroundScope.launch { rig.writer.run() }
        rig.start()
        advanceTimeBy(SETTLE)
        rig.refusal = "unavailable"
        rig.refusalStatus = GrpcStatus.UNAVAILABLE
        rig.observe("two")
        advanceTimeBy(SETTLE)
        assertEquals(listOf(listOf("refreshed:one", "refreshed:two")), rig.queuedSections())

        rig.shrink()
        advanceTimeBy(2.minutes)
        assertEquals(listOf(listOf("refreshed:one")), rig.queuedSections())

        rig.refusal = null
        rig.sentSections.clear()
        advanceTimeBy(10.minutes)
        assertEquals(listOf(listOf("refreshed:one")), rig.sentSections)
        assertEquals(emptyList(), rig.queuedSections())
        rig.publisher.close()
    }

    @Test
    fun aQueuedSectionIsStuckOnlyWhileNothingCanReplaceIt() = runTest {
        val rig = PublisherRig(this)
        backgroundScope.launch { rig.writer.run() }
        rig.start()
        advanceTimeBy(SETTLE)
        rig.refusal = "unavailable"
        rig.refusalStatus = GrpcStatus.UNAVAILABLE
        rig.observe("two")
        advanceTimeBy(SETTLE)
        assertFalse(rig.sectionIsStuck(), "it goes out once the server is back")

        rig.grow()
        rig.shrink()
        rig.grow()
        advanceTimeBy(2.minutes)
        assertTrue(rig.sectionIsStuck(), "a wake would wait for it to its limit")

        rig.shrink()
        assertFalse(rig.sectionIsStuck(), "the section that fits is about to replace it")
        rig.publisher.close()
    }

    @Test
    fun aValueHiddenWhileThePublisherIsPausedDoesNotLeaveOnAReconnect() = runTest {
        val rig = PublisherRig(this)
        backgroundScope.launch { rig.writer.run() }
        rig.start()
        advanceTimeBy(SETTLE)
        rig.refusal = "unavailable"
        rig.refusalStatus = GrpcStatus.UNAVAILABLE
        rig.observe("two")
        advanceTimeBy(3.minutes)

        rig.refusal = null
        rig.sentSections.clear()
        rig.shrink()
        rig.writerReconnect.signal()
        advanceTimeBy(10.minutes)

        assertEquals(listOf(listOf("refreshed:one")), rig.sentSections)
        rig.publisher.close()
    }

    @Test
    fun aQueuedSectionWaitsUntilTheAccountIsRead() = runTest {
        val rig = PublisherRig(this)
        backgroundScope.launch { rig.writer.run() }
        rig.start()
        advanceTimeBy(SETTLE)
        rig.refusal = "unavailable"
        rig.refusalStatus = GrpcStatus.UNAVAILABLE
        rig.observe("two")
        advanceTimeBy(SETTLE)

        rig.synced.value = false
        rig.refusal = null
        rig.sentSections.clear()
        rig.writerReconnect.signal()
        advanceTimeBy(3.minutes)
        assertEquals(emptyList(), rig.sentSections)

        rig.shrink()
        rig.synced.value = true
        advanceTimeBy(3.minutes)
        assertEquals(listOf(listOf("refreshed:one")), rig.sentSections)
        rig.publisher.close()
    }

    @Test
    fun aValueHiddenWhileItsSectionWaitsForAnotherSendIsNotSent() = runTest {
        val rig = PublisherRig(this)
        backgroundScope.launch { rig.writer.run() }
        rig.start()
        advanceTimeBy(SETTLE)
        rig.refusal = "unavailable"
        rig.refusalStatus = GrpcStatus.UNAVAILABLE
        rig.observe("two")
        advanceTimeBy(3.minutes)

        rig.refusal = null
        rig.sendTime = 5.seconds
        rig.sentSections.clear()
        rig.log.clear()
        launch { rig.writer.write(rig.room.bytes.toByteArray(), Content(note = Note(sticker = Sticker(id = ByteString.of(7))))) }
        advanceTimeBy(1.seconds)
        assertEquals(listOf("sent"), rig.log)
        rig.writerReconnect.signal()
        advanceTimeBy(1.seconds)
        rig.shrink()
        advanceTimeBy(10.minutes)

        assertEquals(listOf(listOf("refreshed:one")), rig.sentSections)
        rig.publisher.close()
    }

    @Test
    fun aValueHiddenWhileThePublisherWaitsToSendItIsNotSent() = runTest {
        val rig = PublisherRig(this)
        backgroundScope.launch { rig.writer.run() }
        rig.start()
        advanceTimeBy(3.minutes)

        rig.sendTime = 20.seconds
        rig.sentSections.clear()
        launch { rig.writer.write(rig.room.bytes.toByteArray(), Content(note = Note(sticker = Sticker(id = ByteString.of(7))))) }
        advanceTimeBy(1.seconds)
        rig.observe("two")
        advanceTimeBy(15.seconds)
        assertEquals(listOf(listOf("refreshed:one", "refreshed:two")), rig.queuedSections())
        rig.shrink()
        advanceTimeBy(10.minutes)

        assertEquals(listOf(listOf("refreshed:one")), rig.sentSections)
        rig.publisher.close()
    }

    @Test
    fun aValueHiddenBetweenThePlanAndItsSendIsNotSent() = runTest {
        val rig = PublisherRig(this)
        backgroundScope.launch { rig.writer.run() }
        rig.start()
        advanceTimeBy(3.minutes)

        rig.sentSections.clear()
        rig.shrinkOnceItIsPlanned()
        rig.observe("two")
        advanceTimeBy(10.minutes)

        assertEquals(listOf(listOf("refreshed:one")), rig.sentSections)
        rig.publisher.close()
    }

    @Test
    fun aRepeatedSectionThatExpiredInTheQueueLeavesItOnceReadingsAreCollected() = runTest {
        val rig = PublisherRig(this)
        backgroundScope.launch { rig.writer.run() }
        rig.start()
        advanceTimeBy(3.minutes)
        rig.queueARepeat()
        advanceTimeBy(61.minutes)
        rig.publisher.retarget(mapOf("refreshed:one" to emptySet()))
        rig.refusal = null
        rig.sentSections.clear()
        rig.writerReconnect.signal()
        advanceTimeBy(5.minutes)
        assertEquals(listOf(listOf("refreshed:one")), rig.queuedSections())

        rig.publisher.submit(Readings.Empty)
        advanceTimeBy(5.minutes)
        assertEquals(emptyList(), rig.queuedSections())
        assertEquals(emptyList(), rig.sentSections)
        rig.publisher.close()
    }

    @Test
    fun aRepeatWithOneExpiredValueStillBringsTheLiveOnes() = runTest {
        val rig = PublisherRig(this)
        backgroundScope.launch { rig.writer.run() }
        rig.start()
        rig.publisher.submit(Readings.Empty)
        advanceTimeBy(40.minutes)
        rig.observe("two")
        advanceTimeBy(3.minutes)
        advanceTimeBy(25.minutes)
        rig.publisher.retarget(mapOf("refreshed:one" to emptySet(), "refreshed:two" to setOf(rig.room)))
        rig.sentSections.clear()
        rig.leaveARepeatFromTheLastRun()
        rig.publisher.submit(Readings.Empty)
        advanceTimeBy(5.minutes)
        assertEquals(emptyList(), rig.queuedSections())
        assertEquals(listOf(listOf("refreshed:two")), rig.sentSections)
        rig.publisher.close()
    }

    @Test
    fun anUnchangedDrawingIsRenewedTwiceInItsLifeWithNothingElseHappening() = runTest {
        val rig = PublisherRig(this)
        backgroundScope.launch { rig.writer.run() }
        rig.start()
        rig.draw(Life(30.minutes))
        advanceTimeBy(5.minutes)
        assertEquals(1, rig.drawingsSent)

        advanceTimeBy(60.minutes)
        assertEquals(5, rig.drawingsSent)

        rig.draw(Life(30.minutes, renewed = false))
        advanceTimeBy(60.minutes)
        assertEquals(5, rig.drawingsSent)
        rig.draw(Life(30.minutes))
        advanceTimeBy(1.minutes)
        assertEquals(6, rig.drawingsSent)

        rig.goIncognito()
        advanceTimeBy(5.minutes)
        rig.drawingsSent = 0
        advanceTimeBy(60.minutes)
        assertEquals(0, rig.drawingsSent)
        rig.publisher.close()
    }

    @Test
    fun aDrawingQueuedBeforeIncognitoIsNotSentUnderIt() = runTest {
        val rig = PublisherRig(this)
        backgroundScope.launch { rig.writer.run() }
        rig.start()
        advanceTimeBy(3.minutes)
        rig.refusal = "unavailable"
        rig.refusalStatus = GrpcStatus.UNAVAILABLE
        rig.draw()
        advanceTimeBy(3.minutes)
        assertEquals(1, rig.drawingsQueued())

        rig.refusal = null
        rig.drawingsSent = 0
        rig.goIncognito()
        rig.writerReconnect.signal()
        advanceTimeBy(10.minutes)
        assertEquals(0, rig.drawingsSent)
        assertEquals(0, rig.drawingsQueued())

        rig.goIncognito(on = false)
        advanceTimeBy(10.minutes)
        assertEquals(1, rig.drawingsSent)
        rig.publisher.close()
    }

    @Test
    fun aDrawingPlannedBeforeIncognitoIsNotSentUnderIt() = runTest {
        val rig = PublisherRig(this)
        backgroundScope.launch { rig.writer.run() }
        rig.start()
        advanceTimeBy(3.minutes)

        rig.sendTime = 20.seconds
        launch { rig.writer.write(rig.room.bytes.toByteArray(), Content(note = Note(sticker = Sticker(id = ByteString.of(7))))) }
        advanceTimeBy(1.seconds)
        rig.draw()
        advanceTimeBy(15.seconds)
        assertEquals(1, rig.drawingsQueued())
        rig.goIncognito()
        advanceTimeBy(10.minutes)

        assertEquals(0, rig.drawingsSent)
        assertEquals(0, rig.drawingsQueued())
        rig.publisher.close()
    }

    @Test
    fun aQueuedDrawingWaitsUntilTheAccountIsReadAndThenLeaves() = runTest {
        val rig = PublisherRig(this)
        backgroundScope.launch { rig.writer.run() }
        rig.start()
        advanceTimeBy(3.minutes)
        rig.refusal = "unavailable"
        rig.refusalStatus = GrpcStatus.UNAVAILABLE
        rig.draw()
        advanceTimeBy(3.minutes)

        rig.synced.value = false
        rig.refusal = null
        rig.drawingsSent = 0
        rig.writerReconnect.signal()
        advanceTimeBy(3.minutes)
        assertEquals(0, rig.drawingsSent)

        rig.synced.value = true
        advanceTimeBy(3.minutes)
        assertEquals(1, rig.drawingsSent)
        rig.publisher.close()
    }

    @Test
    fun aValueHiddenWhileTheSendSignsInAgainIsNotSent() = runTest {
        val rig = PublisherRig(this)
        backgroundScope.launch { rig.writer.run() }
        rig.start()
        advanceTimeBy(SETTLE)
        rig.refusal = "unavailable"
        rig.refusalStatus = GrpcStatus.UNAVAILABLE
        rig.observe("two")
        advanceTimeBy(3.minutes)

        rig.refusal = "token_expired"
        rig.refusalStatus = GrpcStatus.UNAUTHENTICATED
        rig.duringSignIn = {
            rig.refusal = null
            rig.shrink()
        }
        rig.sentSections.clear()
        rig.writerReconnect.signal()
        advanceTimeBy(10.minutes)

        assertEquals(listOf(listOf("refreshed:one", "refreshed:two"), listOf("refreshed:one")), rig.sentSections)
        rig.publisher.close()
    }
}
