package app.fresence.desktop

import app.fresence.client.delivery.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private val NETWORK_POLL = 5.seconds

internal class Link(val up: Boolean, val loopback: Boolean, val addresses: List<InetAddress>)

// The JVM has no network callback and no metered flag: a link that is up with a routable address counts as the network.
internal fun networkOf(links: List<Link>): Network = Network(
    available = links.any { link ->
        link.up && !link.loopback && link.addresses.any { !it.isLoopbackAddress && !it.isLinkLocalAddress && !it.isAnyLocalAddress }
    },
    metered = false,
)

internal fun systemNetwork(poll: Duration = NETWORK_POLL, read: () -> List<Link> = ::systemLinks): Flow<Network> = flow {
    while (true) {
        emit(networkOf(read()))
        delay(poll)
    }
}.distinctUntilChanged().flowOn(Dispatchers.IO)

private fun systemLinks(): List<Link> = try {
    NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().map { link ->
        Link(up = link.isUp, loopback = link.isLoopback, addresses = link.inetAddresses.toList())
    }
} catch (_: SocketException) {
    emptyList()
}
