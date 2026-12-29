package app.fresence.client.contract

import app.fresence.client.awaitModel
import app.fresence.client.showDeviceCode
import app.fresence.model.AccountCodeStep
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.GoneReason
import app.fresence.model.LinkCodeSide
import app.fresence.model.MediaId
import app.fresence.model.NoticeId
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.SessionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okio.ByteString.Companion.toByteString
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

abstract class ModelSourceContract : ContractBase() {
    @Test
    @Covers("model")
    fun aNewAgentHasNoAccountAndNoRooms() = contract {
        assertEquals(SessionState.NoAccount, model.value.session)
        assertNull(model.value.me)
        assertTrue(model.value.rooms.isEmpty())
    }

    @Test
    @Covers("model")
    fun theModelShowsTheAccountAndTheRoomsAfterTheyAreMade() = contract {
        signUp("Ann")
        roomNamed("Home")

        assertEquals("Ann", model.value.me?.content?.main_card?.name)
        assertEquals(listOf("Home"), model.value.rooms.map { it.name.value })
    }
}

abstract class AccountEditingContract : ContractBase() {
    @Test
    @Covers("markNoticeRead")
    fun markingANoticeThatIsNotLiveChangesNothing() = contract {
        signUp("Ann")

        markNoticeRead(NoticeId(Random.nextBytes(16).toByteString()))

        assertNull(model.value.serverNotice)
    }

    @Test
    @Covers("createAccount")
    fun signingUpShowsTheNameAndAnOnlineSession() = contract {
        signUp("Ann")

        assertEquals("Ann", model.value.me?.content?.main_card?.name)
        assertEquals(SessionState.Online, model.value.session)
        assertTrue(model.value.rooms.isEmpty())
    }

    @Test
    @Covers("createAccount")
    fun anEmptyNameDoesNotSignUp() = contract {
        assertFailsWith<ClientError.Failed> { createAccount("   ") }

        assertNull(model.value.me)
        assertEquals(SessionState.NoAccount, model.value.session)
    }

    @Test
    @Covers("createAccount")
    fun aSecondAccountOnTheSameDeviceIsNotAllowed() = contract {
        signUp("Ann")

        assertFailsWith<ClientError.Failed> { createAccount("Nika") }

        assertEquals("Ann", model.value.me?.content?.main_card?.name)
    }

    @Test
    @Covers("pickStarterSet")
    fun aPickedSetDressesTheCardAndOneOutOfTheListChangesNothing() = contract {
        signUp("Ann")

        pickStarterSet(1)
        awaitModel(SLOW) { it.me?.content?.main_card?.layout == clockSet }
        pickStarterSet(7)

        assertEquals(clockSet, model.value.me?.content?.main_card?.layout)
    }

    @Test
    @Covers("deleteAccount")
    fun deletingTheAccountEndsTheSessionAsGoneAndLeavesNoAccount() = contract {
        signUp("Ann")
        roomNamed("Home")

        deleteAccount()

        val gone = awaitModel(SLOW) { it.session is SessionState.Gone }
        assertEquals(SessionState.Gone(GoneReason.AccountDeletedHere), gone.session)
        assertEquals(gone.erasing, gone.me != null)
    }

    @Test
    @Covers("deleteAccountOnceOnline", "cancelAccountDeletion")
    fun aWaitingDeletionEndsLikeAnyOtherAndACancelWithNoneWaitingKeepsTheAccount() = contract {
        signUp("Ann")

        cancelAccountDeletion()
        assertEquals("Ann", model.value.me?.content?.main_card?.name)
        deleteAccountOnceOnline()

        val gone = awaitModel(SLOW) { it.session is SessionState.Gone }
        assertEquals(SessionState.Gone(GoneReason.AccountDeletedHere), gone.session)
    }

    @Test
    @Covers("useServer")
    fun anAddressNoServerAnswersAtThrowsOfflineAndKeepsTheAccount() = contract {
        signUp("Ann")
        val before = model.value.server

        assertFailsWith<ClientError.Offline> { useServer("http://127.0.0.1:1") }

        assertEquals(before, model.value.server)
        assertNotNull(model.value.me)
        assertFalse(model.value.serverMoved)
    }

    @Test
    @Covers("editAccount")
    fun editingTheCardNameShowsInTheModelAndInTheRoomsOwnCard() = contract {
        signUp()
        val room = roomNamed("Home")

        editAccount(null) { it.copy(main_card = it.main_card?.copy(name = "Nika")) }

        val model = awaitModel(SLOW) { m -> m.cards[room]?.get(m.me?.account)?.card?.name == "Nika" }
        assertEquals("Nika", model.me?.content?.main_card?.name)
    }

    @Test
    @Covers("editAccount")
    fun twoEditsOneAfterAnotherBothStay() = contract {
        signUp()

        editAccount(null) { it.copy(main_card = it.main_card?.copy(name = "Nika")) }
        editAccount(null) { it.copy(main_card = it.main_card?.copy(name = it.main_card?.name + "!")) }

        assertEquals("Nika!", awaitModel(SLOW) { it.me?.content?.main_card?.name == "Nika!" }.me?.content?.main_card?.name)
    }

    @Test
    @Covers("rename")
    fun renamingShowsInTheModelAndInTheRoomsOwnCard() = contract {
        signUp()
        val room = roomNamed("Home")

        rename("Nika")

        val model = awaitModel(SLOW) { m -> m.cards[room]?.get(m.me?.account)?.card?.name == "Nika" }
        assertEquals("Nika", model.me?.content?.main_card?.name)
    }

    @Test
    @Covers("rename")
    fun aNameSetBeforeTheAccountExistsGoesOnItsCard() = contract {
        rename("Nika")

        createAccount("Ann")

        val me = awaitModel(SLOW) { it.me?.content?.main_card != null }.me
        assertEquals("Nika", me?.content?.main_card?.name)
    }

    @Test
    @Covers("editConfig")
    fun aConfigEditShowsInTheModelAndTheNextEditSeesIt() = contract {
        editConfig { it.copy(launch_shown = true) }
        awaitModel(SLOW) { it.config.launch_shown }

        editConfig { it.copy(season_off = it.launch_shown) }

        val config = awaitModel(SLOW) { it.config.season_off }.config
        assertTrue(config.launch_shown)
    }
}

abstract class PendingWritesContract : ContractBase() {
    private val goneRow = PendingWrite(PendingKind.Account, PendingTarget.Account, PendingState.Waiting)

    @Test
    @Covers("retryPending")
    fun retryingARowThatHasSyncedChangesNothing() = contract {
        signUp()
        val before = model.value

        retryPending(goneRow)

        assertEquals(before.me?.content, model.value.me?.content)
    }

    @Test
    @Covers("cancelPending")
    fun cancellingARowThatHasSyncedChangesNothing() = contract {
        signUp()
        val before = model.value

        cancelPending(goneRow)

        assertEquals(before.me?.content, model.value.me?.content)
    }

    @Test
    @Covers("cancelPending")
    fun aMediaRowCannotBeCancelled() = contract {
        signUp()
        val media = PendingWrite(PendingKind.Delete, PendingTarget.Media(MediaId(Random(3).nextBytes(32).toByteString())), PendingState.Waiting)

        assertFailsWith<ClientError.NotAllowed> { cancelPending(media) }
    }
}

abstract class DeviceLinkingContract : ContractBase() {
    @Test
    @Covers("newDeviceCode")
    fun aNewDeviceShowsACodeTheOtherDeviceCanRead() = contract {
        val code = showDeviceCode()

        assertTrue(code.isNotBlank())
        assertFailsWith<ClientError.InvalidCode> { fresh().also { it.signUp() }.addDevice("not a code") }
    }

    @Test
    @Covers("accountCode", "joinByCode")
    fun aDeviceThatScansTheAccountsCodeJoinsOnceConfirmed() = contract {
        signUp()
        val account = this
        val scanner = fresh()
        coroutineScope {
            val code = CompletableDeferred<String>()
            launch {
                account.accountCode().collect { step ->
                    when (step) {
                        is AccountCodeStep.Code -> code.complete(step.code)
                        is AccountCodeStep.Request -> step.confirm()
                    }
                }
            }
            scanner.joinByCode(code.await()).collect()
        }

        val devices = awaitModel(SLOW) { it.me?.devices?.size == 2 }.me?.devices.orEmpty()
        assertEquals(2, devices.map { it.id }.distinct().size)
    }

    @Test
    @Covers("linkCodeSide", "accountCode")
    fun aCodeSaysWhichDeviceShowsIt() = contract {
        signUp()
        val shownHere = accountCode().filterIsInstance<AccountCodeStep.Code>().first().code

        assertEquals(LinkCodeSide.Account, linkCodeSide(shownHere))
        assertEquals(LinkCodeSide.NewDevice, linkCodeSide(fresh().showDeviceCode()))
        assertFailsWith<ClientError.InvalidCode> { unwrapped { linkCodeSide("not a code") } }
        assertFailsWith<ClientError.InvalidCode> { addDevice(shownHere) }
    }

    @Test
    @Covers("addDevice")
    fun aDeviceAddedByItsCodeShowsInTheAccountsDevices() = contract {
        signUp()
        val code = fresh().showDeviceCode()

        addDevice(code)

        val devices = awaitModel(SLOW) { it.me?.devices?.size == 2 }.me?.devices.orEmpty()
        assertEquals(2, devices.map { it.id }.distinct().size)
    }

    @Test
    @Covers("revokeDevice")
    fun aRevokedDeviceLeavesTheAccountsDevices() = contract {
        signUp()
        addDevice(fresh().showDeviceCode())
        val devices = awaitModel(SLOW) { it.me?.devices?.size == 2 }.me
        val other = checkNotNull(devices).devices.first { it.id != devices.device }

        revokeDevice(other.id)

        val left = awaitModel(SLOW) { it.me?.devices?.size == 1 }.me
        assertEquals(listOf(devices.device), left?.devices?.map { it.id })
    }

    @Test
    @Covers("revokeDevice")
    fun revokingTheDeviceYouAreOnEndsTheSessionAsRevoked() = contract {
        signUp()
        addDevice(fresh().showDeviceCode())
        val me = checkNotNull(awaitModel(SLOW) { it.me?.devices?.size == 2 }.me)

        revokeDevice(me.device)

        val session = awaitModel(SLOW) { it.session is SessionState.Gone }.session
        assertEquals(SessionState.Gone(GoneReason.DeviceRevoked), session)
    }

    @Test
    @Covers("revokeDevice")
    fun theLastDeviceCannotBeRevoked() = contract {
        signUp()
        val me = checkNotNull(model.value.me)

        assertFailsWith<ClientError.Failed> { revokeDevice(me.device) }

        assertEquals(SessionState.Online, model.value.session)
        assertEquals(1, model.value.me?.devices?.size)
    }

    @Test
    @Covers("revokeDevice")
    fun revokingADeviceTheAccountDoesNotHaveIsRejected() = contract {
        signUp()
        val stranger = DeviceId(Random(4).nextBytes(32).toByteString())

        assertFailsWith<ClientError.Failed> { revokeDevice(stranger) }
    }

    @Test
    @Covers("reconnectDevice")
    fun aReconnectedDeviceStaysInTheAccount() = contract {
        signUp()
        addDevice(fresh().showDeviceCode())
        val me = checkNotNull(awaitModel(SLOW) { it.me?.devices?.size == 2 }.me)
        val other = me.devices.first { it.id != me.device }

        reconnectDevice(other.id)

        assertEquals(me.devices.map { it.id }.toSet(), model.value.me?.devices?.map { it.id }?.toSet())
    }

    @Test
    @Covers("reconnectDevice")
    fun reconnectingThisDeviceOrAStrangerIsRejected() = contract {
        signUp()
        val me = checkNotNull(model.value.me)
        val stranger = DeviceId(Random(4).nextBytes(32).toByteString())

        assertFailsWith<ClientError.Failed> { reconnectDevice(me.device) }
        assertFailsWith<ClientError.Failed> { reconnectDevice(stranger) }
    }
}
