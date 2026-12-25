package app.fresence.desktop

import app.fresence.client.RecordingLog
import app.fresence.client.delivery.Network
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private fun address(literal: String) = InetAddress.getByName(literal)

private val ethernet = Link(up = true, loopback = false, addresses = listOf(address("192.168.1.20")))
private val unplugged = Link(up = false, loopback = false, addresses = listOf(address("192.168.1.20")))
private val loopback = Link(up = true, loopback = true, addresses = listOf(address("127.0.0.1")))
private val selfAssigned = Link(up = true, loopback = false, addresses = listOf(address("fe80::1"), address("169.254.3.4")))

class NetworkSourceTest {
    @Test
    fun `only an up link with a routable address is the network`() {
        assertEquals(Network(available = true, metered = false), networkOf(listOf(loopback, ethernet)))
        assertEquals(false, networkOf(listOf(loopback, unplugged, selfAssigned)).available)
        assertEquals(false, networkOf(emptyList()).available)
    }

    @Test
    fun `the source emits a change once and follows it into the core`() = runBlocking<Unit> {
        val links = MutableStateFlow(listOf(ethernet))
        val log = RecordingLog("desktop")
        val followed = mutableListOf<Network>()
        val following = async { systemNetwork(poll = 10.milliseconds) { links.value }.take(3).followNetwork(log) { followed += it } }

        delay(200)
        links.value = listOf(unplugged)
        delay(200)
        links.value = listOf(ethernet)
        withTimeout(20.seconds) { following.await() }

        assertEquals(listOf(true, false, true), followed.map { it.available })
        assertEquals(3, log.count("desktop_network_changed"))
    }
}
