package app.fresence.client

import app.fresence.client.crypto.wireOf
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.PrivacyFlow
import app.fresence.client.runtime.CoreClock
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Privacy
import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.GoneReason
import app.fresence.model.RoomId
import fresence.content.v1.Incognito
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val account = AccountId(ByteArray(32) { 1 }.toByteString())
private val device = DeviceId(ByteArray(32) { 2 }.toByteString())
private val room = RoomId(ByteArray(32) { 3 }.toByteString())

private fun ready(content: AccountContent) = IdentityState.Ready(account, device, emptyMap(), content)

private fun incognitoUntil(at: Instant?) = AccountContent(incognito = Incognito(until = at?.let(::wireOf)))

private fun roomHeldUntil(at: Instant?) = AccountContent(room_incognito = mapOf(room.bytes.hex() to Incognito(until = at?.let(::wireOf))))

private class WallJumpingClock(private val scheduler: TestCoroutineScheduler) : CoreClock {
    var by: Duration = Duration.ZERO

    override fun now(): Instant = TestEpoch + scheduler.currentTime.milliseconds + by

    override fun monotonic(): Duration = scheduler.currentTime.milliseconds
}

private class Rig(scope: TestScope, clock: CoreClock? = null, first: IdentityState = IdentityState.NoAccount) {
    val identity = MutableStateFlow(first)
    val emitted = mutableListOf<Privacy>()
    val flow: PrivacyFlow

    init {
        val base = scope.testEnv()
        val env = if (clock == null) base else CoreEnv(base.scope, base.dispatchers, clock, base.log)
        flow = PrivacyFlow(env, identity)
        scope.backgroundScope.launch(UnconfinedTestDispatcher(scope.testScheduler)) { flow.collect { emitted += it } }
        scope.runCurrent()
    }
}

@RunWith(SeededRunner::class)
class PrivacyFlowTest {
    @Test
    fun aRoomHoldEndsWithNothingElseChanging() = runTest {
        val rig = Rig(this, first = ready(roomHeldUntil(TestEpoch + 10.seconds)))
        assertEquals(Privacy(hiddenRooms = setOf(room)), rig.flow.value)

        advanceTimeBy(9.seconds)
        assertEquals(Privacy(hiddenRooms = setOf(room)), rig.flow.value)
        advanceTimeBy(2.seconds)

        assertEquals(Privacy(), rig.flow.value)
        assertEquals(listOf(Privacy(hiddenRooms = setOf(room)), Privacy()), rig.emitted)
    }

    @Test
    fun anIncognitoUntilEnds() = runTest {
        val rig = Rig(this, first = ready(incognitoUntil(TestEpoch + 10.seconds)))
        assertEquals(Privacy(incognito = true), rig.flow.value)

        advanceTimeBy(11.seconds)

        assertEquals(listOf(Privacy(incognito = true), Privacy()), rig.emitted)
    }

    @Test
    fun anOpenEndedIncognitoNeverEnds() = runTest {
        val rig = Rig(this, first = ready(incognitoUntil(null)))

        advanceTimeBy(1.hours)

        assertEquals(listOf(Privacy(incognito = true)), rig.emitted)
    }

    @Test
    fun theWaitIsRearmedByAContentChangeMidHold() = runTest {
        val rig = Rig(this, first = ready(incognitoUntil(TestEpoch + 10.seconds)))
        advanceTimeBy(5.seconds)
        rig.identity.value = ready(incognitoUntil(TestEpoch + 30.seconds))
        runCurrent()

        advanceTimeBy(6.seconds)
        assertEquals(Privacy(incognito = true), rig.flow.value, "the first end must not release the second hold")
        advanceTimeBy(20.seconds)

        assertEquals(Privacy(), rig.flow.value)
        assertEquals(listOf(Privacy(incognito = true), Privacy()), rig.emitted)
    }

    @Test
    fun aHoldRepealedMidHoldEmitsAtOnceAndNeverAgain() = runTest {
        val rig = Rig(this, first = ready(incognitoUntil(TestEpoch + 10.seconds)))
        advanceTimeBy(5.seconds)
        rig.identity.value = ready(AccountContent())
        runCurrent()
        assertEquals(Privacy(), rig.flow.value)

        advanceTimeBy(1.hours)

        assertEquals(listOf(Privacy(incognito = true), Privacy()), rig.emitted)
    }

    @Test
    fun aStateWithTheSameContentEmitsNothingAndKeepsTheWait() = runTest {
        val rig = Rig(this, first = ready(incognitoUntil(TestEpoch + 10.seconds)))
        advanceTimeBy(5.seconds)
        rig.identity.value = ready(incognitoUntil(TestEpoch + 10.seconds))
        runCurrent()
        assertEquals(listOf(Privacy(incognito = true)), rig.emitted)

        advanceTimeBy(6.seconds)

        assertEquals(listOf(Privacy(incognito = true), Privacy()), rig.emitted)
    }

    @Test
    fun aStateThatIsNotReadyKeepsTheLastValue() = runTest {
        val rig = Rig(this, first = ready(incognitoUntil(null)))

        rig.identity.value = IdentityState.Gone(GoneReason.entries.first())
        runCurrent()
        assertEquals(Privacy(incognito = true), rig.flow.value)
        assertEquals(Privacy(incognito = true), rig.flow.at(rig.identity.value))

        rig.identity.value = IdentityState.NoAccount
        runCurrent()
        assertEquals(Privacy(incognito = true), rig.flow.value)

        rig.identity.value = ready(AccountContent())
        runCurrent()
        assertEquals(Privacy(), rig.flow.value)
    }

    @Test
    fun aSnapshotOfIncognitoContentHidesBeforeTheFlowHasRun() = runTest {
        val rig = Rig(this, first = ready(AccountContent()))
        val away = ready(incognitoUntil(null))

        rig.identity.value = away

        assertEquals(Privacy(incognito = true), rig.flow.at(away))
        runCurrent()
        assertEquals(Privacy(incognito = true), rig.flow.value)
    }

    @Test
    fun withoutAnAccountNothingIsHidden() = runTest {
        val rig = Rig(this)

        assertEquals(Privacy(), rig.flow.value)
        assertEquals(Privacy(), rig.flow.at(IdentityState.NoAccount))
    }

    @Test
    fun theValueIsTheLastCollectedValueAndASnapshotJudgesWithTheSameInstant() = runTest {
        val rig = Rig(this, first = ready(roomHeldUntil(TestEpoch + 10.seconds)))
        val content = roomHeldUntil(TestEpoch + 10.seconds)

        for (step in 1..12) {
            advanceTimeBy(1.seconds)
            assertEquals(rig.emitted.last(), rig.flow.value, "at step $step")
            assertEquals(rig.flow.value, rig.flow.at(ready(content)), "at step $step")
        }
    }

    @Test
    fun aForwardWallClockJumpDuringAHoldChangesNothingUntilTheFlowWakes() = runTest {
        val clock = WallJumpingClock(testScheduler)
        val rig = Rig(this, clock, ready(incognitoUntil(TestEpoch + 10.seconds)))
        val content = incognitoUntil(TestEpoch + 10.seconds)

        clock.by = 1.hours
        advanceTimeBy(1.seconds)
        assertEquals(Privacy(incognito = true), rig.flow.value)
        assertEquals(Privacy(incognito = true), rig.flow.at(ready(content)), "a snapshot must agree with the collectors")

        advanceTimeBy(10.seconds)

        assertEquals(Privacy(), rig.flow.value)
        assertEquals(Privacy(), rig.flow.at(ready(content)))
        assertEquals(listOf(Privacy(incognito = true), Privacy()), rig.emitted)
    }
}
