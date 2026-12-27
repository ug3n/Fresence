package app.fresence.client.identity

import app.fresence.client.Hold
import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.joinAndWait
import app.fresence.client.rpc.KeyStoreSigner
import app.fresence.client.rpc.RequestNotSent
import app.fresence.client.scenario
import app.fresence.client.showDeviceCode
import app.fresence.model.ClientError
import app.fresence.model.GoneReason
import app.fresence.model.LocalFile
import app.fresence.model.MediaItem
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.SessionState
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.AuthProof
import fresence.identity.v1.ChallengeRequest
import fresence.identity.v1.SignInRequest
import fresence.local.v1.RemovalReason
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.Buffer
import okio.buffer
import org.junit.ClassRule
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private fun jpeg(size: Int, width: Int = 640, height: Int = 480): ByteArray {
    val head = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8,
        (height shr 8).toByte(), height.toByte(), (width shr 8).toByte(), width.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1,
    )
    return head + Random(1).nextBytes(size - head.size)
}

private fun file(bytes: ByteArray): LocalFile =
    LocalFile(File.createTempFile("fresence-media", ".jpg").apply { deleteOnExit() }.also { it.writeBytes(bytes) }.path)

private suspend fun TestDevice.read(item: MediaItem): ByteArray = withContext(Dispatchers.IO) { openMedia(item.ref).source.buffer().readByteArray() }

private suspend fun TestDevice.photosIn(room: RoomId, count: Int): List<MediaItem> =
    awaitModel { it.media.items[room].orEmpty().size == count }.media.items[room].orEmpty()

private suspend fun NextHarness.signIn(device: TestDevice) {
    val signer = KeyStoreSigner(device.core.stores.keys)
    val account = device.core.stores.keys.state.value.account_id
    val nonce = sessions.Challenge().execute(ChallengeRequest()).nonce
    val proof = AuthProof(device_id = signer.deviceId, nonce = nonce, server_origin = url, account_id = account).encodeByteString()
    val sig = signer.sign(Buffer().writeUtf8("fresence/auth/v1").writeByte(0).write(proof).readByteString())
    sessions.SignIn().execute(SignInRequest(device_id = signer.deviceId, proof = proof, sig = sig))
}

private fun <Q : Any, R : Any> GrpcCall<Q, R>.answering(answer: suspend (Q, GrpcCall<Q, R>) -> R): GrpcCall<Q, R> {
    val real = this
    return object : GrpcCall<Q, R> by real {
        override suspend fun execute(request: Q): R = answer(request, real)
    }
}

private val pace = TestPace()

private enum class Fault { None, AnswerLost, DiedOnTheWay, NeverSent, Refused, RefreshFails, SentTwice }

private class FaultyAccounts {
    var fault = Fault.None
    var sent = false
    var chainReadsLost = 0
    var chainReads = 0

    @Volatile
    var chainDown = false
    val unreadChain = CompletableDeferred<Unit>()

    fun wrap(real: AccountServiceClient) = object : AccountServiceClient by real {
        override fun AppendLink() = real.AppendLink().answering { request, call ->
            when (fault) {
                Fault.DiedOnTheWay -> {
                    fault = Fault.None
                    throw IOException("died on the way")
                }
                Fault.NeverSent -> throw IOException("unreachable").apply { addSuppressed(RequestNotSent()) }
                Fault.Refused -> throw GrpcException(GrpcStatus.INVALID_ARGUMENT, "refused")
                Fault.AnswerLost -> {
                    call.execute(request)
                    sent = true
                    throw IOException("answer lost")
                }
                Fault.SentTwice -> {
                    call.execute(request)
                    call.clone().execute(request)
                }
                Fault.None, Fault.RefreshFails -> call.execute(request).also { sent = true }
            }
        }

        override fun GetChain() = real.GetChain().answering { request, call ->
            chainReads++
            if (sent && fault == Fault.RefreshFails) throw GrpcException(GrpcStatus.INTERNAL, "failed")
            if (sent && chainReadsLost > 0) {
                chainReadsLost--
                throw IOException("still unreachable")
            }
            if (sent && chainDown) {
                unreadChain.complete(Unit)
                throw IOException("still unreachable")
            }
            call.execute(request)
        }
    }
}

private suspend fun NextHarness.leavingDevice(accounts: FaultyAccounts): TestDevice {
    val ann = device("ann", wrapAccountService = accounts::wrap).also { it.createAccount("Ann") }
    ann.awaitModel { it.me != null }
    ann.editConfig { it.copy(linking = true) }
    return ann
}

private suspend fun TestDevice.assertLeftForLinking() {
    val left = awaitModel { it.session is SessionState.Gone }
    assertEquals(SessionState.Gone(GoneReason.AccountDeletedHere), left.session)
    assertTrue(left.config.linking)
    assertFalse(left.erasing)
    assertEquals(RemovalReason.REMOVAL_REASON_UNSPECIFIED, left.config.removed)
}

private suspend fun NextHarness.assertDeviceAddedDespite(fault: Fault) {
    val accounts = FaultyAccounts()
    val phone = device("phone", wrapAccountService = accounts::wrap).also { it.createAccount("Ann") }
    val desktop = device("desktop")
    accounts.fault = fault

    phone.addDevice(desktop.showDeviceCode())

    phone.awaitModel { it.me?.devices?.size == 2 }
}

class AccountDeletionScenarioTest {
    @Test
    fun addingADeviceWhoseAnswerIsLostIsNotAFailure() = scenario {
        harness.assertDeviceAddedDespite(Fault.AnswerLost)
    }

    @Test
    fun addingADeviceWhoseChainReadFailsAfterwardsIsNotAFailure() = scenario {
        harness.assertDeviceAddedDespite(Fault.RefreshFails)
    }

    @Test
    fun aLeaveWhoseChainReadFailsAfterTheServerAcceptedItGoesOnToLinking() = scenario {
        val accounts = FaultyAccounts()
        val ann = harness.leavingDevice(accounts)
        accounts.fault = Fault.RefreshFails

        ann.deleteAccount()

        ann.assertLeftForLinking()
    }

    @Test
    fun aLeaveWhoseAnswerIsLostGoesOnToLinking() = scenario {
        val accounts = FaultyAccounts()
        val ann = harness.leavingDevice(accounts)
        accounts.fault = Fault.AnswerLost

        ann.deleteAccount()

        ann.assertLeftForLinking()
    }

    @Test
    fun aLeaveWhoseAnswerIsLostWaitsForTheServerToSayWhatHappened() = scenario {
        val accounts = FaultyAccounts()
        val ann = harness.leavingDevice(accounts)
        accounts.fault = Fault.AnswerLost
        accounts.chainReadsLost = 3

        ann.deleteAccount()

        ann.assertLeftForLinking()
    }

    @Test
    fun aLeaveWhoseAnswerIsLostInALongOutageGoesOnToLinking() = scenario {
        val accounts = FaultyAccounts()
        val ann = harness.leavingDevice(accounts)
        accounts.fault = Fault.AnswerLost
        accounts.chainDown = true
        val leaving = async { runCatching { ann.deleteAccount() } }
        accounts.unreadChain.await()
        pace.advance(1.hours)
        assertEquals(null, withTimeoutOrNull(1.seconds) { leaving.await() })
        accounts.chainDown = false

        leaving.await().getOrThrow()

        ann.assertLeftForLinking()
    }

    @Test
    fun aLeaveWhoseRequestDiedOnTheWayIsSentAgain() = scenario {
        val accounts = FaultyAccounts()
        val ann = harness.leavingDevice(accounts)
        accounts.fault = Fault.DiedOnTheWay

        ann.deleteAccount()

        ann.assertLeftForLinking()
    }

    @Test
    fun aDeviceRemovingItselfWhoseRequestDiedOnTheWayIsSentAgain() = scenario {
        val accounts = FaultyAccounts()
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val desktop = harness.device("desktop", wrapAccountService = accounts::wrap)
        desktop.joinAccountOf(phone)
        val self = checkNotNull(desktop.awaitModel { it.me != null }.me).device
        accounts.fault = Fault.DiedOnTheWay

        desktop.revokeDevice(self)

        desktop.awaitModel { it.session is SessionState.Gone }
        phone.awaitModel { it.me?.devices?.size == 1 }
    }

    @Test
    fun removingAnotherDeviceWhoseRequestDiedOnTheWayFailsAtOnce() = scenario {
        val accounts = FaultyAccounts()
        val phone = harness.device("phone", wrapAccountService = accounts::wrap).also { it.createAccount("Ann") }
        val desktop = harness.device("desktop")
        desktop.joinAccountOf(phone)
        val other = checkNotNull(desktop.awaitModel { it.me != null }.me).device
        accounts.fault = Fault.DiedOnTheWay

        assertFailsWith<ClientError> { phone.revokeDevice(other) }
    }

    @Test
    fun aLeaveTheHttpClientSentTwiceGoesOnToLinking() = scenario {
        val accounts = FaultyAccounts()
        val ann = harness.leavingDevice(accounts)
        accounts.fault = Fault.SentTwice

        ann.deleteAccount()

        ann.assertLeftForLinking()
    }

    @Test
    fun aDeviceRemovalTheHttpClientSentTwiceIsNotAFailure() = scenario {
        val accounts = FaultyAccounts()
        val phone = harness.device("phone", wrapAccountService = accounts::wrap).also { it.createAccount("Ann") }
        val desktop = harness.device("desktop")
        desktop.joinAccountOf(phone)
        accounts.fault = Fault.SentTwice

        phone.revokeDevice(checkNotNull(desktop.awaitModel { it.me != null }.me).device)

        desktop.awaitModel { it.session is SessionState.Gone }
    }

    @Test
    fun aLeaveThatNeverReachedTheServerKeepsTheAccountAndCanBeRetried() = scenario {
        val accounts = FaultyAccounts()
        val ann = harness.leavingDevice(accounts)
        for (fault in listOf(Fault.NeverSent, Fault.Refused)) {
            accounts.fault = fault

            val reads = accounts.chainReads
            assertFailsWith<ClientError> { ann.deleteAccount() }
            if (fault == Fault.NeverSent) assertEquals(reads, accounts.chainReads)

            val kept = ann.awaitModel { true }
            assertTrue(kept.me != null && kept.session !is SessionState.Gone)
        }
        accounts.fault = Fault.None

        ann.deleteAccount()

        ann.assertLeftForLinking()
    }

    @Test
    fun aDeletedAccountLeavesItsRoomsTakesItsCardAndPhotosAndCannotSignInAgain() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val annAccount = checkNotNull(ann.awaitModel { it.me != null }.me).account
        val bobAccount = checkNotNull(bob.awaitModel { it.me != null }.me).account
        val room = bob.createRoom("Home")
        ann.joinAndWait(bob.invite(room, 1, 1.days))
        ann.post(file(jpeg(20_000)), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
        val photo = bob.photosIn(room, 1).single()
        bob.awaitModel { m -> m.cards[room]?.get(annAccount) != null && m.rooms.single { it.id == room }.members.size == 2 }
        harness.signIn(ann)

        ann.deleteAccount()

        assertEquals(SessionState.Gone(GoneReason.AccountDeletedHere), ann.awaitModel { it.session is SessionState.Gone }.session)
        val seen = bob.awaitModel { m ->
            m.rooms.singleOrNull { it.id == room }?.members?.map { it.account } == listOf(bobAccount) &&
                m.cards[room]?.get(annAccount) == null &&
                m.media.items[room].orEmpty().isEmpty()
        }
        assertEquals(listOf(bobAccount), seen.rooms.single { it.id == room }.members.map { it.account })
        assertFailsWith<ClientError.NotFound> { bob.read(photo) }
        val refused = assertFailsWith<GrpcException> { harness.signIn(ann) }
        assertEquals(GrpcStatus.UNAUTHENTICATED, refused.grpcStatus)

        assertFailsWith<ClientError.Gone> { ann.deleteAccount() }
        assertEquals(listOf(bobAccount), bob.awaitModel { true }.rooms.single { it.id == room }.members.map { it.account })
    }

    @Test
    fun backRightAfterConfirmingDeleteAccountStillDeletesIt() = scenario {
        val hold = Hold()
        val ann = harness.device("ann", wrapRoomService = { real ->
            object : RoomServiceClient by real {
                override fun SendMessage() = hold.on(real.SendMessage())
            }
        }).also { it.createAccount("Ann") }
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        val room = bob.createRoom("Home")
        ann.joinAndWait(bob.invite(room, 1, 1.days))
        bob.awaitModel { m -> m.rooms.single { it.id == room }.members.size == 2 }

        hold.cancelCaller { ann.deleteAccount() }

        assertEquals(SessionState.Gone(GoneReason.AccountDeletedHere), ann.awaitModel { it.session is SessionState.Gone }.session)
        bob.awaitModel { m -> m.rooms.single { it.id == room }.members.size == 1 }
    }

    @Test
    fun backRightAfterRemovingADeviceStillRemovesIt() = scenario {
        val hold = Hold()
        val phone = harness.device("phone", wrapAccountService = { real ->
            object : AccountServiceClient by real {
                override fun AppendLink() = hold.on(real.AppendLink())
            }
        }).also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")
        phone.addDevice(laptop.showDeviceCode())
        laptop.awaitModel { it.me != null }
        val removed = phone.awaitModel { it.me?.devices?.size == 2 }.me!!.let { me -> me.devices.single { it.id != me.device }.id }

        hold.cancelCaller { phone.revokeDevice(removed) }

        phone.awaitModel { it.me?.devices?.size == 1 }
    }

    @Test
    fun aLeaveRefusedByEveryRoomStillClosesTheAccount() = scenario {
        val refuse = AtomicBoolean(false)
        val ann = harness.device("ann", wrapRoomService = { real ->
            object : RoomServiceClient by real {
                override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
                    val call = real.SendMessage()
                    return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                        override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                            if (refuse.get()) throw GrpcException(GrpcStatus.INVALID_ARGUMENT, "refused")
                            return call.execute(request)
                        }
                    }
                }
            }
        }).also { it.createAccount("Ann") }
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        val home = bob.createRoom("Home")
        val work = bob.createRoom("Work")
        ann.joinAndWait(bob.invite(home, 1, 1.days))
        ann.joinAndWait(bob.invite(work, 1, 1.days))
        bob.awaitModel { m -> m.rooms.all { it.members.size == 2 } }

        refuse.set(true)
        ann.deleteAccount()

        assertEquals(SessionState.Gone(GoneReason.AccountDeletedHere), ann.awaitModel { it.session is SessionState.Gone }.session)
    }

    @Test
    fun aFriendWhoClosedTheAccountShowsAsGoneInTheMemberList() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val annAccount = checkNotNull(ann.awaitModel { it.me != null }.me).account
        val room = bob.createRoom("Home")
        ann.joinAndWait(bob.invite(room, 1, 1.days))
        bob.awaitModel { m -> m.rooms.single { it.id == room }.members.size == 2 }

        ann.identity.closeAccount()

        bob.identity.chain(annAccount)
        bob.awaitModel { m -> m.rooms.single { it.id == room }.members.firstOrNull { it.account == annAccount }?.gone == true }
    }

    @Test
    fun onlyTheDeviceThatDeletedTheAccountIsToldItDeletedItEvenAfterARestart() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val account = checkNotNull(phone.awaitModel { it.me != null }.me).account
        val laptop = harness.device("laptop")
        phone.addDevice(laptop.showDeviceCode())
        laptop.awaitModel { it.me != null }

        phone.deleteAccount()

        assertEquals(SessionState.Gone(GoneReason.AccountDeletedHere), phone.awaitModel { it.session is SessionState.Gone }.session)
        laptop.identity.chain(account)
        assertEquals(SessionState.Gone(GoneReason.AccountClosed), laptop.awaitModel { it.session is SessionState.Gone }.session)

        phone.stop()
        val restarted = harness.device("phone", home = phone.home)
        assertEquals(SessionState.Gone(GoneReason.AccountDeletedHere), restarted.awaitModel { it.session is SessionState.Gone }.session)
    }

    @Test
    fun theKeysOfADeletedAccountAreGoneWithNoButtonPressedAndStartOverGivesAFirstRun() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        phone.deleteAccount()
        phone.awaitModel { it.erasing }
        phone.stop()

        val erased = harness.device("phone", home = phone.home)

        assertFalse(File(phone.home.dir, "keys.pb").exists())
        assertFalse(erased.model.value.erasing)
        erased.stop()
        val again = harness.device("phone", home = phone.home)
        assertEquals(SessionState.Gone(GoneReason.AccountDeletedHere), again.model.value.session)

        again.editConfig { it.copy(removed = RemovalReason.REMOVAL_REASON_UNSPECIFIED) }
        again.stop()
        val fresh = harness.device("phone", home = phone.home)
        fresh.createAccount("Ann")
        fresh.awaitModel { it.me != null }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = pace, quick = true)
    }
}
