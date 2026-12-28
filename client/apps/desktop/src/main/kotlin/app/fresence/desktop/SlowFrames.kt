package app.fresence.desktop

import app.fresence.client.SlowFrameLog
import app.fresence.client.runtime.Logger
import app.fresence.ui.app.CARD_EDITOR_SCREEN
import app.fresence.uikit.FRAME_MARK_KEYS
import app.fresence.uikit.FRAME_SCREEN
import org.jetbrains.skia.Canvas
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.SkikoRenderDelegate
import java.awt.Container
import java.awt.Window
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.nanoseconds

class SlowFrames(log: Logger, nowMs: () -> Long = { System.nanoTime().nanoseconds.inWholeMilliseconds }) {
    private val slow = SlowFrameLog(log, nowMs, accessibilityOn = { false }, FRAME_MARK_KEYS)
    private val markers = ConcurrentHashMap<String, String>()

    fun mark(key: String, value: String?) {
        if (value == null) markers.remove(key) else markers[key] = value
    }

    @Volatile private var tracked: Window? = null

    fun editorFocused(): Boolean = tracked?.isFocused == true && markers[FRAME_SCREEN] == CARD_EDITOR_SCREEN

    fun track(window: Container) {
        tracked = window as? Window
        val layer = window.skiaLayer() ?: return
        val render = layer.renderDelegate ?: return
        if (render !is TimedRender) layer.renderDelegate = TimedRender(render)
    }

    fun flushWindow() = slow.flushWindow()

    private inner class TimedRender(private val render: SkikoRenderDelegate) : SkikoRenderDelegate {
        override fun onRender(canvas: Canvas, width: Int, height: Int, nanoTime: Long) {
            val started = System.nanoTime()
            render.onRender(canvas, width, height, nanoTime)
            slow.onFrame((System.nanoTime() - started).nanoseconds.inWholeMilliseconds, markers)
        }
    }
}

private fun Container.skiaLayer(): SkiaLayer? = components.firstNotNullOfOrNull { it as? SkiaLayer ?: (it as? Container)?.skiaLayer() }
