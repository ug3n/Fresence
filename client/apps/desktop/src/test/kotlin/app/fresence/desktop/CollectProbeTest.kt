package app.fresence.desktop

import app.fresence.client.collect.Readings
import app.fresence.ui.feedback.logBody
import fresence.content.v1.App
import fresence.content.v1.Element
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CollectProbeTest {
    @Test
    fun anEmptyReadingReadsAsNone() {
        assertEquals("desktop_collected elements=none", logBody("desktop_collected", collectedFields(Readings.Empty), dev = true))
    }

    @Test
    fun everyElementIsSummarisedInOneLine() {
        val readings = Readings.of(Element(id = "app", app = App(name = "Code")), Element(id = "time_zone"))

        val line = logBody("desktop_collected", collectedFields(readings), dev = true)

        assertTrue(line.startsWith("desktop_collected elements=\""), line)
        assertTrue("Code" in line && "; " in line, line)
    }
}
