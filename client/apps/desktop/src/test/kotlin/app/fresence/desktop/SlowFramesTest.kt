package app.fresence.desktop

import app.fresence.client.RecordingLog
import app.fresence.client.SLOW_FRAME_EVENT
import app.fresence.client.SLOW_FRAME_MS
import app.fresence.client.SLOW_FRAME_SUMMARY_EVENT
import org.jetbrains.skia.Surface
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.SkikoRenderDelegate
import org.junit.Rule
import org.junit.rules.Timeout
import java.util.concurrent.TimeUnit
import javax.swing.JPanel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SlowFramesTest {
    @get:Rule
    val timeout: Timeout = Timeout.builder().withTimeout(60, TimeUnit.SECONDS).withLookingForStuckThread(true).build()

    private val log = RecordingLog("frames")
    private val frames = SlowFrames(log)
    private val canvas by lazy { Surface.makeRasterN32Premul(1, 1).canvas }
    private var frameMs = 0L
    private val layer by lazy { SkiaLayer().apply { renderDelegate = SkikoRenderDelegate { _, _, _, _ -> Thread.sleep(frameMs) } } }
    private val window by lazy { JPanel().apply { add(JPanel().apply { add(layer) }) } }

    private fun render(ms: Long) {
        frameMs = ms
        layer.renderDelegate!!.onRender(canvas, 1, 1, 0)
    }

    @Test
    fun aSlowRenderIsLoggedWithTheFrameMarkers() {
        frames.track(window)
        frames.mark("screen", "room")
        frames.mark("tiles", "9")
        render(SLOW_FRAME_MS + 10)
        val logged = log.fields(SLOW_FRAME_EVENT).single()
        assertTrue(logged.getValue("duration_ms") as Long >= SLOW_FRAME_MS)
        assertEquals(mapOf("accessibility" to false, "screen" to "room", "tiles" to "9"), logged - "duration_ms")
    }

    @Test
    fun aFastRenderIsOnlyCountedInTheSummary() {
        frames.track(window)
        render(20)
        frames.flushWindow()
        assertFalse(log.has(SLOW_FRAME_EVENT))
        assertEquals(1, log.fields(SLOW_FRAME_SUMMARY_EVENT).single()["frames"])
    }

    @Test
    fun trackingTwiceTimesARenderOnce() {
        frames.track(window)
        frames.track(window)
        render(20)
        frames.flushWindow()
        assertEquals(1, log.fields(SLOW_FRAME_SUMMARY_EVENT).single()["frames"])
    }

    @Test
    fun aClearedMarkerIsLeftOut() {
        frames.track(window)
        frames.mark("action", "scroll")
        frames.mark("action", null)
        render(SLOW_FRAME_MS + 10)
        assertFalse("action" in log.fields(SLOW_FRAME_EVENT).single())
    }
}
