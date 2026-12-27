package app.fresence.ui

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.ClientError
import app.fresence.model.REASON_ACCOUNT_SHARED
import app.fresence.uikit.describe
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LinkRefusalTextTest {
    @Test
    fun aSharedAccountIsNotToldThatARoomRuleRefusedTheLink() = runBlocking {
        val refusal = assertFailsWith<ClientError.NotAllowed> { SampleAgent(DemoClock()).leaveForLinking { _, _, _ -> } }

        assertEquals("This account has other devices. First remove this one in Settings on any of them", describe(refusal))
    }

    @Test
    fun aRefusedLinkLeavesALogLineWithItsReason() = runBlocking {
        val logged = mutableListOf<Pair<String, List<Pair<String, Any?>>>>()

        assertFailsWith<ClientError.NotAllowed> {
            SampleAgent(DemoClock()).leaveForLinking { event, fields, _ -> logged += event to fields.toList() }
        }

        assertEquals(listOf("link_leave_refused" to listOf<Pair<String, Any?>>("reason" to REASON_ACCOUNT_SHARED)), logged)
    }
}
