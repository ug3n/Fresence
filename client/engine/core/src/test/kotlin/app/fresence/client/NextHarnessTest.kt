package app.fresence.client

import app.fresence.client.crypto.SecureRandomSource
import app.fresence.client.crypto.SigningKey
import com.squareup.wire.GrpcException
import fresence.health.v1.CheckRequest
import fresence.health.v1.CheckResponse
import fresence.identity.v1.CreateAccountRequest
import fresence.identity.v1.Device
import fresence.identity.v1.Genesis
import fresence.identity.v1.GetChainRequest
import fresence.identity.v1.Link
import fresence.identity.v1.SignedLink
import okio.ByteString.Companion.toByteString
import org.junit.Assume.assumeTrue
import org.junit.ClassRule
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.io.path.name
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class NextHarnessTest {
    @Test
    fun aBusyDiskDoesNotSlowTheStoresOfTestDevices() {
        assumeTrue("no memory file system here", Files.isWritable(Path.of("/dev/shm")))

        assertEquals("tmpfs", Files.getFileStore(TestHome().dir.toPath()).type())
    }

    @Test
    fun filesOfTestsLieInAFolderRemovedWithTheBuild() {
        val folders = listOf(Files.createTempFile("left", null).parent.name, TestHome().dir.parentFile.name)

        assertTrue(folders.all { it.startsWith("ft-") }, "$folders")
    }

    @Test
    fun serverReportsServing() {
        assertEquals(CheckResponse.Status.STATUS_SERVING, harness.health.Check().executeBlocking(CheckRequest()).status)
    }

    @Test
    fun createdAccountIdIsTheHashOfItsGenesisAndTheChainStartsWithIt() {
        val genesis = newGenesis()

        val created = harness.accounts.CreateAccount().executeBlocking(CreateAccountRequest(genesis = genesis))

        assertContentEquals(MessageDigest.getInstance("SHA-256").digest(genesis.link.toByteArray()), created.account_id.toByteArray())
        val chain = harness.accounts.GetChain().executeBlocking(GetChainRequest(account_id = created.account_id))
        assertEquals(listOf(genesis), chain.links)
    }

    @Test
    fun accountsOfOneHarnessAreInvisibleToAnother() {
        val pool = Executors.newFixedThreadPool(2)
        try {
            val started = pool.invokeAll(List(2) { Callable { NextHarness().apply(NextHarness::start) } }).map { it.get() }
            try {
                val (a, b) = started
                val genesis = newGenesis()

                val created = a.accounts.CreateAccount().executeBlocking(CreateAccountRequest(genesis = genesis))

                assertFailsWith<GrpcException> { b.accounts.GetChain().executeBlocking(GetChainRequest(account_id = created.account_id)) }
                assertEquals(1, a.accounts.GetChain().executeBlocking(GetChainRequest(account_id = created.account_id)).links.size)
            } finally {
                started.forEach(NextHarness::close)
            }
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun aHarnessStartsWhenItsServerPortIsTakenBetweenPickAndStart() {
        assertStartsWhenPickedPortIsTaken(takenAt = 0)
    }

    @Test
    fun aHarnessStartsWhenItsNatsPortIsTakenBetweenPickAndStart() {
        assertStartsWhenPickedPortIsTaken(takenAt = 1)
    }

    @Test
    fun aHarnessStartsWhenItsNatsListensAfterTheServerWouldLaunch() {
        val late = { command: List<String> -> listOf("sh", "-c", "sleep $NATS_DELAY_SECONDS; exec \"$@\"", "nats-server") + command }

        NextHarness(wrapNats = late).use { slow ->
            slow.start()

            assertEquals(CheckResponse.Status.STATUS_SERVING, slow.health.Check().executeBlocking(CheckRequest()).status)
        }
    }

    private fun assertStartsWhenPickedPortIsTaken(takenAt: Int) {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { held ->
            val picks = AtomicInteger()
            val pick = { if (picks.getAndIncrement() == takenAt) held.localPort else ServerSocket(0).use { it.localPort } }

            NextHarness(pickPort = pick).use { taken ->
                taken.start()

                assertEquals(CheckResponse.Status.STATUS_SERVING, taken.health.Check().executeBlocking(CheckRequest()).status)
                assertTrue(picks.get() > NEW_PICKS_PER_ATTEMPT, "the harness picked ${picks.get()} ports, no retry happened")
            }
        }
    }

    @Test
    fun aConnectionOpeningWhileTheRelayGoesOfflineIsClosed() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val dialing = CountDownLatch(1)
            val offline = CountDownLatch(1)
            val dial = { port: Int ->
                dialing.countDown()
                offline.await()
                Socket(InetAddress.getLoopbackAddress(), port)
            }
            Relay(dial).use { relay ->
                relay.target = server.localPort
                Socket(InetAddress.getLoopbackAddress(), relay.port).use { device ->
                    assertTrue(dialing.await(RELAY_WAIT_SECONDS, TimeUnit.SECONDS), "the relay never dialed upstream")
                    relay.block(true)
                    offline.countDown()
                    device.soTimeout = TimeUnit.SECONDS.toMillis(RELAY_WAIT_SECONDS).toInt()
                    val closed = try {
                        device.getInputStream().read() == END_OF_STREAM
                    } catch (_: SocketTimeoutException) {
                        false
                    }
                    assertTrue(closed, "a connection opened while going offline stayed open")
                }
            }
        }
    }

    @Test
    fun cuttingTheRelayWhileConnectionsComeAndGoDoesNotFail() {
        val refuse = { _: Int -> throw IOException("relay_test_upstream_refused") }
        Relay(refuse).use { relay ->
            val failure = AtomicReference<Throwable?>()
            val running = AtomicBoolean(true)
            val cutter = thread(isDaemon = true, name = "relay-test-cut") {
                try {
                    while (running.get()) relay.cut()
                } catch (e: NoSuchElementException) {
                    failure.set(e)
                }
            }
            repeat(RELAY_CONNECTIONS) {
                Socket(InetAddress.getLoopbackAddress(), relay.port).close()
            }
            running.set(false)
            cutter.join(TimeUnit.SECONDS.toMillis(RELAY_WAIT_SECONDS))
            assertEquals(null, failure.get())
        }
    }

    companion object {
        private const val RELAY_CONNECTIONS = 3000
        private const val NEW_PICKS_PER_ATTEMPT = 2
        private const val NATS_DELAY_SECONDS = 1
        private const val RELAY_WAIT_SECONDS = 5L
        private const val END_OF_STREAM = -1

        @get:ClassRule
        @JvmStatic
        val harness = NextHarness()
    }
}

private const val LINK_CONTEXT = "fresence/account-link/v1"

private fun newGenesis(): SignedLink {
    val sign = SigningKey.generate(SecureRandomSource())
    val signKey = sign.publicKey
    val link = Link.ADAPTER.encode(
        Link(genesis = Genesis(device = Device(sign_key = signKey))),
    )
    val message = LINK_CONTEXT.encodeToByteArray() + byteArrayOf(0) + link
    return SignedLink(link = link.toByteString(), signer = signKey, sig = sign.sign(message).toByteString())
}
