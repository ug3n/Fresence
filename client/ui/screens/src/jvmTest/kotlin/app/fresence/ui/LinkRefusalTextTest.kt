package app.fresence.ui

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.ClientError
import app.fresence.uikit.describe
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LinkRefusalTextTest {
    @Test
    fun aSharedAccountIsNotToldThatARoomRuleRefusedTheLink() = runBlocking {
        val refusal = assertFailsWith<ClientError.NotAllowed> { SampleAgent(DemoClock()).leaveForLinking() }

        assertEquals("This account has other devices. First remove this one in Settings on any of them", describe(refusal))
    }
}
