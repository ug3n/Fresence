package app.fresence.ui.rooms

import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.demo.SampleAgent
import app.fresence.demo.demoInviteLink
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.JoinResult
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.connection.MovingAgent
import app.fresence.ui.model.JoinProblem
import app.fresence.ui.onboarding.sample.Sample
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days

class JoinStateTest : MainClockTest() {
    private val inviter = SampleAgent(DemoClock())
    private val newcomer = OnboardingAgent(DemoClock())

    private class Refusing(agent: Agent, private val error: ClientError) : Agent by agent {
        override suspend fun join(link: String): JoinResult = throw error
    }

    @Test
    fun aLinkPreviewsTheRoomAndTheInviterAndJoins() = runTestOnMain {
        newcomer.createAccount("Zed")
        val link = inviter.invite(Sample.friends, 1, 7.days)
        val join = closing(JoinState(newcomer, link))

        assertEquals("Friends", join.ui.preview?.roomName?.value)
        assertEquals(Sample.ME_NAME, join.ui.preview?.inviterName?.value)
        assertNull(join.ui.problem)

        join.join()
        assertTrue(join.ui.joining)
        runCurrent()

        assertFalse(join.ui.joining)
        assertEquals(Sample.friends, join.ui.joined)
        assertTrue(newcomer.model.value.rooms.single().joining)
    }

    @Test
    fun aJoinWithoutALinkTakesTheFirstOneEnteredAndKeepsIt() = runTestOnMain {
        newcomer.createAccount("Zed")
        val link = inviter.invite(Sample.friends, 1, 7.days)
        val join = closing(JoinState(newcomer))
        assertTrue(join.ui.asksLink)
        join.join()
        assertFalse(join.ui.joining)

        join.enter(" $link\n")
        join.enter(inviter.invite(Sample.office, 1, 7.days))

        assertEquals(link, join.link)
        assertFalse(join.ui.asksLink)
        assertEquals("Friends", join.ui.preview?.roomName?.value)
    }

    @Test
    fun aRefusedInviteIsNotJoinedByALateTap() = runTestOnMain {
        newcomer.createAccount("Zed")
        val join = closing(JoinState(newcomer, inviter.invite(Sample.friends, 1, 7.days)))

        join.refuse()
        join.join()
        runCurrent()

        assertTrue(join.ui.leaving)
        assertFalse(join.ui.joining)
        assertTrue(newcomer.model.value.rooms.none { it.id == Sample.friends })
    }

    @Test
    fun aServerMoveThatStartedCannotBeRefused() = runTestOnMain {
        val moving = MovingAgent(newcomer)
        val join = closing(JoinState(moving, inviter.invite(Sample.friends, 1, 7.days)))
        moving.startLeaving()
        runCurrent()

        join.refuse()

        assertFalse(join.ui.refused)

        moving.model.value = moving.model.value.copy(serverLeaving = false)
        runCurrent()
        join.refuse()

        assertTrue(join.ui.refused)
    }

    @Test
    fun aRevokedInviteIsGoneBeforeTheJoinButton() = runTestOnMain {
        val link = inviter.invite(Sample.friends, 1, 7.days)
        val seq = inviter.model.value.rooms.first { it.id == Sample.friends }.invites.last().seq
        inviter.revokeInvite(Sample.friends, seq)

        val join = closing(JoinState(inviter, link))

        assertNull(join.ui.preview)
        assertEquals(JoinProblem.Gone, join.ui.problem)
    }

    @Test
    fun garbageIsNotAnInvite() = runTestOnMain {
        val join = closing(JoinState(newcomer, "see you at 8"))

        assertNull(join.ui.preview)
        assertEquals(JoinProblem.InvalidLink, join.ui.problem)
    }

    @Test
    fun anInviteFromAnotherServerIsRefusedOnJoin() = runTestOnMain {
        newcomer.createAccount("Zed")
        val link = demoInviteLink("https://other.example", Sample.friends.bytes, 1, "Friends", "Nika")
        val join = closing(JoinState(newcomer, link))

        join.join()
        runCurrent()

        assertEquals("https://other.example", join.ui.preview?.server)
        assertEquals(JoinProblem.OtherServer, join.ui.problem)
        assertNull(join.ui.joined)
    }

    @Test
    fun aJoinRememberedOfflineEndsTheSheetWithoutAProblemOrARoom() = runTestOnMain {
        val link = inviter.invite(Sample.friends, 1, 7.days)
        var asked = 0
        val offline = object : Agent by newcomer {
            override suspend fun join(link: String): JoinResult {
                asked++
                return JoinResult.Remembered
            }
        }
        val join = closing(JoinState(offline, link))

        join.join()
        runCurrent()
        join.join()
        runCurrent()

        assertTrue(join.ui.remembered)
        assertFalse(join.ui.joining)
        assertNull(join.ui.problem)
        assertNull(join.ui.joined)
        assertEquals(1, asked)
    }

    @Test
    fun theServerRefusalsMapToWhatThePersonCanDo() = runTestOnMain {
        newcomer.createAccount("Zed")
        val link = inviter.invite(Sample.friends, 1, 7.days)
        val cases = mapOf(
            ClientError.NotAllowed("banned") to JoinProblem.Banned,
            ClientError.Failed("invite_used") to JoinProblem.Gone,
            ClientError.NotAllowed("invite_proof_rejected") to JoinProblem.Gone,
            ClientError.Failed("room_update_needed") to JoinProblem.UpdateNeeded,
            ClientError.UpgradeRequired("1.0.0") to JoinProblem.UpdateNeeded,
            ClientError.Offline to JoinProblem.Offline,
            ClientError.Limit("join_request_quota", null) to JoinProblem.InviteFull,
            ClientError.Limit("rate_limited", null) to JoinProblem.Failed,
        )
        cases.forEach { (error, problem) ->
            val join = closing(JoinState(Refusing(newcomer, error), link))
            join.join()
            runCurrent()
            assertEquals(problem, join.ui.problem, "$error")
            assertFalse(join.ui.joining)
        }
    }
}
