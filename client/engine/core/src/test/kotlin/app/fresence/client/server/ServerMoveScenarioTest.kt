package app.fresence.client.server

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.client.showDeviceCode
import app.fresence.client.store.Stores
import app.fresence.model.ClientError
import app.fresence.model.JoinResult
import app.fresence.model.REASON_ACCOUNT_IN_USE
import app.fresence.model.RoomId
import app.fresence.model.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import org.junit.ClassRule
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private val TTL = 1.days

class ServerMoveScenarioTest {
    private suspend fun TestDevice.firstAccount(name: String): RoomId {
        createAccount(name)
        return createRoom(name)
    }

    // What the host does once the model says the device moved.
    private suspend fun TestDevice.startOver(platformOrigin: String = cloud.url): TestDevice {
        awaitModel("the move") { it.serverMoved }
        stop()
        Stores.eraseAccount(home.dir, home.mediaDir)
        return cloud.device("restarted", home = home, origin = platformOrigin)
    }

    private fun devices(block: suspend CoroutineScope.() -> Unit) = scenario {
        try {
            block()
        } finally {
            cloud.stopDevices()
            own.stopDevices()
        }
    }

    @Test
    fun a_typed_address_moves_the_untouched_account_and_survives_restarts() = devices {
        val ann = cloud.device("ann")
        ann.firstAccount("Ann")

        ann.useServer(own.url + "/")
        val moved = ann.startOver()

        moved.awaitModel { it.server == own.url && it.me == null }
        assertEquals("Ann", moved.model.value.config.generated_name)
        val room = moved.firstAccount("Ann")
        assertEquals(own.url, moved.previewInvite(moved.invite(room, maxUses = 1, ttl = TTL)).server)

        moved.stop()
        val again = cloud.device("restarted", home = moved.home)
        again.awaitModel { it.server == own.url && it.me != null && it.session == SessionState.Online }
    }

    @Test
    fun a_process_killed_before_the_left_account_was_erased_still_ends_on_the_new_server() = devices {
        val ann = cloud.device("ann")
        ann.firstAccount("Ann")
        ann.useServer(own.url)
        ann.awaitModel("the move") { it.serverMoved }
        ann.stop()

        val moved = cloud.device("restarted", home = ann.home).startOver()

        moved.awaitModel { it.server == own.url && it.me == null }
        moved.firstAccount("Ann")
    }

    @Test
    fun the_default_server_can_be_chosen_back() = devices {
        val ann = cloud.device("ann")
        ann.useServer(own.url)
        val moved = ann.startOver()
        moved.firstAccount("Ann")

        moved.useServer(cloud.url)
        val back = moved.startOver()

        back.awaitModel { it.server == cloud.url && it.me == null }
        back.firstAccount("Ann")
    }

    @Test
    fun an_address_no_server_answers_at_changes_nothing() = devices {
        val ann = cloud.device("ann")
        ann.firstAccount("Ann")

        assertFailsWith<ClientError.Offline> { ann.useServer("http://127.0.0.1:1") }
        assertFailsWith<ClientError.Failed> { ann.useServer("not an address") }

        assertFalse(ann.model.value.serverMoved)
        assertEquals(cloud.url, ann.model.value.server)
        ann.createRoom("still here")
    }

    @Test
    fun an_account_with_a_friend_or_a_live_invite_stays_on_its_server() = devices {
        val ann = cloud.device("ann")
        val room = ann.firstAccount("Ann")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)

        assertEquals(REASON_ACCOUNT_IN_USE, assertFailsWith<ClientError.NotAllowed> { ann.useServer(own.url) }.reason)

        val bob = cloud.device("bob")
        bob.createAccount("Bob")
        bob.join(link)
        ann.awaitModel("bob in the room") { m -> m.rooms.any { it.id == room && it.members.size == 2 } }

        assertEquals(REASON_ACCOUNT_IN_USE, assertFailsWith<ClientError.NotAllowed> { ann.useServer(own.url) }.reason)
        val eve = own.device("eve")
        val elsewhere = eve.invite(eve.firstAccount("Eve"), maxUses = 1, ttl = TTL)
        assertEquals("other_server", assertFailsWith<ClientError.InvalidCode> { ann.join(elsewhere) }.reason)
        assertFalse(ann.model.value.serverMoved)
    }

    @Test
    fun an_invite_of_another_server_moves_the_untouched_device_and_joins() = devices {
        val bob = own.device("bob")
        val room = bob.firstAccount("Bob")
        val link = bob.invite(room, maxUses = 1, ttl = TTL)
        val ann = cloud.device("ann")
        ann.firstAccount("Ann")

        assertEquals(JoinResult.Remembered, ann.join(link))
        val moved = ann.startOver()
        moved.createAccount("Ann")

        moved.awaitModel("bob's room", 60.seconds) { m -> m.rooms.any { it.id == room && !it.joining } }
    }

    @Test
    fun a_device_code_of_another_server_moves_the_untouched_device_and_links_the_new_one() = devices {
        val ann = cloud.device("ann")
        ann.firstAccount("Ann")
        val phone = own.device("phone")

        ann.addDevice(phone.showDeviceCode())
        val moved = ann.startOver()
        moved.createAccount("Ann")

        val account = checkNotNull(moved.awaitModel { it.me != null }.me).account
        phone.awaitModel("the linked phone", 60.seconds) { it.me?.account == account && it.session == SessionState.Online }
    }

    @Test
    fun an_address_changed_while_the_first_account_is_being_made_cancels_it() = devices {
        ServerSocket(0, 50, InetAddress.getLoopbackAddress()).use { silent ->
            val down = "http://${silent.inetAddress.hostAddress}:${silent.localPort}"
            val ann = cloud.device("ann", origin = down)
            val creating = async { runCatching { ann.createAccount("Ann") } }
            runInterruptible { silent.accept() }.use {
                assertFalse(creating.isCompleted)

                withTimeout(15.seconds) { ann.useServer(own.url) }

                assertFailsWith<ClientError> { creating.await().getOrThrow() }
                val moved = ann.startOver(platformOrigin = down)
                moved.firstAccount("Ann")
                assertEquals(own.url, moved.model.value.server)
            }
        }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val cloud = NextHarness(pace = TestPace(), quick = true)

        @get:ClassRule
        @JvmStatic
        val own = NextHarness(pace = TestPace(), quick = true)
    }
}
