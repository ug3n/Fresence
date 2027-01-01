package app.fresence.ui.rooms.link

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import app.fresence.card.scene.TileSpot
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TileLinkAskTest {
    private val agent = SampleAgent(DemoClock())
    private val opened = mutableListOf<String>()
    private val links = TileLinkAsk({ agent.model.value.config }, agent::editConfig, CoroutineScope(Dispatchers.Unconfined))

    private fun tap(address: String) = links.tapped(address, "Nika", TileSpot(Rect.Zero, Color.Black)) { opened += it }

    @Test
    fun aHostIsAskedAboutUntilItIsOpened() {
        tap("https://a.example/one")
        assertEquals("a.example", links.question?.host)
        links.cancel()
        assertNull(links.question)

        tap("https://a.example/one")
        assertEquals(emptyList(), opened)
        links.open()
        assertEquals(listOf("https://a.example/one"), opened)
        assertNull(links.question)

        tap("https://A.example:8443/two")
        assertNull(links.question)
        assertEquals("https://A.example:8443/two", opened.last())

        tap("https://b.example/")
        assertEquals("b.example", links.question?.host)
        assertEquals(2, opened.size)
    }

    @Test
    fun eachNumberIsAskedAboutAndShownInFull() {
        tap("tel:+15550100")
        assertEquals("+15550100", links.question?.host)
        links.open()
        tap("tel:+15550101")
        assertEquals("+15550101", links.question?.host)
    }
}
