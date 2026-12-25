package app.fresence.client.rooms

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.scenario
import app.fresence.mls.setKeyPackageLifetimeForTests
import app.fresence.model.AccountId
import app.fresence.model.RoomId
import app.fresence.model.RoomView
import kotlinx.coroutines.CoroutineScope
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private val TTL = 1.days
private val LEAF_LIFETIME = 6.seconds

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private suspend fun TestDevice.settled(id: RoomId, predicate: (RoomView) -> Boolean = { true }): RoomView {
    core.rooms.refresh()
    return awaitModel { m -> m.rooms.any { it.id == id && predicate(it) } }.rooms.single { it.id == id }
}

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

private suspend fun NextHarness.personWithShortKeyPackages(name: String): TestDevice {
    setKeyPackageLifetimeForTests(LEAF_LIFETIME.inWholeSeconds.toULong())
    try {
        return person(name)
    } finally {
        setKeyPackageLifetimeForTests(0u)
    }
}

private fun expiryScenario(block: suspend CoroutineScope.() -> Unit) = scenario {
    try {
        block()
    } finally {
        RoomsKeyPackageExpiryScenarioTest.harness.stopDevices()
    }
}

class RoomsKeyPackageExpiryScenarioTest {
    @Test
    fun aNewcomerBehindAnExpiredKeyPackageLeafDoesNotJoinAndAnAdminKickClearsIt() = expiryScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val cleo = harness.personWithShortKeyPackages("Cleo")
        val cleoAccount = cleo.account()
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        // Cleo is gone before anyone adds her: taking the Welcome would replace the expiring leaf
        ann.stop()
        cleo.join(link)
        cleo.stop()
        val expiry = TimeSource.Monotonic.markNow() + LEAF_LIFETIME + 2.seconds
        val host = harness.device("Ann again", home = ann.home)
        host.settled(room) { it.members.size == 2 }
        host.awaitPasses(pass = { host.core.rooms.refresh() }, probe = { expiry.hasPassedNow() }, done = { it })

        val dan = harness.person("Dan")
        dan.join(host.invite(room, maxUses = 1, ttl = TTL))
        dan.log.awaitCount(1, "warn:rooms_welcome_refused")
        assertTrue(dan.awaitModel { m -> m.rooms.any { it.id == room } }.rooms.single { it.id == room }.joining)

        host.kick(room, cleoAccount)
        host.kick(room, dan.account())
        dan.join(host.invite(room, maxUses = 1, ttl = TTL))
        val joined = dan.settled(room) { !it.joining && it.broken == null }
        assertNull(joined.broken)
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
