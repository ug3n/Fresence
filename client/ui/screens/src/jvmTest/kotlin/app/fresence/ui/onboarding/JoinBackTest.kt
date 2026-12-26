package app.fresence.ui.onboarding

import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.demo.demoInviteLink
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.RoomsState
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class JoinBackTest : MainClockTest() {
    @Test
    fun anotherInviteAfterAJoinCanBeJoinedToo() = runTestOnMain {
        val clock = DemoClock()
        val agent = OnboardingAgent(clock)
        agent.createAccount("Nika")
        val state = closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin()))
        val first = demoInviteLink(Sample.SERVER, Sample.weekend.bytes, 1, "Weekend", "Maya")
        val second = demoInviteLink(Sample.SERVER, Sample.office.bytes, 1, "Office", "Theo")
        for (link in listOf(first, second)) {
            state.openLink(link)
            state.join!!.join()
            runCurrent()
            state.closeJoin()
            runCurrent()
            assertNull(state.join)
        }
        assertEquals(listOf("Weekend", "Office"), agent.model.value.rooms.map { it.name.value })
        assertEquals(Sample.office, state.ui.current)
    }
}
