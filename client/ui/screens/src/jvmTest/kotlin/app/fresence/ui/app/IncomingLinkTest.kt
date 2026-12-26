package app.fresence.ui.app

import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.demo.SampleAgent
import app.fresence.ui.model.JoinProblem
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.rooms.JoinState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days

class IncomingLinkTest : MainClockTest() {
    private val inviter = SampleAgent(DemoClock())
    private val newcomer = OnboardingAgent(DemoClock())

    @Test
    fun everyInviteFormIsAnInvite() = runTestOnMain {
        val https = inviter.invite(Sample.friends, 1, 7.days)
        val fragment = https.substringAfter('#')
        val forms = listOf(https, "fresence://join#$fragment", "  $https\n", "http://localhost:8090/join#$fragment")

        for (form in forms) assertEquals(IncomingLink.Invite(form.trim()), incomingLinkOf(form), form)
    }

    @Test
    fun anInviteLinkWithNoCodeIsACutInvite() = runTestOnMain {
        newcomer.createAccount("Zed")
        for (form in listOf("https://fresence.ug3n.com/join", "https://fresence.ug3n.com/join/", "fresence://join", " fresence://join/ ")) {
            val incoming = assertIs<IncomingLink.Invite>(incomingLinkOf(form), form)
            val join = closing(JoinState(newcomer, incoming.text))
            runCurrent()
            assertEquals(JoinProblem.InvalidLink, join.ui.problem, form)
        }
    }

    @Test
    fun everyPackFormIsAPack() {
        val forms = listOf("fresence://pack/abc", "https://fresence.ug3n.com/p#abc", " fresence://pack/abc ")

        for (form in forms) assertEquals(IncomingLink.Pack(form.trim()), incomingLinkOf(form), form)
    }

    @Test
    fun everyDeviceLinkFormIsADevice() = runTestOnMain {
        val https = newcomer.newDeviceCode().first()
        val fragment = https.substringAfter('#')
        val forms = listOf(https, "fresence://link#$fragment", "  $https\n")

        for (form in forms) assertEquals(IncomingLink.Device(form.trim()), incomingLinkOf(form), form)
    }

    @Test
    fun aLinkWindowsAddedASlashToIsStillOpened() = runTestOnMain {
        val invite = inviter.invite(Sample.friends, 1, 7.days).substringAfter('#')
        val device = newcomer.newDeviceCode().first().substringAfter('#')

        assertEquals(IncomingLink.Invite("fresence://join#$invite"), incomingLinkOf("fresence://join/#$invite"))
        assertEquals(IncomingLink.Device("fresence://link#$device"), incomingLinkOf("fresence://link/#$device"))
    }

    @Test
    fun otherTextIsNoLink() {
        for (text in listOf("", "https://fresence.ug3n.com/", "https://example.com/join", "fresence://settings", "see you at 8")) {
            assertNull(incomingLinkOf(text), text)
        }
    }

    @Test
    fun anIncomingLinkWaitsInTheStateUntilTheHostOpensIt() = runTestOnMain {
        val state = AppState(newcomer, "0.30.1", backgroundScope) {}.also { runCurrent() }
        val link = IncomingLink.Pack("fresence://pack/abc")
        assertNull(state.incoming)

        state.open(link)
        assertEquals(link, state.incoming)

        state.opened()
        assertNull(state.incoming)
    }

    @Test
    fun anInvitePastedFromTheBrowserJoinsTheRoom() = runTestOnMain {
        newcomer.createAccount("Zed")
        val link = inviter.invite(Sample.friends, 1, 7.days)
        val incoming = assertIs<IncomingLink.Invite>(incomingLinkOf("fresence://join#" + link.substringAfter('#')))

        val join = closing(JoinState(newcomer, incoming.text))
        assertEquals("Friends", join.ui.preview?.roomName?.value)
        join.join()
        runCurrent()

        assertEquals(Sample.friends, join.ui.joined)
    }
}
