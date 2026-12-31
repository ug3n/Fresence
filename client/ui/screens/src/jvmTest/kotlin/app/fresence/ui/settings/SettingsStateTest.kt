package app.fresence.ui.settings

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountLeaving
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.CropRect
import app.fresence.model.GoneReason
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.SessionState
import app.fresence.model.SyncBroken
import app.fresence.model.UpdateDownload
import app.fresence.model.Updater
import app.fresence.model.UploadId
import app.fresence.model.cardFor
import app.fresence.model.ownAvatar
import app.fresence.model.toWire
import app.fresence.ui.LeavingAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.media.PostState
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.room.Lifetime
import app.fresence.uikit.describe
import fresence.content.v1.PersonSettings
import fresence.local.v1.Config
import fresence.local.v1.ViewfinderShape
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class SettingsStateTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)

    private fun TestScope.state() = closing(SettingsState(agent, "0.9.0")).also { runCurrent() }

    private fun view(state: SettingsState) = assertNotNull(state.ui.view)

    private class Gallery(private val path: String? = "portrait.jpg") : PhotoSources {
        override val sources = listOf(PhotoSource.GALLERY)
        override suspend fun pick(source: PhotoSource): String? = path
    }

    @Test
    fun wakeFriendsDefaultsOnAndOnlyEditsThisDevice() = runTestOnMain {
        val state = state()
        val content = agent.model.value.me!!.content
        assertTrue(view(state).wakeFriends)

        state.setWakeFriends(false)
        runCurrent()
        assertTrue(agent.model.value.config.wake_friends_off)
        assertFalse(view(state).wakeFriends)
        assertEquals(content, agent.model.value.me!!.content)

        state.setWakeFriends(true)
        runCurrent()
        assertFalse(agent.model.value.config.wake_friends_off)
        assertTrue(view(state).wakeFriends)
    }

    @Test
    fun theViewfinderIsSquareUntilAShapeIsPickedOnThisDevice() = runTestOnMain {
        val state = state()
        val content = agent.model.value.me!!.content
        assertEquals(ViewfinderShape.VIEWFINDER_SHAPE_UNSPECIFIED, view(state).viewfinder)

        state.setViewfinder(ViewfinderShape.VIEWFINDER_SHAPE_CLOVER)
        runCurrent()
        val stored = Config.ADAPTER.decode(Config.ADAPTER.encode(agent.model.value.config))
        assertEquals(ViewfinderShape.VIEWFINDER_SHAPE_CLOVER, stored.viewfinder_shape)
        assertEquals(ViewfinderShape.VIEWFINDER_SHAPE_CLOVER, view(state).viewfinder)
        assertEquals(content, agent.model.value.me!!.content)
    }

    @Test
    fun theLocalApiSwitchWritesTheDeviceConfig() = runTestOnMain {
        val state = state()
        assertFalse(view(state).localApi)

        state.setLocalApi(true)
        runCurrent()
        assertTrue(agent.model.value.config.local_api)
        assertTrue(view(state).localApi)

        state.setLocalApi(false)
        runCurrent()
        assertFalse(agent.model.value.config.local_api)
    }

    @Test
    fun pickingAndSavingWritesTheMainAvatarOnce() = runTestOnMain {
        var writes = 0
        val crops = mutableListOf<CropRect>()
        val recording = object : Agent by agent {
            override suspend fun avatar(path: String, crop: CropRect): ByteArray {
                assertEquals("portrait.jpg", path)
                crops += crop
                return agent.avatar(path, crop)
            }
            override suspend fun setAvatar(room: RoomId?, image: ByteString) {
                assertNull(room)
                writes++
                agent.setAvatar(room, image)
            }
        }
        val state = closing(SettingsState(recording, "test"))
        val rooms = agent.model.value.me!!.content.room_cards
        state.editAvatar()
        state.avatar.pick(Gallery(), PhotoSource.GALLERY)
        runCurrent()
        val preview = assertNotNull(state.avatar.ui.preview)
        assertEquals(0, writes)

        val rect = CropRect(2, 3, 16)
        state.avatar.save(rect)
        state.avatar.save(rect)
        runCurrent()

        assertEquals(1, writes)
        assertEquals(listOf(rect.copy(referenceSide = maxOf(preview.image.width, preview.image.height))), crops)
        val content = agent.model.value.me!!.content
        assertTrue(content.ownAvatar().size > 0)
        assertEquals(rooms, content.room_cards)
        assertNull(state.avatar.ui.preview)
    }

    @Test
    fun backFromTheCropReturnsToThePhotoPageAndBackFromThePageClosesIt() = runTestOnMain {
        val state = state()
        state.editAvatar()
        state.avatar.pick(Gallery(), PhotoSource.GALLERY)
        runCurrent()
        assertNotNull(state.avatar.ui.preview)

        state.avatar.back()

        assertNull(state.avatar.ui.preview)
        assertTrue(state.avatar.ui.open)
        state.avatar.back()
        assertFalse(state.avatar.ui.open)
    }

    @Test
    fun aPickerThatReturnsNothingLeavesThePhotoPageOpen() = runTestOnMain {
        val state = state()
        state.editAvatar()

        state.avatar.pick(Gallery(null), PhotoSource.GALLERY)
        runCurrent()

        assertTrue(state.avatar.ui.open)
        assertFalse(state.avatar.ui.working)
    }

    @Test
    fun cancellingTheCropOrThePickerWritesNothing() = runTestOnMain {
        val state = state()
        val before = agent.model.value.me
        state.editAvatar()
        state.avatar.pick(Gallery(), PhotoSource.GALLERY)
        runCurrent()
        assertNotNull(state.avatar.ui.preview)
        state.avatar.cancel()
        state.avatar.save(CropRect(0, 0, 16))
        state.editAvatar()
        state.avatar.pick(Gallery(null), PhotoSource.GALLERY)
        runCurrent()

        assertEquals(before, agent.model.value.me)
        assertNull(state.avatar.ui.preview)
    }

    @Test
    fun undoBringsARemovedAvatarBack() = runTestOnMain {
        val photo = agentAvatar()
        agent.setAvatar(null, photo)
        val state = state()
        state.editAvatar()

        state.avatar.remove()
        runCurrent()
        assertEquals(ByteString.EMPTY, agent.model.value.me!!.content.ownAvatar())
        assertTrue(state.avatar.ui.open, "the page stays to offer undo")

        state.avatar.undoRemove()
        runCurrent()
        assertEquals(photo, agent.model.value.me!!.content.ownAvatar())
        assertNull(state.avatar.ui.removed)
    }

    @Test
    fun leavingThePhotoPageEndsTheUndo() = runTestOnMain {
        agent.setAvatar(null, agentAvatar())
        val state = state()
        state.editAvatar()
        state.avatar.remove()
        runCurrent()

        state.avatar.cancel()
        state.editAvatar()
        state.avatar.undoRemove()
        runCurrent()

        assertEquals(ByteString.EMPTY, agent.model.value.me!!.content.ownAvatar())
    }

    @Test
    fun aRefusedRemovalKeepsThePhotoAndOffersNoUndo() = runTestOnMain {
        val photo = agentAvatar()
        agent.setAvatar(null, photo)
        val refusing = object : Agent by agent {
            override suspend fun setAvatar(room: RoomId?, image: ByteString) = throw ClientError.Offline
        }
        val state = closing(SettingsState(refusing, "test"))
        state.editAvatar()
        state.avatar.remove()
        runCurrent()

        assertNull(state.avatar.ui.removed)
        assertEquals(photo, agent.model.value.me!!.content.ownAvatar())
    }

    @Test
    fun removingTheMainAvatarClearsItInOneWrite() = runTestOnMain {
        agent.setAvatar(null, agentAvatar())
        val state = state()
        val before = agent.model.value.me!!
        state.editAvatar()
        state.avatar.remove()
        state.avatar.remove()
        runCurrent()

        val after = agent.model.value.me!!
        assertEquals(before.contentSeq, after.contentSeq)
        assertEquals(okio.ByteString.EMPTY, after.content.ownAvatar())
        assertEquals(before.content.room_cards, after.content.room_cards)
    }

    private suspend fun agentAvatar() = agent.avatar("sample", CropRect(0, 0, 32)).toByteString()

    @Test
    fun refusalsKeepContentAndOfferTheExistingNotice() = runTestOnMain {
        for (stage in listOf("preview", "encode")) {
            val refusal = if (stage == "preview") ClientError.Failed("photo_unreadable") else ClientError.Limit("avatar_too_large", null)
            val refusing = object : Agent by agent {
                override suspend fun avatarPreview(path: String): ByteArray = if (stage == "preview") throw refusal else agent.avatarPreview(path)
                override suspend fun avatar(path: String, crop: CropRect): ByteArray = if (stage == "encode") throw refusal else agent.avatar(path, crop)
            }
            val state = closing(SettingsState(refusing, "test"))
            val before = agent.model.value.me
            state.editAvatar()
            state.avatar.pick(Gallery(), PhotoSource.GALLERY)
            runCurrent()
            if (stage != "preview") {
                state.avatar.save(CropRect(0, 0, 16))
                runCurrent()
            }
            assertEquals(before, agent.model.value.me)
            if (stage == "preview") {
                assertEquals(AvatarPickFailure(PhotoSource.GALLERY, unreadable = true), state.avatar.ui.pickFailure)
                assertEquals(emptyList(), state.avatar.ui.failures)
                assertNull(state.avatar.ui.saveFailure)
            } else {
                assertEquals(AvatarSaveFailure.TOO_LARGE, state.avatar.ui.saveFailure)
                assertNotNull(state.avatar.ui.preview)
                assertEquals(emptyList(), state.avatar.ui.failures)
            }
            assertTrue(describe(refusal).isNotBlank())
        }
    }

    @Test
    fun anInvalidAvatarIsRefusedAndTheOwnRowKeepsTheCheckedMainAvatar() = runTestOnMain {
        val state = state()
        assertNull(view(state).avatar)
        val avatar = agent.avatar("sample", CropRect(0, 0, 32)).toByteString()

        agent.setAvatar(null, avatar)
        runCurrent()

        assertEquals(avatar, view(state).avatar?.bytes)
        assertFailsWith<ClientError.Failed> { agent.setAvatar(null, "broken".encodeUtf8()) }
        runCurrent()
        assertEquals(avatar, view(state).avatar?.bytes)
    }

    @Test
    fun theTopLevelShowsTheAccountAndThisDevice() = runTestOnMain {
        val view = view(state())

        assertEquals(Sample.ME_NAME, view.name)
        assertEquals(6, view.tag.length)
        assertEquals(agent.model.value.rooms.size, view.rooms)
        assertTrue(view.rooms >= 3)
        assertEquals(listOf("Work PC", "Pixel"), view.deviceNames)
        assertEquals("Work PC", view.deviceName)
        assertEquals(1, view.hidden)
        assertEquals(Lifetime.HALF_DAY, view.photo)
        assertEquals(Lifetime.DAY, view.clip)
        assertFalse(view.canUpdate)
    }

    @Test
    fun theLifetimeSettingsShowsIsTheOneAPostGets() = runTestOnMain {
        val posted = mutableListOf<Duration>()
        val recording = object : Agent by agent {
            override suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId {
                posted += ttl
                throw ClientError.Offline
            }
        }
        val settings = state()
        val post = closing(PostState(recording, Sample.friends, clock, null)).also { runCurrent() }
        fun both(ttl: Duration) = PersonSettings(photo_ttl = ttl.toWire(), clip_ttl = ttl.toWire())
        val cases = listOf(
            PersonSettings() to Lifetime.DAY,
            PersonSettings(media_ttl = 1.hours.toWire()) to Lifetime.HOUR,
            both(Duration.ZERO) to Lifetime.DAY,
            both((-1).hours) to Lifetime.DAY,
            both(5.hours) to Lifetime.HOUR,
            both(500.milliseconds) to Lifetime.HOUR,
        )

        for ((stored, lifetime) in cases) {
            agent.editAccount(null) { it.copy(settings = stored) }
            for (kind in listOf(MediaKind.KIND_PHOTO, MediaKind.KIND_CLIP)) {
                post.prepare(LocalFile("a.jpg"), kind)
                post.send()
                runCurrent()
                val shown = if (kind == MediaKind.KIND_PHOTO) view(settings).photo else view(settings).clip
                assertEquals(lifetime, shown, "$kind shown for $stored")
                assertEquals(lifetime.duration, posted.removeLast(), "$kind posted for $stored")
            }
        }
    }

    @Test
    fun renamingChangesTheNameFriendsSeeInEveryRoom() = runTestOnMain {
        val state = state()

        state.startRename()
        assertTrue(state.ui.renaming)
        state.rename("  Nika B  ")
        runCurrent()

        assertFalse(state.ui.renaming)
        assertEquals("Nika B", view(state).name)
        val content = assertNotNull(agent.model.value.me).content
        agent.model.value.rooms.forEach { assertEquals("Nika B", cardFor(content, it.id).name) }
    }

    @Test
    fun anEmptyOrUnchangedNameChangesNothing() = runTestOnMain {
        val state = state()
        val seq = agent.model.value.me!!.contentSeq

        state.rename("   ")
        state.rename(Sample.ME_NAME)
        runCurrent()

        assertEquals(seq, agent.model.value.me!!.contentSeq)
    }

    @Test
    fun cancellingTheConfirmationDeletesNothing() = runTestOnMain {
        val state = state()

        state.askDelete()
        assertTrue(state.ui.deleting)
        state.cancelDelete()
        state.confirmDelete()
        runCurrent()

        assertFalse(state.ui.deleting)
        assertEquals(SessionState.Online, agent.model.value.session)
    }

    @Test
    fun confirmingDeletesTheAccountAndSignsOut() = runTestOnMain {
        val state = state()

        state.askDelete()
        state.confirmDelete()
        runCurrent()

        assertEquals(SessionState.Gone(GoneReason.AccountDeletedHere), agent.model.value.session)
        assertEquals(null, state.ui.view)
    }

    @Test
    fun aRefusedAccountDeletionOffersNoRetryAndGoesOnceConfirmedAgain() = runTestOnMain {
        val leaving = LeavingAgent(agent)
        val state = closing(SettingsState(leaving, "0.9.0")).also { runCurrent() }
        deletes(state)
        leaving.ends(ClientError.Failed("refused"))
        runCurrent()

        val failed = state.ui.failed.getValue(SettingsRow.DELETE)
        assertEquals(ClientError.Failed("refused"), failed.error)
        assertNull(view(state).leaving)
        assertNull(failed.retry)

        deletes(state)
        leaving.deletes()
        runCurrent()
        assertNull(state.ui.view)
        assertEquals(emptyMap(), state.ui.failed)
    }

    private fun TestScope.deletes(state: SettingsState) {
        state.askDelete()
        state.confirmDelete()
        runCurrent()
    }

    @Test
    fun aWaitingDeletionShowsOnAPageOpenedLaterAndIsCancelledFromIt() = runTestOnMain {
        val leaving = LeavingAgent(agent)
        val first = closing(SettingsState(leaving, "0.9.0")).also { runCurrent() }
        deletes(first)
        leaving.moves(AccountLeaving.WAITING)
        first.close()
        runCurrent()

        val second = closing(SettingsState(leaving, "0.9.0")).also { runCurrent() }
        assertEquals(AccountLeaving.WAITING, view(second).leaving)
        second.cancelDeletion()
        runCurrent()

        assertNull(view(second).leaving)
    }

    @Test
    fun aCancelledDeletionSaysNothingAndCanBeConfirmedAgain() = runTestOnMain {
        val leaving = LeavingAgent(agent)
        val state = closing(SettingsState(leaving, "0.9.0")).also { runCurrent() }
        deletes(state)
        leaving.moves(AccountLeaving.WAITING)
        state.cancelDeletion()
        runCurrent()

        assertNull(view(state).leaving)
        assertEquals(emptyMap(), state.ui.failed)
        assertFalse(state.ui.working)

        deletes(state)
        assertEquals(AccountLeaving.CHECKING, view(state).leaving)
        assertEquals(listOf<String?>(null, null), leaving.asked)
    }

    @Test
    fun aDeletionThatRunsIsNotAskedForAgainAndASentOneIsNotCancelled() = runTestOnMain {
        val leaving = LeavingAgent(agent)
        val state = closing(SettingsState(leaving, "0.9.0")).also { runCurrent() }
        deletes(state)
        leaving.moves(AccountLeaving.SENT)
        runCurrent()

        state.askDelete()
        state.cancelDeletion()
        runCurrent()

        assertFalse(state.ui.deleting)
        assertEquals(AccountLeaving.SENT, view(state).leaving)
    }

    @Test
    fun deleteNeedsTheConfirmationFirst() = runTestOnMain {
        val state = state()

        state.confirmDelete()
        runCurrent()

        assertEquals(SessionState.Online, agent.model.value.session)
    }

    @Test
    fun aPhotoLifetimeChangeLeavesTheClipOne() = runTestOnMain {
        val state = state()

        state.setLifetime(MediaKind.KIND_PHOTO, Lifetime.HOUR)
        runCurrent()

        assertEquals(Lifetime.HOUR, view(state).photo)
        assertEquals(Lifetime.DAY, view(state).clip)
        assertEquals(1.hours, assertNotNull(agent.model.value.me).content.settings?.photo_ttl?.getSeconds()?.seconds)
    }

    @Test
    fun aClipLifetimeChangeLeavesThePhotoOne() = runTestOnMain {
        val state = state()

        state.setLifetime(MediaKind.KIND_CLIP, Lifetime.HALF_DAY)
        runCurrent()

        assertEquals(Lifetime.HALF_DAY, view(state).clip)
        assertEquals(Lifetime.HALF_DAY, view(state).photo)
    }

    @Test
    fun anUpdaterShowsItsDownloadAndTheInstalledVersion() = runTestOnMain {
        val updater = FakeUpdater()
        val state = closing(SettingsState(UpdatingAgent(agent, updater), "0.9.0")).also { runCurrent() }
        assertTrue(view(state).canUpdate)

        state.update()
        updater.download.value = UpdateDownload(5, 10)
        runCurrent()

        assertTrue(state.ui.updating)
        assertEquals(UpdateDownload(5, 10), state.ui.download)

        updater.result.complete("1.0.0")
        runCurrent()

        assertFalse(state.ui.updating)
        assertEquals("1.0.0", state.ui.updatingTo)
        assertTrue(state.ui.failed.isEmpty())
    }

    @Test
    fun comingBackToTheUpdatesScreenShowsTheRunningUpdateAndItsFailure() = runTestOnMain {
        val updater = FakeUpdater().apply { running = true }
        val state = closing(SettingsState(UpdatingAgent(agent, updater), "0.9.0")).also { runCurrent() }

        assertTrue(state.ui.updating)

        updater.result.completeExceptionally(ClientError.Offline)
        runCurrent()

        assertFalse(state.ui.updating)
        assertEquals(setOf(SettingsRow.UPDATE), state.ui.failed.keys)
    }

    @Test
    fun aFailedUpdateLeavesNoUpdatingVersionAndOnlyTheUpdateRowFailed() = runTestOnMain {
        val updater = FakeUpdater()
        val state = closing(SettingsState(UpdatingAgent(agent, updater), "0.9.0")).also { runCurrent() }

        state.update()
        runCurrent()
        assertNull(state.ui.updatingTo)

        updater.result.completeExceptionally(ClientError.Offline)
        runCurrent()

        assertNull(state.ui.updatingTo)
        assertFalse(state.ui.updating)
        assertEquals(setOf(SettingsRow.UPDATE), state.ui.failed.keys)
    }

    private fun TestScope.syncing(broken: SyncBroken?): SettingsState {
        val model = sampleModel(clock.now())
        val sample = SampleAgent(clock, model.copy(me = model.me!!.copy(syncBroken = broken)))
        return closing(SettingsState(sample, "0.9.0")).also { runCurrent() }
    }

    @Test
    fun theSyncStripShowsOnlyWhenTheAccountGroupIsRefusedAndANewAccountIsOffered() = runTestOnMain {
        assertFalse(view(syncing(null)).pairNewAccount)
        assertFalse(view(syncing(SyncBroken("refused", pairNewAccount = false))).pairNewAccount)
        assertTrue(view(syncing(SyncBroken("refused", pairNewAccount = true))).pairNewAccount)
    }

    private fun refusedEverywhere(devices: Int): SampleAgent {
        val model = sampleModel(clock.now())
        val me = model.me!!
        val own = me.devices.sortedByDescending { it.id == me.device }.take(devices)
        assertEquals(devices, own.size)
        return SampleAgent(clock, model.copy(me = me.copy(devices = own, syncBroken = SyncBroken("refused", pairNewAccount = true))))
    }

    @Test
    fun tappingTheSyncStripAsksBeforeLeavingTheAccount() = runTestOnMain {
        val agent = refusedEverywhere(devices = 1)
        val state = closing(SettingsState(agent, "0.9.0")).also { runCurrent() }

        state.askPairNewAccount()
        runCurrent()
        assertTrue(state.ui.pairing)

        state.cancelPairNewAccount()
        state.pairNewAccount()
        runCurrent()
        assertEquals(SessionState.Online, agent.model.value.session)

        state.askPairNewAccount()
        state.pairNewAccount()
        runCurrent()
        assertEquals(SessionState.Gone(GoneReason.AccountDeletedHere), agent.model.value.session)
        assertTrue(agent.model.value.config.linking)
        assertFalse(state.ui.pairing)
        assertTrue(state.ui.failed.isEmpty())
    }

    @Test
    fun aNewAccountOnOneOfTwoDevicesLeavesTheOtherSignedIn() = runTestOnMain {
        val sample = refusedEverywhere(devices = 2)
        var deletes = 0
        val agent = object : Agent by sample {
            override suspend fun deleteAccount() {
                deletes++
            }
        }
        val state = closing(SettingsState(agent, "0.9.0")).also { runCurrent() }

        state.askPairNewAccount()
        state.pairNewAccount()
        runCurrent()

        assertTrue(state.ui.failed.isEmpty())
        assertEquals(SessionState.Gone(GoneReason.DeviceRevoked), agent.model.value.session)
        assertTrue(agent.model.value.config.linking)
        assertEquals(0, deletes)
    }

    @Test
    fun withoutTheStripPairingANewAccountDoesNothing() = runTestOnMain {
        val state = syncing(null)
        state.pairNewAccount()
        runCurrent()
        assertNotNull(state.ui.view)
    }
}

private class FakeUpdater : Updater {
    override val download = MutableStateFlow<UpdateDownload?>(null)
    val result = CompletableDeferred<String>()
    override var running = false

    override suspend fun update(): String = result.await()
}

private class UpdatingAgent(base: Agent, override val updater: Updater) : Agent by base
