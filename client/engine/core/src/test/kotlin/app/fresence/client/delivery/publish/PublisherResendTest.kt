package app.fresence.client.delivery.publish

import app.fresence.client.SeededRunner
import app.fresence.client.collect.PHOTO_PREFIX
import com.squareup.wire.GrpcStatus
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val SETTLE = 10.seconds

@RunWith(SeededRunner::class)
class PublisherResendTest {
    @Test
    fun aFullRoomIsNotWrittenEveryMinuteAndGetsTheSectionOnceFreed() = runTest {
        val rig = PublisherRig(this)
        rig.refusal = "room_log_quota"
        rig.start()
        advanceTimeBy(30.minutes)
        assertTrue(rig.log.size in 2..8, "${rig.log.size} writes to a full room in half an hour")

        rig.refusal = null
        rig.log.clear()
        advanceTimeBy(1.hours)

        assertEquals(listOf("sent"), rig.log.distinct(), "nothing went out after the room got space")
        rig.publisher.close()
    }

    @Test
    fun beingTakenOutOfARoomWhileItsPublishIsPlannedLogsNoFailure() = runTest {
        val rig = PublisherRig(this)
        rig.takeOutOnceItIsPlanned()
        rig.start()
        advanceTimeBy(1.minutes)

        assertEquals(emptyList(), rig.problems.problems())
        rig.publisher.close()
    }

    @Test
    fun aPublishRefusedAsRemovedBeforeTheRemovalIsReadLogsNoFailure() = runTest {
        val rig = PublisherRig(this)
        rig.takeOutOnTheServer()
        rig.start()
        advanceTimeBy(30.minutes)

        assertEquals(emptyList(), rig.problems.problems())
        assertEquals(listOf("sent"), rig.log)
        rig.publisher.close()
    }

    @Test
    fun aSectionTheServerRefusesForGoodIsNotSentAgain() = runTest {
        val rig = PublisherRig(this)
        rig.refusal = "message_too_large"
        rig.start()
        advanceTimeBy(1.minutes)
        rig.observe()
        advanceTimeBy(30.minutes)

        assertEquals(listOf("sent"), rig.log)
        rig.publisher.close()
    }

    @Test
    fun aRefusedSceneDoesNotKeepTheSectionBeingRewritten() = runTest {
        val rig = PublisherRig(this)
        rig.start()
        rig.draw()
        advanceTimeBy(SETTLE)
        rig.refusal = "room_log_quota"
        rig.refusedContent = { it.section == null }
        rig.log.clear()

        rig.askAgain()
        advanceTimeBy(25.seconds)

        assertEquals(listOf("asked", "sent", "sent"), rig.log, "the section and the refused scene, once each")
        rig.publisher.close()
    }

    @Test
    fun aSectionThatWaitsOutARefusedSceneCountsAsTurnedDownUntilItLeaves() = runTest {
        val rig = PublisherRig(this)
        rig.start()
        rig.refusal = "room_log_quota"
        rig.refusedContent = { it.section == null }
        rig.draw()
        advanceTimeBy(SETTLE)

        rig.askAgain()
        advanceTimeBy(SETTLE)
        assertEquals(1, rig.publisher.turnedDown.value.size, "a wake would wait for the section to its limit")

        rig.refusal = null
        advanceTimeBy(3.minutes)
        assertEquals(emptySet(), rig.publisher.turnedDown.value)
        rig.publisher.close()
    }

    @Test
    fun aSceneTheServerRefusesForGoodIsNotSentAgain() = runTest {
        val rig = PublisherRig(this)
        rig.start()
        advanceTimeBy(SETTLE)
        rig.refusal = "message_too_large"
        rig.refusedContent = { it.section == null }
        rig.log.clear()

        rig.draw()
        advanceTimeBy(1.minutes)

        assertEquals(listOf("sent"), rig.log)
        rig.publisher.close()
    }

    @Test
    fun aNewHideSettingDoesNotWaitOutAFullRoom() = runTest {
        val rig = PublisherRig(this)
        rig.refusal = "room_log_quota"
        rig.start()
        advanceTimeBy(SETTLE)
        rig.refusal = null
        rig.log.clear()

        rig.hideAnApp()
        advanceTimeBy(SETTLE)

        assertEquals(listOf("sent"), rig.log)
        rig.publisher.close()
    }

    @Test
    fun aCardThatStaysTooLargeDoesNotKeepThePublisherWriting() = runTest {
        val rig = PublisherRig(this)
        rig.start()
        rig.draw()
        advanceTimeBy(SETTLE)
        rig.grow()
        advanceTimeBy(SETTLE)
        rig.log.clear()

        rig.askAgain()
        advanceTimeBy(10.minutes)

        assertEquals(listOf("asked", "sent"), rig.log, "one write of the scene for the new device, then quiet")
        assertEquals(setOf(rig.room), rig.publisher.unpublished.value)
        rig.publisher.close()
    }

    @Test
    fun aPhotoInASectionTooLargeToSendIsMarkedRefusedUntilTheSectionFits() = runTest {
        val rig = PublisherRig(this)
        rig.start()
        advanceTimeBy(SETTLE)
        rig.grow()
        rig.postPhoto()
        advanceTimeBy(SETTLE)
        assertEquals(listOf("message_too_large"), rig.photoRefusals())

        rig.shrink()
        advanceTimeBy(SETTLE)
        assertEquals(emptyList(), rig.photoRefusals())
        rig.publisher.close()
    }

    @Test
    fun aDeviceThatJoinedWhileTheCardWasTooLargeGetsTheSectionOnceItFits() = runTest {
        val rig = PublisherRig(this)
        rig.start()
        advanceTimeBy(SETTLE)
        rig.grow()
        advanceTimeBy(SETTLE)
        rig.askAgain()
        advanceTimeBy(SETTLE)
        assertEquals(listOf("sent", "asked"), rig.log)
        assertEquals(setOf(rig.room), rig.publisher.unpublished.value)
        rig.log.clear()

        rig.shrink()
        advanceTimeBy(SETTLE)

        assertEquals(listOf("sent"), rig.log, "the section the new device is owed")
        rig.publisher.close()
    }

    @Test
    fun aPingOfAPostWaitsUntilItsRoomsWereRead() = runTest {
        val rig = PublisherRig(this)
        rig.start()
        advanceTimeBy(SETTLE)
        rig.log.clear()
        rig.postPhoto()
        advanceTimeBy(SETTLE)
        assertEquals(listOf("sent"), rig.log, "a new post reads no log")
        rig.log.clear()

        rig.unreadPosts = setOf("${PHOTO_PREFIX}one")
        rig.pingPhoto()
        advanceTimeBy(SETTLE)
        assertEquals(setOf("read"), rig.log.toSet())
        rig.log.clear()

        rig.unreadPosts = emptySet()
        advanceTimeBy(2.minutes)
        assertEquals(listOf("read", "sent"), rig.log)
        assertEquals(emptyList(), rig.problems.problems())
        rig.publisher.close()
    }

    @Test
    fun aPassWhosePrivacyRulesChangedWhileItsPostsWereReadIsPlannedAgain() = runTest {
        val rig = PublisherRig(this)
        rig.start()
        rig.postPhoto()
        advanceTimeBy(SETTLE)
        rig.log.clear()
        rig.duringRead = {
            rig.duringRead = {}
            rig.hideAnApp()
        }

        rig.pingPhoto()
        advanceTimeBy(SETTLE)
        assertEquals(listOf("read", "read", "sent"), rig.log)
        rig.publisher.close()
    }

    @Test
    fun aPingFoundInTheLogBeforeTheSendIsNotTakenBackByAnotherRoomLeftUnread() = runTest {
        val rig = PublisherRig(this)
        rig.start()
        rig.postPhoto()
        advanceTimeBy(SETTLE)
        rig.log.clear()
        rig.unreadPosts = setOf("${PHOTO_PREFIX}one")
        rig.duringRead = {
            rig.duringRead = {}
            rig.showThePingInTheLog()
        }

        rig.pingPhoto()
        rig.observe("two")
        advanceTimeBy(1.seconds)
        assertEquals(listOf("read", "sent"), rig.log.take(2))
        assertEquals(listOf(true), rig.photosSent().map { it.photo?.notify_at != null })
        rig.publisher.close()
    }

    @Test
    fun aRoomThatTakesAReadingButCannotBeReadIsNotReadEverySecond() = runTest {
        val rig = PublisherRig(this)
        rig.start()
        advanceTimeBy(SETTLE)
        rig.unreadableLog = true
        for (reading in listOf("two", "three")) {
            rig.log.clear()
            rig.catchUps = 0
            rig.observe(reading)
            advanceTimeBy(1.minutes)
            assertEquals(listOf("sent"), rig.log)
            assertTrue(rig.catchUps <= 2, "$reading: ${rig.catchUps} reads")
        }
        rig.publisher.close()
    }

    @Test
    fun aRoomThatRefusesAReadingIsNotAskedEverySecondWhileAPostWaitsToBeRead() = runTest {
        for (reason in listOf("room_log_quota", "message_too_large")) {
            val rig = PublisherRig(this)
            rig.start()
            rig.postPhoto()
            advanceTimeBy(SETTLE)
            rig.unreadPosts = setOf("${PHOTO_PREFIX}one")
            rig.pingPhoto()
            advanceTimeBy(SETTLE)
            rig.log.clear()
            rig.refusal = reason
            rig.observe("two")
            advanceTimeBy(50.seconds)
            assertTrue(rig.log.count { it == "sent" } in 1..2, "$reason: ${rig.log}")
            rig.publisher.close()
        }
    }

    @Test
    fun aLongUnreadPostNeitherSlowsTheRetryOfAReadingNorIsReadMoreOftenByReadings() = runTest {
        val rig = PublisherRig(this)
        rig.start()
        rig.postPhoto()
        advanceTimeBy(SETTLE)
        rig.unreadPosts = setOf("${PHOTO_PREFIX}one")
        rig.pingPhoto()
        advanceTimeBy(1.minutes)
        rig.log.clear()
        repeat(50) {
            rig.observe("$it")
            advanceTimeBy(6.seconds)
        }
        assertTrue(rig.log.count { it == "read" } <= 14, "the post keeps its own pauses: ${rig.log}")

        rig.refusal = "unavailable"
        rig.refusalStatus = GrpcStatus.UNAVAILABLE
        rig.observe("late")
        advanceTimeBy(1.seconds)
        rig.refusal = null
        rig.log.clear()
        advanceTimeBy(5.seconds)
        assertTrue("sent" in rig.log, "a failed reading is sent again soon: ${rig.log}")
        rig.publisher.close()
    }

    @Test
    fun aReadingAndAnOwedSectionDoNotWaitForAPostWhoseRoomCannotBeRead() = runTest {
        val rig = PublisherRig(this)
        rig.start()
        rig.postPhoto()
        advanceTimeBy(SETTLE)
        rig.unreadPosts = setOf("${PHOTO_PREFIX}one")
        rig.pingPhoto()
        advanceTimeBy(2.minutes)
        rig.log.clear()

        rig.observe("two")
        rig.askAgain()
        advanceTimeBy(1.seconds)
        assertTrue("sent" in rig.log, "the reading is out: ${rig.log}")
        advanceTimeBy(SETTLE)
        rig.log.clear()

        advanceTimeBy(3.minutes)
        assertEquals(setOf("read"), rig.log.toSet(), "only the post is tried again")
        assertTrue(rig.log.size <= 12, "with the pauses of the queue: ${rig.log}")
        assertEquals(listOf(false), rig.photosSent().map { it.photo?.notify_at != null }.distinct())

        rig.unreadPosts = emptySet()
        advanceTimeBy(2.minutes)
        assertEquals(listOf("read", "sent"), rig.log.takeLast(2))
        assertEquals(listOf(true), rig.photosSent().map { it.photo?.notify_at != null })
        rig.publisher.close()
    }

    @Test
    fun aSectionDroppedForAPostNobodyWantsStaysOwedToTheRoom() = runTest {
        val rig = PublisherRig(this)
        rig.start()
        advanceTimeBy(SETTLE)
        rig.log.clear()

        rig.movePhotoOutOfTheRoomOnceItIsPlanned()
        rig.postPhoto()
        rig.askAgain()
        advanceTimeBy(SETTLE)

        assertEquals(listOf("asked", "sent"), rig.log)
        rig.publisher.close()
    }

    @Test
    fun aSectionAskedForFromTwoPlacesAtOnceIsSentAfterTheLastAsk() = runTest {
        val rig = PublisherRig(this)
        rig.start()
        advanceTimeBy(SETTLE)
        assertEquals(listOf("sent"), rig.log)
        rig.log.clear()

        repeat(2) { rig.env.scope.launch { rig.askAgain() } }
        advanceTimeBy(SETTLE)

        assertEquals("sent", rig.log.lastOrNull(), "order: ${rig.log}")
        rig.publisher.close()
    }
}
