package app.fresence.client.identity

import app.fresence.client.RecordingLogger
import app.fresence.client.TestPace
import app.fresence.client.rpc.REASON_EPOCH_MOVED
import app.fresence.client.runtime.CoreClock
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.pause
import app.fresence.client.scenario
import app.fresence.model.AccountLeaving
import app.fresence.model.ClientError
import app.fresence.model.REASON_DELETION_CANCELLED
import app.fresence.model.REASON_DELETION_EXPIRED
import app.fresence.model.REASON_DELETION_WAITING
import app.fresence.model.REASON_PROVISION_USED
import app.fresence.model.REASON_PROVISION_WITHDRAWN
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okio.ByteString.Companion.toByteString
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val CANCELLED = ClientError.NotAllowed(REASON_DELETION_CANCELLED)
private val EXPIRED = ClientError.NotAllowed(REASON_DELETION_EXPIRED)

private val START = Instant.fromEpochSeconds(1_798_000_000)

private const val LONGEST_SPIN = 4_000

private fun spin(times: Int) = repeat(times) { Thread.onSpinWait() }

private class ShiftedClock(@Volatile var wall: Duration = Duration.ZERO) : CoreClock {
    @Volatile
    var running = Duration.ZERO

    override fun now(): Instant = START + wall

    override fun monotonic(): Duration = running
}

private class Stage(scope: CoroutineScope, val pace: TestPace, val clock: ShiftedClock, serverOffset: Duration?) {
    private val env = CoreEnv(scope, CoreDispatchers.Default, clock, RecordingLogger(), pace = pace)
    val server = ServerClock(clock, serverOffset)
    val closes = AtomicInteger()

    fun code(validFor: Duration = PROVISION_WINDOW): ProvisionCode {
        val key = ByteArray(32).toByteString()
        return ProvisionCode("https://fresence.example", Side.LIVE, ByteArray(16).toByteString(), key, key, key, server.now() + validFor)
    }

    fun deletion(
        serverAnswers: suspend () -> Boolean = { true },
        refuseSpent: suspend (ProvisionCode) -> Unit = {},
        close: suspend () -> Unit = {},
        leaveRooms: suspend (LeaveGuard) -> Unit = {},
    ) = AccountDeletion(env, Reconnect(), server, serverAnswers, refuseSpent) { guard ->
        leaveRooms(guard)
        guard.pass()
        close()
        closes.incrementAndGet()
    }

    fun passDeadline() {
        clock.wall += PROVISION_WINDOW
    }
}

private fun CoroutineScope.outcomeOf(run: suspend () -> Unit): Deferred<Throwable?> =
    async(start = CoroutineStart.UNDISPATCHED) { runCatching { run() }.exceptionOrNull() }

private suspend fun AccountDeletion.await(step: AccountLeaving?) = this.step.first { it == step }

class AccountDeletionTest {
    private fun stage(
        pace: TestPace = TestPace(),
        clock: ShiftedClock = ShiftedClock(),
        serverOffset: Duration? = Duration.ZERO,
        block: suspend Stage.(CoroutineScope) -> Unit,
    ) = scenario(1.minutes) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            Stage(scope, pace, clock, serverOffset).block(this)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun aDeadlineThatPassesWhileTheServerIsSilentEndsTheDeletionUnsent() = stage { test ->
        val deletion = deletion(serverAnswers = { awaitCancellation() })
        val outcome = test.outcomeOf { deletion.run(code()) }
        deletion.await(AccountLeaving.WAITING)

        passDeadline()

        assertEquals(EXPIRED, outcome.await())
        deletion.await(null)
        assertEquals(0, closes.get())
    }

    @Test
    fun aCodeScannedInItsNinthMinuteDeletesNothingAfterTheTenth() = stage { test ->
        val answered = CompletableDeferred<Boolean>()
        val deletion = deletion(serverAnswers = answered::await)
        val outcome = test.outcomeOf { deletion.run(code(validFor = 90.seconds)) }
        deletion.await(AccountLeaving.WAITING)

        clock.wall += 90.seconds
        answered.complete(true)

        assertEquals(EXPIRED, outcome.await())
        assertEquals(0, closes.get())
    }

    private fun aCodeEndsByServerTimeWithAWallClockOff(by: Duration) = stage(clock = ShiftedClock(by), serverOffset = -by) { test ->
        val code = code(validFor = TIME_TO_JOIN + 2.minutes)
        val deletion = deletion(serverAnswers = { awaitCancellation() })
        val outcome = test.outcomeOf { deletion.run(code) }
        deletion.await(AccountLeaving.WAITING)

        clock.wall += 90.seconds
        pace.pause(30.seconds)
        assertEquals(AccountLeaving.WAITING, deletion.step.value)
        clock.wall += 30.seconds

        assertEquals(EXPIRED, outcome.await())
    }

    @Test
    fun aWallClockAnHourAheadDoesNotMoveTheDeadline() = aCodeEndsByServerTimeWithAWallClockOff(1.hours)

    @Test
    fun aWallClockAnHourBehindDoesNotMoveTheDeadline() = aCodeEndsByServerTimeWithAWallClockOff((-1).hours)

    @Test
    fun aServerClockThatLagsGivesNoMoreThanTheWindow() = stage { test ->
        val deletion = deletion(serverAnswers = { awaitCancellation() })
        val outcome = test.outcomeOf { deletion.run(code(validFor = 1.hours)) }
        deletion.await(AccountLeaving.WAITING)

        passDeadline()

        assertEquals(EXPIRED, outcome.await())
    }

    @Test
    fun aDeadCodeEndsTheCallAtOnce() = stage {
        val deletion = deletion()

        assertEquals(EXPIRED, runCatching { deletion.run(code(validFor = Duration.ZERO)) }.exceptionOrNull())

        assertEquals(0, closes.get())
    }

    @Test
    fun aCodeWhoseAgeIsUnknownWithoutServerTimeCountsAsDead() = stage(serverOffset = null) {
        val deletion = deletion()

        assertEquals(EXPIRED, runCatching { deletion.run(code()) }.exceptionOrNull())

        assertEquals(0, closes.get())
    }

    @Test
    fun aClockTurnedBackDoesNotKeepADeadCodeAlive() = stage { test ->
        val deletion = deletion(serverAnswers = { awaitCancellation() })
        val outcome = test.outcomeOf { deletion.run(code()) }
        deletion.await(AccountLeaving.WAITING)

        clock.wall = (-1).hours
        clock.running += PROVISION_WINDOW

        assertEquals(EXPIRED, outcome.await())
    }

    @Test
    fun anAnswerJustAfterTheDeadlineSendsNothingBeforeTheTimerWakes() = stage(TestPace().apply { hold() }) { test ->
        val asked = CompletableDeferred<Unit>()
        val answered = CompletableDeferred<Boolean>()
        val deletion = deletion(
            serverAnswers = {
                asked.complete(Unit)
                answered.await()
            },
        )
        val outcome = test.outcomeOf { deletion.run(code()) }
        asked.await()

        passDeadline()
        answered.complete(true)

        assertEquals(EXPIRED, outcome.await())
        assertEquals(0, closes.get())
    }

    @Test
    fun serverTimeOfTheCodeCheckEndsADeadCodeThoughTheLocalClocksStoodStill() = stage(TestPace().apply { hold() }) {
        val deletion = deletion(refuseSpent = { server.learn(START + PROVISION_WINDOW - TIME_TO_JOIN) })

        assertEquals(EXPIRED, runCatching { deletion.run(code()) }.exceptionOrNull())

        assertEquals(0, closes.get())
    }

    @Test
    fun aSleepAfterTheServerTimeWasLearnedCountsAgainstTheCode() = stage(TestPace().apply { hold() }) {
        val deletion = deletion(refuseSpent = { server.learn(START + 7.minutes) }) { guard ->
            guard.pass()
            clock.wall += 3.minutes
        }

        assertEquals(EXPIRED, runCatching { deletion.run(code()) }.exceptionOrNull())

        assertEquals(0, closes.get())
    }

    @Test
    fun aLinkWhileOnlineIsSentAtOnceWithNoWaitForAHeartbeat() = stage(TestPace().apply { hold() }) {
        val deletion = deletion()

        deletion.run(code())

        assertEquals(1, closes.get())
    }

    @Test
    fun theDeadlineCountsWhileTheCodeIsChecked() = stage { test ->
        val checking = CompletableDeferred<Unit>()
        val deletion = deletion(
            refuseSpent = {
                checking.complete(Unit)
                awaitCancellation()
            },
        )
        val outcome = test.outcomeOf { deletion.run(code()) }
        checking.await()

        passDeadline()

        assertEquals(EXPIRED, outcome.await())
        assertEquals(0, closes.get())
    }

    @Test
    fun aCloseInDoubtWhenTheCodeExpiresStaysSentAndEndsDeleted() = stage { test ->
        val settled = CompletableDeferred<Unit>()
        val deletion = deletion(close = settled::await)
        val outcome = test.outcomeOf { deletion.run(code()) }
        deletion.await(AccountLeaving.SENT)

        passDeadline()
        val severalDeadlineChecks = 30.seconds
        pace.pause(severalDeadlineChecks)
        deletion.cancel()

        assertEquals(AccountLeaving.SENT, deletion.step.value)
        settled.complete(Unit)
        assertEquals(null, outcome.await())
        assertEquals(1, closes.get())
    }

    @Test
    fun aRoomReadThatEndsAfterTheDeadlineLeavesAndClosesNothing() = stage(TestPace().apply { hold() }) { test ->
        val reading = CompletableDeferred<Unit>()
        val read = CompletableDeferred<Unit>()
        val left = AtomicInteger()
        val deletion = deletion { guard ->
            reading.complete(Unit)
            read.await()
            guard.pass()
            guard.leavingRoom { left.incrementAndGet() }
        }
        val outcome = test.outcomeOf { deletion.run(code()) }
        reading.await()

        passDeadline()
        read.complete(Unit)

        assertEquals(EXPIRED, outcome.await())
        assertEquals(0, left.get() + closes.get())
    }

    @Test
    fun aCancelDuringARoomReadLeavesAndClosesNothing() = stage { test ->
        val reading = CompletableDeferred<Unit>()
        val deletion = deletion {
            reading.complete(Unit)
            awaitCancellation()
        }
        val outcome = test.outcomeOf { deletion.run() }
        reading.await()

        deletion.cancel()

        assertEquals(CANCELLED, outcome.await())
        assertEquals(0, closes.get())
    }

    private fun aSpentCodeKeepsTheAccount(reason: String) = stage {
        val deletion = deletion(refuseSpent = { throw ClientError.InvalidCode(reason) })

        assertEquals(ClientError.InvalidCode(reason), runCatching { deletion.run(code()) }.exceptionOrNull())

        assertEquals(0, closes.get())
        deletion.await(null)
    }

    @Test
    fun aCodeWithdrawnWhileTheScannerWaitedKeepsTheAccount() = aSpentCodeKeepsTheAccount(REASON_PROVISION_WITHDRAWN)

    @Test
    fun aCodeUsedByAnotherDeviceKeepsTheAccount() = aSpentCodeKeepsTheAccount(REASON_PROVISION_USED)

    @Test
    fun aCodeThatCouldNotBeCheckedIsCheckedAgainBeforeTheClose() = stage {
        val checks = AtomicInteger()
        val deletion = deletion(refuseSpent = { if (checks.incrementAndGet() == 1) throw ClientError.Offline })

        deletion.run(code())

        assertEquals(2, checks.get())
        assertEquals(1, closes.get())
    }

    @Test
    fun aCancelWhileTheCodeIsCheckedStillCounts() = stage { test ->
        val checking = CompletableDeferred<Unit>()
        val deletion = deletion(
            refuseSpent = {
                checking.complete(Unit)
                awaitCancellation()
            },
        )
        val outcome = test.outcomeOf { deletion.run(code()) }
        checking.await()

        deletion.cancel()

        assertEquals(CANCELLED, outcome.await())
        assertEquals(0, closes.get())
    }

    @Test
    fun aCloseRefusedByAConflictIsNotSentAgainAfterTheDeadline() = stage(TestPace().apply { hold() }) {
        val deletion = deletion { guard ->
            guard.pass()
            passDeadline()
        }

        assertEquals(EXPIRED, runCatching { deletion.run(code()) }.exceptionOrNull())

        assertEquals(0, closes.get())
    }

    @Test
    fun aCloseRefusedByAConflictIsNotSentAgainForACodeWithdrawnMeanwhile() = stage {
        val withdrawn = ClientError.InvalidCode(REASON_PROVISION_WITHDRAWN)
        val checks = AtomicInteger()
        val deletion = deletion(refuseSpent = { if (checks.incrementAndGet() == 2) throw withdrawn }) { it.pass() }

        assertEquals(withdrawn, runCatching { deletion.run(code()) }.exceptionOrNull())

        assertEquals(0, closes.get())
    }

    @Test
    fun aRoomLeaveThatNeverLeftKeepsTheDeadline() = stage(TestPace().apply { hold() }) {
        val deletion = deletion { guard ->
            guard.pass()
            passDeadline()
            try {
                guard.leavingRoom { throw ClientError.NotSent }
            } catch (_: ClientError.NotSent) {
                throw ClientError.Offline
            }
        }

        assertEquals(EXPIRED, runCatching { deletion.run(code()) }.exceptionOrNull())

        assertEquals(0, closes.get())
    }

    @Test
    fun aRoomLeaveThatMissedTheEpochKeepsTheDeadline() = stage(TestPace().apply { hold() }) {
        val deletion = deletion { guard ->
            guard.pass()
            passDeadline()
            runCatching { guard.leavingRoom { throw ClientError.Failed(REASON_EPOCH_MOVED) } }
        }

        assertEquals(EXPIRED, runCatching { deletion.run(code()) }.exceptionOrNull())

        assertEquals(0, closes.get())
    }

    @Test
    fun aRoomLeaveInDoubtThatIsRefusedLaterGoesOnPastTheDeadline() = stage(TestPace().apply { hold() }) {
        val tries = AtomicInteger()
        val deletion = deletion { guard ->
            guard.pass()
            if (tries.incrementAndGet() > 1) return@deletion
            passDeadline()
            try {
                guard.leavingRoom { inDoubt ->
                    inDoubt()
                    throw ClientError.Limit("rate", 1.seconds)
                }
            } catch (_: ClientError.Limit) {
                throw ClientError.Offline
            }
        }

        deletion.run(code())

        assertEquals(1, closes.get())
    }

    @Test
    fun aRoomLeaveThatMayHaveArrivedGoesOnPastTheDeadlineAndTheCancel() = stage { test ->
        val lost = CompletableDeferred<Unit>()
        val tries = AtomicInteger()
        val deletion = deletion { guard ->
            guard.pass()
            guard.leavingRoom {
                if (tries.incrementAndGet() == 1) {
                    passDeadline()
                    lost.complete(Unit)
                    throw ClientError.Offline
                }
            }
        }
        val outcome = test.outcomeOf { deletion.run(code()) }
        lost.await()

        deletion.cancel()

        assertEquals(null, outcome.await())
        assertEquals(2, tries.get())
        assertEquals(1, closes.get())
    }

    @Test
    fun aDeadlineThatPassesAfterTheSendChangesNothing() = stage { test ->
        val closed = CompletableDeferred<Unit>()
        val deletion = deletion { guard ->
            guard.pass()
            guard.leavingRoom { closed.await() }
        }
        val outcome = test.outcomeOf { deletion.run(code()) }
        deletion.await(AccountLeaving.SENT)

        passDeadline()
        val severalDeadlineChecks = 30.seconds
        pace.pause(severalDeadlineChecks)

        assertEquals(AccountLeaving.SENT, deletion.step.value)
        closed.complete(Unit)
        assertEquals(null, outcome.await())
    }

    @Test
    fun aPlainDeletionThatJoinedALinkingOneExpiresWithIt() = stage { test ->
        val deletion = deletion(serverAnswers = { awaitCancellation() })
        val linking = test.outcomeOf { deletion.run(code()) }
        deletion.await(AccountLeaving.WAITING)
        val settings = test.outcomeOf { deletion.run() }

        passDeadline()

        assertEquals(listOf<Throwable?>(EXPIRED, EXPIRED), listOf(linking.await(), settings.await()))
        assertEquals(0, closes.get())
    }

    @Test
    fun aLinkingCallWhileADeletionWaitsIsRefusedAndTheDeletionGoesOn() = stage { test ->
        val answered = CompletableDeferred<Boolean>()
        val deletion = deletion(serverAnswers = answered::await)
        val settings = test.outcomeOf { deletion.run() }
        deletion.await(AccountLeaving.WAITING)

        val linking = runCatching { deletion.run(code()) }.exceptionOrNull()

        assertEquals(ClientError.NotAllowed(REASON_DELETION_WAITING), linking)
        assertEquals(AccountLeaving.WAITING, deletion.step.value)
        answered.complete(true)
        assertEquals(null, settings.await())
        assertEquals(1, closes.get())
    }

    @Test
    fun aDeadlineRacingTheSendNeverLeavesBothAnExpiredAndADeletedAccount() = stage(TestPace(rate = 100_000.0)) { test ->
        var deleted = 0
        var expired = 0
        repeat(2_000) { round ->
            clock.wall = Duration.ZERO
            closes.set(0)
            val answered = CompletableDeferred<Boolean>()
            val deletion = deletion(serverAnswers = answered::await)
            val outcome = test.outcomeOf { deletion.run(code()) }
            deletion.step.first { it != null }

            val passing = test.async(Dispatchers.Default) {
                spin(round * 20 % LONGEST_SPIN)
                passDeadline()
            }
            spin(LONGEST_SPIN / 2)
            val passedBeforeTheAnswer = clock.wall == PROVISION_WINDOW
            answered.complete(true)
            passing.await()

            val thrown = outcome.await()
            val sent = closes.get() == 1
            assertEquals(if (sent) null else EXPIRED, thrown)
            assertFalse(sent && passedBeforeTheAnswer, "sent after the deadline in round $round")
            if (sent) deleted++ else expired++
        }
        assertTrue(deleted > 0 && expired > 0, "deleted $deleted, expired $expired")
    }

    @Test
    fun aCancelRacingTheSendNeverLeavesBothACancelledAndADeletedAccount() = stage { test ->
        var deleted = 0
        var cancelled = 0
        repeat(2_000) { round ->
            closes.set(0)
            val answered = CompletableDeferred<Boolean>()
            val deletion = deletion(serverAnswers = answered::await)
            val outcome = test.outcomeOf { deletion.run() }
            deletion.step.first { it != null }

            val (_, cancelEndedIt) = listOf(
                test.async(Dispatchers.Default) { answered.complete(true) },
                test.async(Dispatchers.Default) {
                    spin(round * 20 % LONGEST_SPIN)
                    deletion.cancel()
                },
            ).awaitAll()

            val thrown = outcome.await()
            val sent = closes.get() == 1
            assertEquals(if (sent) null else CANCELLED, thrown)
            assertEquals(!sent, cancelEndedIt, "the cancel told the wrong end in round $round")
            if (sent) deleted++ else cancelled++
        }
        assertTrue(deleted > 0 && cancelled > 0, "deleted $deleted, cancelled $cancelled")
    }

    @Test
    fun aConnectionLostBeforeTheFirstRequestGivesTheCancelBack() = stage { test ->
        val answers = CompletableDeferred<Boolean>()
        val probes = AtomicInteger()
        val deletion = deletion(serverAnswers = { probes.incrementAndGet() == 1 || answers.await() }) { guard ->
            guard.pass()
            throw ClientError.Offline
        }
        val outcome = test.outcomeOf { deletion.run() }
        deletion.await(AccountLeaving.WAITING)

        deletion.cancel()

        assertEquals(CANCELLED, outcome.await())
        assertEquals(0, closes.get())
    }

    @Test
    fun aPageClosedWhileTheDeletionWaitsDoesNotStopIt() = stage { test ->
        val answered = CompletableDeferred<Boolean>()
        val deletion = deletion(serverAnswers = answered::await)
        val page = test.launch { deletion.run() }
        deletion.await(AccountLeaving.WAITING)

        page.cancelAndJoin()
        answered.complete(true)

        deletion.await(null)
        assertEquals(1, closes.get())
    }

    @Test
    fun aSecondDeletionWhileOneWaitsIsCancelledWithIt() = stage { test ->
        val deletion = deletion(serverAnswers = { false })
        val settings = test.outcomeOf { deletion.run() }
        deletion.await(AccountLeaving.WAITING)
        val linking = test.outcomeOf { deletion.run() }

        deletion.cancel()

        assertEquals(listOf<Throwable?>(CANCELLED, CANCELLED), listOf(settings.await(), linking.await()))
        assertEquals(0, closes.get())
    }

    @Test
    fun aRefusalAfterTheWaitReachesTheCallerAndEndsTheWait() = stage {
        val refusal = ClientError.Failed("refused")
        val deletion = deletion { throw refusal }

        assertEquals(refusal, runCatching { deletion.run() }.exceptionOrNull())

        deletion.await(null)
    }
}
