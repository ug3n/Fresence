package app.fresence.ui.rooms

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.demo.withFriendAvatar
import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.CropRect
import app.fresence.model.InviteSeq
import app.fresence.model.RoomId
import app.fresence.model.cardFor
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.model.IncognitoChoice
import app.fresence.ui.model.MemberPresence
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.SampleAvatar
import app.fresence.ui.onboarding.sample.sampleModel
import fresence.content.v1.Avatar
import fresence.content.v1.Content
import fresence.local.v1.Config
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

class RoomPageStateTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)

    private fun TestScope.page(room: app.fresence.model.RoomId = Sample.friends, on: Agent = agent) =
        closing(RoomPageState(on, room, clock)).also { runCurrent() }

    private fun RoomPageState.row(account: AccountId) = ui.page!!.members.single { it.account == account }

    private class OfflineOnce(private val on: SampleAgent) : Agent by on {
        private var calls = 0

        private fun gate() {
            if (calls++ == 0) throw ClientError.Offline
        }

        override suspend fun kick(room: RoomId, account: AccountId) = gate().also { on.kick(room, account) }
        override suspend fun leave(room: RoomId) = gate().also { on.leave(room) }
        override suspend fun revokeInvite(room: RoomId, invite: InviteSeq) = gate().also { on.revokeInvite(room, invite) }
    }

    private fun TestScope.offlineThenOnline(start: RoomPageState.() -> Unit, settled: RoomPageState.() -> Boolean) {
        val page = page(on = OfflineOnce(agent))

        page.start()
        runCurrent()

        val event = assertIs<RoomPageEvent.Failed>(page.ui.events.single())
        assertEquals(ClientError.Offline, event.error)
        assertFalse(page.ui.working)
        assertFalse(page.settled())
        assertNull(event.retry)
        page.consumed(event)
        page.start()
        runCurrent()
        assertTrue(page.settled())
        assertEquals(emptyList(), page.ui.events)
    }

    @Test
    fun removeOfflineOffersNoRetry() = runTestOnMain {
        offlineThenOnline({
            askRemove(Sample.nora)
            confirmRemove()
        }) { ui.page!!.members.none { it.account == Sample.nora } }
    }

    @Test
    fun revokeInviteOfflineOffersNoRetry() = runTestOnMain {
        offlineThenOnline({ revoke(ui.page!!.invites.first().seq) }) { ui.page!!.invites.none { it.seq.value == 1L } }
    }

    @Test
    fun leaveOfflineOffersNoRetry() = runTestOnMain {
        offlineThenOnline({ leave() }) { ui.closed }
    }

    private class Offline(on: Agent) : Agent by on {
        override suspend fun kick(room: RoomId, account: AccountId) = throw ClientError.Offline
        override suspend fun leave(room: RoomId) = throw ClientError.Offline
        override suspend fun revokeInvite(room: RoomId, invite: InviteSeq) = throw ClientError.Offline
        override suspend fun editConfig(edit: (Config) -> Config) = throw ClientError.Offline
        override suspend fun editAccount(basedOn: AccountContent?, edit: (AccountContent) -> AccountContent) = throw ClientError.Offline
        override suspend fun setRoomName(room: RoomId, name: String) = throw ClientError.Offline
    }

    @Test
    fun aPressThatFailsOfflineIsSaidAtTheControlThatWasPressed() = runTestOnMain {
        val invite = page().ui.page!!.invites.first().seq
        val presses = listOf<Pair<RoomPageSource, RoomPageState.() -> Unit>>(
            RoomPageSource.Leave to {
                askLeave()
                leave()
            },
            RoomPageSource.Member(Sample.me) to {
                openMember(Sample.me)
                askLeave()
                leave()
            },
            RoomPageSource.Member(Sample.nora) to {
                askRemove(Sample.nora)
                confirmRemove()
            },
            RoomPageSource.Invite(invite) to { revoke(invite) },
            RoomPageSource.Mute to { setMuted(true) },
            RoomPageSource.Incognito to { hide(IncognitoChoice.HOUR) },
            RoomPageSource.Incognito to { show() },
        )
        for ((control, press) in presses) {
            val page = page(on = Offline(agent))
            page.press()
            runCurrent()
            assertEquals(control, assertIs<RoomPageEvent.Failed>(page.ui.events.single()).source)
        }

        val renaming = page(on = Offline(agent))
        renaming.startRename()
        renaming.rename("Lisbon trip")
        runCurrent()
        assertTrue(renaming.ui.renaming)
        assertNotNull(renaming.ui.renameRetry)
        assertEquals(emptyList(), renaming.ui.events)
    }

    @Test
    fun aRefusedLeaveIsSaidOnceAlsoAfterLeavingFromTheOtherRow() = runTestOnMain {
        val page = page(on = Offline(agent))
        page.askLeave()
        page.leave()
        runCurrent()

        page.openMember(Sample.me)
        page.askLeave()
        page.leave()
        runCurrent()

        assertEquals(RoomPageSource.Member(Sample.me), page.ui.events.single().source)
    }

    @Test
    fun roomRowsAndHomeCardsCarryOnlyCheckedAvatars() = runTestOnMain {
        val avatar = agent.avatar("sample", CropRect(0, 0, 32)).toByteString()
        agent.setAvatar(null, avatar)
        val model = agent.model.value.withFriendAvatar(Sample.friends, Sample.theo, SampleAvatar, clock.now())
        val entries = model.feed.getValue(Sample.friends)
        val theo = entries.first { it.author == Sample.theo && it.content.avatar != null }
        val incoming = entries.filterNot { it === theo } + listOf(
            theo.copy(content = Content(avatar = Avatar(image = avatar))),
            theo.copy(author = Sample.maya, content = Content(avatar = Avatar(image = "broken".encodeUtf8()))),
        )
        val on = SampleAgent(clock, model.copy(feed = model.feed + (Sample.friends to incoming)))

        val page = page(on = on)
        val home = assertNotNull(roomUi(on.model.value, Sample.friends, clock.now())).cards.filterIsInstance<PersonUi>()

        for (account in listOf(Sample.me, Sample.theo)) {
            assertEquals(avatar, page.row(account).avatar?.bytes)
            assertEquals(avatar, home.single { it.account == account }.card.avatar?.bytes)
        }
        assertNull(page.row(Sample.maya).avatar)
        assertNull(home.single { it.account == Sample.maya }.card.avatar)
    }

    @Test
    fun everyMemberSeesTheRoomWithWhatTheyMayDoToOthers() = runTestOnMain {
        val page = checkNotNull(page().ui.page)

        assertEquals("Friends", page.name)
        assertEquals(listOf(Sample.me, Sample.theo, Sample.maya, Sample.jonas, Sample.ilya, Sample.nora, Sample.mira), page.members.map { it.account })
        val (me, theo, maya, jonas, ilya) = page.members
        assertEquals(MemberRow(Sample.me, Sample.ME_NAME, me = true, gone = false, MemberPresence.Online, listOf(MemberAction.Leave), admin = true), me)
        assertEquals(listOf(MemberAction.MakeAdmin, MemberAction.Remove), theo.actions)
        assertEquals(MemberPresence.Online, theo.presence)
        assertEquals(listOf(MemberAction.MakeAdmin, MemberAction.Remove), maya.actions)
        assertEquals(MemberPresence.Hidden, jonas.presence)
        assertEquals(MemberPresence.LastSeen(clock.now() - 3.hours), ilya.presence)
        val mira = page.members.last()
        assertTrue(mira.gone)
        assertEquals(listOf(MemberAction.Remove), mira.actions)
        assertEquals(listOf(1L, 2L), page.invites.map { it.seq.value }, "revoked and expired links are not listed")
        assertEquals("Maya", page.invites[0].createdBy)
        assertTrue(page.invites[1].mine)
        assertTrue(page.canInvite)
        assertTrue(page.canRename)
    }

    private fun asMember(mayInvite: Boolean): SampleAgent {
        val model = sampleModel(clock.now())
        val rooms = model.rooms.map { room ->
            if (room.id == Sample.friends) room.copy(members = room.members.map { it.copy(admin = it.account == Sample.maya) }, mayInvite = mayInvite) else room
        }
        return SampleAgent(clock, model.copy(rooms = rooms))
    }

    @Test
    fun aMemberWhoIsNotAnAdminIsNotOfferedToRenameTheRoomOrRemovePeople() = runTestOnMain {
        val page = checkNotNull(page(on = asMember(mayInvite = true)).ui.page)

        assertFalse(page.canRename)
        assertTrue(page.canInvite)
        assertEquals(listOf(MemberAction.Leave), page.members.first { it.me }.actions)
        assertTrue(page.members.filterNot { it.me }.all { it.actions.isEmpty() })
    }

    @Test
    fun aMemberOfARoomWhereOnlyAdminsInviteIsNotOfferedToInvite() = runTestOnMain {
        assertFalse(checkNotNull(page(on = asMember(mayInvite = false)).ui.page).canInvite)
    }

    @Test
    fun aRoomThatStillWaitsForItsInviterOpensItsPageAndCanBeLeft() = runTestOnMain {
        val model = sampleModel(clock.now())
        val waiting = model.copy(rooms = model.rooms.map { if (it.id == Sample.bookClub) it.copy(members = emptyList()) else it })
        val page = page(Sample.bookClub, on = SampleAgent(clock, waiting))

        val shown = assertNotNull(page.ui.page)
        assertEquals(listOf(listOf(MemberAction.Leave)), shown.members.map { it.actions })
        assertFalse(shown.canRename)
        assertFalse(shown.canInvite)

        page.leave()
        runCurrent()
        assertTrue(page.ui.closed)
        assertEquals(emptyList(), page.ui.events)
    }

    @Test
    fun removingAMemberDropsThemFromTheRoom() = runTestOnMain {
        val page = page()

        page.openMember(Sample.theo)
        assertEquals(Sample.theo, page.ui.sheetMember?.account)
        page.askRemove(Sample.theo)
        assertNull(page.ui.sheet)
        assertEquals(Removal(Sample.theo, "Theo"), page.ui.removing)
        page.confirmRemove()
        runCurrent()
        assertTrue(page.ui.page!!.members.none { it.account == Sample.theo })
        assertEquals(emptyList(), page.ui.events)
    }

    @Test
    fun cancellingTheRemoveDialogKeepsTheMember() = runTestOnMain {
        val page = page()

        page.askRemove(Sample.theo)
        page.cancelRemove()
        runCurrent()

        assertNull(page.ui.removing)
        assertNotNull(page.row(Sample.theo))
    }

    @Test
    fun renameTrimsAndIgnoresABlankName() = runTestOnMain {
        val page = page()

        page.startRename()
        assertTrue(page.ui.renaming)
        page.rename("  Lisbon trip  ")
        runCurrent()
        assertFalse(page.ui.renaming)
        assertEquals("Lisbon trip", page.ui.page!!.name)

        page.startRename()
        page.rename("   ")
        runCurrent()
        assertEquals("Lisbon trip", page.ui.page!!.name)
    }

    @Test
    fun aMuteThatEndsWhileTheNameIsTypedKeepsTheFieldOpen() = runTestOnMain {
        val page = page()

        page.setMuted(true)
        page.startRename()
        runCurrent()

        assertTrue(page.ui.page!!.muted)
        assertTrue(page.ui.renaming)
    }

    @Test
    fun revokeReachesTheRoom() = runTestOnMain {
        val page = page()

        page.revoke(page.ui.page!!.invites.first().seq)
        runCurrent()

        assertEquals(listOf(2L), page.ui.page!!.invites.map { it.seq.value })
    }

    @Test
    fun anInviteStaysUntilTheRevokeIsConfirmed() = runTestOnMain {
        val page = page()
        val seq = page.ui.page!!.invites.first().seq

        page.askRevoke(seq)
        runCurrent()
        assertEquals(seq, page.ui.revoking)
        assertTrue(page.ui.page!!.invites.any { it.seq == seq })

        page.cancelRevoke()
        page.confirmRevoke()
        runCurrent()
        assertNull(page.ui.revoking)
        assertTrue(page.ui.page!!.invites.any { it.seq == seq })

        page.askRevoke(seq)
        page.confirmRevoke()
        runCurrent()
        assertNull(page.ui.revoking)
        assertTrue(page.ui.page!!.invites.none { it.seq == seq })
    }

    @Test
    fun theRoomIsNotLeftUntilTheLeaveIsConfirmed() = runTestOnMain {
        val page = page()

        page.askLeave()
        runCurrent()
        assertTrue(page.ui.leaving)
        assertFalse(page.ui.closed)

        page.cancelLeave()
        runCurrent()
        assertFalse(page.ui.leaving)
        assertFalse(page.ui.closed)

        page.askLeave()
        page.leave()
        runCurrent()
        assertTrue(page.ui.closed)
    }

    @Test
    fun aDoubleTappedLeaveConfirmLeavesTheRoomOnce() = runTestOnMain {
        val left = mutableListOf<RoomId>()
        val counting = object : Agent by agent {
            override suspend fun leave(room: RoomId) {
                left += room
                agent.leave(room)
            }
        }
        val page = page(on = counting)

        page.askLeave()
        page.leave()
        page.leave()
        runCurrent()

        assertEquals(listOf(Sample.friends), left)
    }

    @Test
    fun muteIsKeptOnThisDeviceAndOnlyForThisRoom() = runTestOnMain {
        val page = page()
        assertFalse(page.ui.page!!.muted)

        page.setMuted(true)
        runCurrent()

        assertTrue(page.ui.page!!.muted)
        assertEquals(listOf(Sample.friends.bytes.hex()), agent.model.value.config.muted_rooms)
        assertFalse(page(Sample.office).ui.page!!.muted)
        page.setMuted(false)
        runCurrent()
        assertFalse(page.ui.page!!.muted)
        assertEquals(emptyList(), agent.model.value.config.muted_rooms)
    }

    @Test
    fun incognitoOfOneRoomSealsItsCardForTheChosenTimeAndShowUpEndsIt() = runTestOnMain {
        val page = page()
        assertNull(page.ui.page!!.hidden)

        page.openIncognito()
        assertTrue(page.ui.incognitoOpen)
        page.hide(IncognitoChoice.HOUR)
        runCurrent()

        assertTrue(page.ui.incognitoOpen && page.ui.incognitoClosing, "the sheet stays to play its leave")
        page.closeIncognito()
        assertFalse(page.ui.incognitoOpen || page.ui.incognitoClosing)
        val content = agent.model.value.me!!.content
        assertEquals(clock.now() + 1.hours, page.ui.page!!.hidden!!.until)
        assertNotNull(cardFor(content, Sample.friends).incognito)
        assertNull(cardFor(content, Sample.office).incognito)

        page.show()
        runCurrent()
        assertNull(page.ui.page!!.hidden)
        assertEquals(emptyMap(), agent.model.value.me!!.content.room_incognito)
    }

    @Test
    fun aFailureArrivesOnceAsAnEvent() = runTestOnMain {
        val page = page()

        page.revoke(InviteSeq(99))
        runCurrent()

        val event = assertIs<RoomPageEvent.Failed>(page.ui.events.single())
        assertIs<ClientError.Failed>(event.error)
        assertFalse(page.ui.working)
        page.consumed(event)
        assertEquals(emptyList(), page.ui.events)
    }
}
