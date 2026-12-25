package app.fresence.devcapture

import kotlin.test.Test
import kotlin.test.assertEquals

class ReplayPhaseTest {
    private val edges = mapOf(
        (ReplayPhase.IDLE to ReplayEvent.ASK) to ReplayPhase.ASKING,
        (ReplayPhase.ASKING to ReplayEvent.GRANTED) to ReplayPhase.RECORDING,
        (ReplayPhase.ASKING to ReplayEvent.DENIED) to ReplayPhase.REFUSED,
        (ReplayPhase.RECORDING to ReplayEvent.STOPPED) to ReplayPhase.STOPPED,
    )

    @Test
    fun `every pair moves along its edge and every other pair stays put`() {
        for (phase in ReplayPhase.entries) {
            for (event in ReplayEvent.entries) {
                assertEquals(edges[phase to event] ?: phase, phase.on(event), "$phase on $event")
            }
        }
    }

    @Test
    fun `the consent is asked once, a refusal or a stop is final`() {
        assertEquals(ReplayPhase.REFUSED, ReplayPhase.IDLE.on(ReplayEvent.ASK).on(ReplayEvent.DENIED).on(ReplayEvent.ASK))
        assertEquals(ReplayPhase.STOPPED, ReplayPhase.RECORDING.on(ReplayEvent.STOPPED).on(ReplayEvent.ASK).on(ReplayEvent.GRANTED))
    }
}
