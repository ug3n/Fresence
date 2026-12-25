package app.fresence.ui.rooms

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.InviteView
import app.fresence.model.RoomId
import app.fresence.model.parseInviteLink
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.onboarding.sample.Sample
import fresence.rooms.v1.InviteLink
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private fun InviteLink.seq(): Long = invite_id.toByteArray().takeLast(8).fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xff) }

class InviteStateTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)

    private fun TestScope.opened(): InviteState {
        val page = closing(RoomPageState(agent, Sample.friends, clock))
        page.openInvite()
        runCurrent()
        return checkNotNull(page.invite)
    }

    private fun TestScope.settle() {
        advanceTimeBy(1.seconds)
        runCurrent()
    }

    private fun inviteOf(link: String?): InviteView {
        val seq = parseInviteLink(checkNotNull(link)).seq()
        return agent.model.value.rooms.first { it.id == Sample.friends }.invites.single { it.seq.value == seq }
    }

    @Test
    fun openingMakesAThreePeopleThirtyDayLinkAtOnce() = runTestOnMain {
        val invite = opened()

        val made = inviteOf(invite.ui.link)
        assertEquals(3, made.maxUses)
        assertEquals(clock.now() + 30.days, made.expiresAt)
        assertEquals(Sample.me, made.createdBy)
        assertEquals("Friends", invite.ui.roomName)
        assertEquals(Sample.ME_NAME, invite.ui.inviter)
        assertEquals(listOf("Theo", "Maya", "Jonas", "Ilya", "Nora"), invite.ui.here)
        val preview = agent.previewInvite(invite.ui.link!!)
        assertEquals("Friends", preview.roomName.value)
        assertEquals(Sample.ME_NAME, preview.inviterName.value)
    }

    private fun inviteCount() = agent.model.value.rooms.first { it.id == Sample.friends }.invites.size

    @Test
    fun aChangedOptionShowsALinkWithTheNewOptions() = runTestOnMain {
        val invite = opened()

        invite.toggleOptions()
        invite.setUses(5)
        settle()

        assertTrue(invite.ui.optionsOpen)
        assertEquals(5, inviteOf(invite.ui.link).maxUses)
    }

    @Test
    fun reopeningTheSheetManyTimesMakesNoNewInvites() = runTestOnMain {
        val page = closing(RoomPageState(agent, Sample.friends, clock))
        page.openInvite()
        runCurrent()
        val first = page.invite?.ui?.link
        val before = inviteCount()

        repeat(20) {
            page.closeInvite()
            page.openInvite()
            runCurrent()
        }

        assertEquals(first, page.invite?.ui?.link)
        assertEquals(before, inviteCount())
    }

    @Test
    fun switchingOptionsBackAndForthMakesOneInvitePerOptionsAndShowsItAtOnce() = runTestOnMain {
        val invite = opened()
        val three = invite.ui.link
        invite.setUses(10)
        settle()
        val ten = invite.ui.link
        val before = inviteCount()

        repeat(10) {
            invite.setUses(3)
            assertEquals(three, invite.ui.link)
            invite.setUses(10)
            assertEquals(ten, invite.ui.link)
        }
        settle()

        assertEquals(before, inviteCount())
        assertFalse(inviteOf(three).revoked)
    }

    @Test
    fun aSharedLinkIsNotShownAgain() = runTestOnMain {
        val page = closing(RoomPageState(agent, Sample.friends, clock))
        page.openInvite()
        runCurrent()
        val shared = page.invite?.ui?.link
        page.invite?.passedOn()

        page.closeInvite()
        page.openInvite()
        runCurrent()

        assertFalse(inviteOf(shared).revoked)
        assertNotEquals(shared, page.invite?.ui?.link)
    }

    @Test
    fun aRevokedOrAgedLinkIsNotShownAgain() = runTestOnMain {
        val page = closing(RoomPageState(agent, Sample.friends, clock))
        page.openInvite()
        runCurrent()
        val revoked = checkNotNull(page.invite?.ui?.link)
        page.closeInvite()
        page.revoke(page.ui.page!!.invites.single { it.seq.value == parseInviteLink(revoked).seq() }.seq)
        runCurrent()
        page.openInvite()
        runCurrent()
        val aged = page.invite?.ui?.link
        assertNotEquals(revoked, aged)

        page.closeInvite()
        clock.advance(73.hours)
        page.openInvite()
        runCurrent()

        assertNotEquals(aged, page.invite?.ui?.link)
    }

    @Test
    fun aHeldStepperMakesOneLinkWhenItStops() = runTestOnMain {
        val invite = opened()
        val before = agent.model.value.rooms.first { it.id == Sample.friends }.invites.size

        repeat(46) { invite.setUses(invite.ui.uses + 1, custom = true) }
        assertNull(invite.ui.link)
        settle()

        assertEquals(49, inviteOf(invite.ui.link).maxUses)
        assertTrue(invite.ui.customUses)
        assertEquals(before + 1, agent.model.value.rooms.first { it.id == Sample.friends }.invites.size)
    }

    @Test
    fun customValuesStayInsideTheProtocolLimits() = runTestOnMain {
        val invite = opened()

        invite.setUses(0, custom = true)
        invite.setDays(99, custom = true)

        assertEquals(1, invite.ui.uses)
        assertEquals(30, invite.ui.days)
    }

    @Test
    fun pickingOtherKeepsTheValueAndAPresetClearsIt() = runTestOnMain {
        val invite = opened()

        invite.setUses(5, custom = true)
        assertEquals(5, invite.ui.uses)
        assertTrue(invite.ui.customUses)
        invite.setUses(1)
        assertFalse(invite.ui.customUses)
    }

    @Test
    fun aRevokedLinkLeavesTheRoomPageList() = runTestOnMain {
        val page = closing(RoomPageState(agent, Sample.friends, clock))
        page.openInvite()
        runCurrent()
        val seq = parseInviteLink(checkNotNull(page.invite?.ui?.link)).seq()
        assertTrue(page.ui.page!!.invites.any { it.seq.value == seq && it.mine })

        page.closeInvite()
        page.revoke(page.ui.page!!.invites.single { it.seq.value == seq }.seq)
        runCurrent()

        assertNull(page.invite)
        assertTrue(page.ui.page!!.invites.none { it.seq.value == seq })
    }

    @Test
    fun inviteOfflineKeepsTheInputAndRetries() = runTestOnMain {
        var asked = 0
        val flaky = object : Agent by agent {
            override suspend fun invite(room: RoomId, maxUses: Int, ttl: Duration): String {
                if (asked++ == 1) throw ClientError.Offline
                return agent.invite(room, maxUses, ttl)
            }
        }
        val page = closing(RoomPageState(flaky, Sample.friends, clock))
        page.openInvite()
        runCurrent()
        val invite = checkNotNull(page.invite)

        invite.setUses(3, custom = true)
        invite.setDays(2, custom = true)
        settle()

        assertNull(invite.ui.link)
        assertEquals(ClientError.Offline, invite.ui.error)
        assertEquals(3, invite.ui.uses)
        assertEquals(2, invite.ui.days)
        invite.retry()
        runCurrent()
        assertNull(invite.ui.error)
        val made = inviteOf(invite.ui.link)
        assertEquals(3, made.maxUses)
        assertEquals(clock.now() + 2.days, made.expiresAt)
    }
}
