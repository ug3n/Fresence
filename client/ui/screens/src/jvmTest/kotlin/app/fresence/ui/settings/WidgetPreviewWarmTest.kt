package app.fresence.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.platform.HomeWidget
import app.fresence.ui.platform.HomeWidgets
import app.fresence.ui.platform.Pinning
import app.fresence.ui.room.WARMUP_WAIT_MS
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class WidgetPreviewWarmTest : MainClockTest() {
    @Test
    fun theHomeScreenDecodesTheWidgetPreviewsOffTheMainThreadBeforeTheWidgetsPageOpens() = runSkikoOnMainClock(Size(390f, 1100f)) {
        val clock = DemoClock()
        val warmed = AtomicInteger()
        val widgets = object : HomeWidgets {
            @Composable
            override fun title(widget: HomeWidget) = ""

            @Composable
            override fun description(widget: HomeWidget) = ""

            @Composable
            override fun Preview(widget: HomeWidget, modifier: Modifier) = Unit

            override suspend fun pin(widget: HomeWidget, target: String?) = Pinning.UNSUPPORTED

            override suspend fun warm() {
                warmed.incrementAndGet()
            }
        }
        val platform = object : BarePlatform() {
            override val homeWidgets = widgets
        }
        setContent {
            val scope = rememberCoroutineScope()
            val state = remember { AppState(SampleAgent(clock), "test", scope) {} }
            MaterialTheme { TestShell(state, platform, scope, computer = false, clock = clock) }
        }
        waitUntil(timeoutMillis = WARMUP_WAIT_MS) { warmed.get() > 0 }
        assertEquals(1, warmed.get())
    }
}
