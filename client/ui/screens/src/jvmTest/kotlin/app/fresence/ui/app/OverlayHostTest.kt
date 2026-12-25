package app.fresence.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.ui.layer.OverlayHost
import app.fresence.ui.layer.OverlayLayer
import app.fresence.ui.layer.OverlayLayers
import app.fresence.ui.layer.label
import app.fresence.uikit.Notice
import app.fresence.uikit.Notices
import app.fresence.uikit.assertNoticeOnScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals

private class WindowSize(val name: String, val width: Float, val height: Float)

private val Windows = listOf(
    WindowSize("narrow phone", 240f, 320f),
    WindowSize("phone", 360f, 640f),
    WindowSize("wide desktop", 1280f, 800f),
)

private const val NOTICE_SETTLE_MS = 600L

@OptIn(ExperimentalTestApi::class)
class OverlayHostTest : MainClockTest() {
    @Test
    fun layersComposeInOneFixedOrderAboveTheContent() = runOnMainClock {
        val order = mutableListOf<String>()
        fun probe(name: String): @Composable () -> Unit = { remember { order += name } }
        setContent {
            OverlayHost(OverlayLayers(Notices(), probe("dialog"), probe("sheet"), probe("report")), content = probe("content"))
        }
        waitForIdle()

        assertEquals(listOf("content", "dialog", "sheet", "report"), order)
        assertEquals(listOf("notice", "dialog", "sheet", "report"), OverlayLayer.entries.map { it.label })
    }

    @Test
    fun aNoticeToldUnderEveryLayerKindLiesInsideTheWindowAtEverySize() {
        for (window in Windows) {
            for (layer in OverlayLayer.entries) {
                runSkikoOnMainClock(Size(window.width, window.height)) {
                    lateinit var notices: Notices
                    lateinit var scope: CoroutineScope
                    setContent {
                        WithRunner { shownIn, actions ->
                            notices = shownIn
                            scope = actions
                            OverlayHost(overlayScene(layer, shownIn)) { Box(Modifier.fillMaxSize()) }
                        }
                    }
                    waitForIdle()
                    mainClock.autoAdvance = false
                    scope.launch { notices.show(Notice("Copied")) }
                    mainClock.advanceTimeBy(NOTICE_SETTLE_MS)
                    try {
                        assertNoticeOnScreen()
                    } catch (e: AssertionError) {
                        throw AssertionError("${layer.label} at ${window.name}: ${e.message}", e)
                    }
                }
            }
        }
    }
}
