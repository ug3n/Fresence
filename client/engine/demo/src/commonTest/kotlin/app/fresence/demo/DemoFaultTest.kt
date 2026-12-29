package app.fresence.demo

import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.Connection
import app.fresence.model.LocalFile
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.SessionState
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.model.stickerStacks
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.SampleAvatar
import app.fresence.ui.onboarding.sample.regularModel
import fresence.media.v1.Kind
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

class DemoFaultTest {
    private val clock = DemoClock()

    private fun agent(vararg faults: DemoFault) = FaultedAgent(clock, regularModel(clock.now()), faults.toSet(), servesAgent = true)

    @Test
    fun faultNamesParseAndAnUnknownOneIsNamedInTheError() {
        assertEquals(setOf(DemoFault.OFFLINE, DemoFault.NO_ROOMS), DemoFault.parse("offline, no-rooms"))
        assertEquals(emptySet(), DemoFault.parse(null))
        val error = assertFailsWith<IllegalArgumentException> { DemoFault.parse("offline,flaky") }
        assertTrue("flaky" in error.message.orEmpty())
    }

    @Test
    fun withoutAFaultTheDemoWritesGoThrough() = runTest {
        val agent = agent()

        agent.setRoomName(Sample.friends, "Renamed")

        assertNull(agent.updater)
        assertEquals(Connection.Connected, agent.model.value.connection)
    }

    @Test
    fun anOfflineDemoRefusesPostsMuteIncognitoAndMemberRowsWithOffline() = runTest {
        val agent = agent(DemoFault.OFFLINE)

        assertEquals(Connection.NoNetwork, agent.model.value.connection)
        assertFailsWith<ClientError.Offline> { agent.post(LocalFile("a.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.hours, false) }
        assertFailsWith<ClientError.Offline> { agent.editConfig { it } }
        assertFailsWith<ClientError.Offline> { agent.editAccount(null) { it } }
        assertFailsWith<ClientError.Offline> { agent.setRoomName(Sample.friends, "Renamed") }
        assertFailsWith<ClientError.Offline> { agent.kick(Sample.friends, Sample.theo) }
    }

    @Test
    fun anOfflineDemoRefusesJoinsAccountDeletionPendingWritesKeysAndUploadCancel() = runTest {
        val agent = agent(DemoFault.OFFLINE)
        val write = PendingWrite(PendingKind.Account, PendingTarget.Account, PendingState.Waiting)

        assertFailsWith<ClientError.Offline> { agent.join("https://example.org/join#code") }
        assertFailsWith<ClientError.Offline> { agent.deleteAccount() }
        assertFailsWith<ClientError.Offline> { agent.retryPending(write) }
        assertFailsWith<ClientError.Offline> { agent.cancelPending(write) }
        assertFailsWith<ClientError.Offline> { agent.addIntegrationKey("steam", "key") }
        assertFailsWith<ClientError.Offline> { agent.removeIntegrationKey("steam") }
        assertFailsWith<ClientError.Offline> { agent.cancelUpload(UploadId("upload")) }
        assertFailsWith<ClientError.Offline> { agent.takeBackUpload(UploadId("upload")) }
    }

    @Test
    fun aRejectingDemoAnswersWritesWithNotAllowedWhileTheConnectionStaysUp() = runTest {
        val agent = agent(DemoFault.REJECT)

        assertEquals(Connection.Connected, agent.model.value.connection)
        assertFailsWith<ClientError.NotAllowed> { agent.post(LocalFile("a.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.hours, false) }
        assertFailsWith<ClientError.NotAllowed> { agent.editConfig { it } }
        assertFailsWith<ClientError.NotAllowed> { agent.editAccount(null) { it } }
        assertFailsWith<ClientError.NotAllowed> { agent.setRoomName(Sample.friends, "Renamed") }
    }

    @Test
    fun aDemoWithoutRoomsHoldsAWaitingJoinAndAnInviteThatCreatesTheFirstRoom() = runTest {
        val agent = agent(DemoFault.NO_ROOMS)

        assertEquals(emptyList(), agent.model.value.rooms)
        val join = agent.model.value.pending.single { it.kind == PendingKind.Join }
        assertEquals(PendingState.Waiting, join.state)

        agent.createRoom("Friends")
        assertEquals(1, agent.model.value.rooms.size)
    }

    @Test
    fun aDemoWithoutRoomsAndOfflineRefusesTheInvite() = runTest {
        val agent = agent(DemoFault.NO_ROOMS, DemoFault.OFFLINE)

        assertFailsWith<ClientError.Offline> { agent.createRoom("Friends") }
        assertEquals(emptyList(), agent.model.value.rooms)
    }

    @Test
    fun aRefusedStickerLosesItsRowWhenSentAgainAndTheNoteTooWhenDeleted() = runTest {
        val again = agent(DemoFault.STICKER_REFUSED)
        again.retryPending(again.refusedSticker())
        assertEquals(1, again.ownStickers().size)
        assertTrue(again.model.value.pending.none { it.kind == PendingKind.Sticker })

        val dropped = agent(DemoFault.STICKER_REFUSED)
        dropped.cancelPending(dropped.refusedSticker())
        assertEquals(0, dropped.ownStickers().size)
        assertTrue(dropped.model.value.pending.none { it.kind == PendingKind.Sticker })
    }

    private fun Agent.refusedSticker() = model.value.pending.single { it.kind == PendingKind.Sticker }

    private fun Agent.ownStickers() = model.value.rooms
        .flatMap { room -> model.value.stickerStacks(room.id).values.flatMap { it.shown + it.waiting } }
        .filter { it.author == Sample.me }

    @Test
    fun anAvatarLargeDemoRefusesTheProfilePhotoAsTooLargeAndKeepsTheOldOne() = runTest {
        val agent = agent(DemoFault.AVATAR_LARGE)
        val before = agent.model.value.me!!.content

        val error = assertFailsWith<ClientError.Limit> { agent.setAvatar(null, SampleAvatar) }

        assertEquals("avatar_too_large", error.reason)
        assertEquals(before, agent.model.value.me!!.content)
    }

    @Test
    fun anAfterWaitLimitDemoRefusesServerCallsWithAWaitAndTakesLocalWrites() = runTest {
        val agent = agent(DemoFault.LIMIT_AFTER_WAIT)
        val rooms = agent.model.value.rooms

        val error = assertFailsWith<ClientError.Limit> { agent.createRoom("Trip") }

        assertEquals("rate_limited", error.reason)
        assertNotNull(error.retryAfter)
        assertFailsWith<ClientError.Limit> { agent.invite(Sample.friends, 1, 1.hours) }
        assertFailsWith<ClientError.Limit> { agent.kick(Sample.friends, Sample.theo) }
        assertEquals(rooms, agent.model.value.rooms)
        agent.editConfig { it }
    }

    @Test
    fun aWhenFreedLimitDemoHoldsAPostUntilItIsCancelledAndRefusesTheInvite() = runTest {
        val agent = agent(DemoFault.LIMIT_WHEN_FREED)
        val post = agent.post(LocalFile("a.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.hours, false)

        val row = agent.model.value.pending.single { it.kind == PendingKind.Photo }
        assertEquals("media_quota", assertIs<PendingState.Held>(row.state).error.reason)
        agent.retryPending(row)
        assertEquals(UploadStatus.Failed(ClientError.Limit("media_quota", null)), agent.model.value.media.uploads.single { it.id == post }.status)
        assertEquals("invite_quota", assertFailsWith<ClientError.Limit> { agent.invite(Sample.friends, 1, 1.hours) }.reason)

        agent.cancelPending(row)
        assertTrue(agent.model.value.media.uploads.none { it.id == post })
        assertTrue(agent.model.value.pending.none { it.kind == PendingKind.Photo })
    }

    @Test
    fun aNeverPassingLimitDemoRefusesTheRoomThePostAndTheNewDeviceAndQueuesNothing() = runTest {
        val agent = agent(DemoFault.LIMIT_NEVER)
        val before = agent.model.value

        val room = assertFailsWith<ClientError.Limit> { agent.createRoom("Trip") }
        val post = assertFailsWith<ClientError.Limit> { agent.post(LocalFile("a.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.hours, false) }
        val device = assertFailsWith<ClientError.Limit> { agent.addDevice(agent.newDeviceCode().first()) }

        assertEquals(listOf("room_quota", "media_too_large", "device_quota"), listOf(room, post, device).map { it.reason })
        assertEquals(before, agent.model.value)
    }

    @Test
    fun anAccountWaitDemoStartsWithoutAnAccountAndNeverFinishesMakingOne() = runTest {
        val agent = agent(DemoFault.ACCOUNT_WAIT)

        assertEquals(SessionState.NoAccount, agent.model.value.session)
        val making = launch { agent.createAccount("Nika") }
        advanceUntilIdle()

        assertTrue(making.isActive)
        assertEquals(SessionState.NoAccount, agent.model.value.session)
        making.cancel()
    }

    @Test
    fun anUpdateDemoOffersANewVersionAndDownloadsItInSteps() = runTest {
        val agent = agent(DemoFault.UPDATE)
        val updater = assertNotNull(agent.updater)

        assertEquals(DEMO_UPDATE_VERSION, agent.model.value.catalog.updateOffer)
        assertNull(updater.download.value)
        val updating = async { updater.update() }
        advanceTimeBy(700.milliseconds)
        runCurrent()
        assertNotNull(updater.download.value)
        assertEquals(DEMO_UPDATE_VERSION, updating.await())
        assertNull(updater.download.value)
    }

    @Test
    fun anUpdateDemoThatRejectsFailsTheUpdateWithoutDownloading() = runTest {
        val agent = agent(DemoFault.UPDATE, DemoFault.REJECT)
        val updater = assertNotNull(agent.updater)

        assertIs<ClientError.NotAllowed>(runCatching { updater.update() }.exceptionOrNull())
        assertNull(updater.download.value)
    }
}
