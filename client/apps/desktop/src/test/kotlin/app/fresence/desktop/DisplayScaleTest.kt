package app.fresence.desktop

import app.fresence.desktop.linux.xftDpi
import app.fresence.desktop.linux.xwaylandScale
import kotlin.test.Test
import kotlin.test.assertEquals

class DisplayScaleTest {
    @Test
    fun aHyprlandMonitorLeftUnscaledForXwaylandScalesTheApp() {
        assertEquals(1.6f, xwaylandScale(awtScale = 1.0, overridden = false, xftDpi = { null }, compositorScale = { 1.6f }))
    }

    @Test
    fun xftDpiSetsTheScaleBeforeTheCompositorIsAsked() {
        assertEquals(1.5f, xwaylandScale(awtScale = 1.0, overridden = false, xftDpi = { 144f }, compositorScale = { 1.6f }))
    }

    @Test
    fun aScaleTheJvmAlreadyAppliesIsNotAppliedTwice() {
        assertEquals(1f, xwaylandScale(awtScale = 2.0, overridden = false, xftDpi = { 192f }, compositorScale = { 2f }))
        assertEquals(1f, xwaylandScale(awtScale = 1.0, overridden = true, xftDpi = { 192f }, compositorScale = { 2f }))
    }

    @Test
    fun anUnscaledDesktopStaysAtOne() {
        assertEquals(1f, xwaylandScale(awtScale = 1.0, overridden = false, xftDpi = { 96f }, compositorScale = { null }))
    }

    @Test
    fun readsXftDpiFromXResources() {
        assertEquals(153f, xftDpi("Xcursor.size:\t24\nXft.dpi:\t153\n"))
        assertEquals(null, xftDpi("Xcursor.size:\t24\n"))
    }
}
