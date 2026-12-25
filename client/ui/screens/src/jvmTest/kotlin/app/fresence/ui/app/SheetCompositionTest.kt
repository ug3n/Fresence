package app.fresence.ui.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, InternalComposeTracingApi::class)
class SheetCompositionTest {
    @Test
    fun aContentSwapDoesNotRecomposeTheSheetWindow() = runComposeUiTest {
        val expanded = mutableStateOf(false)
        var height = 0
        val heights = mutableListOf<Int>()
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme {
                WithRunner {
                    FresenceSheet(onDismiss = {}, modifier = Modifier.onGloballyPositioned { height = it.size.height }) {
                        AnimatedContent(expanded.value) { large -> Box(Modifier.height(if (large) 360.dp else 160.dp)) }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(1000)
        val composed = mutableListOf<String>()
        Composer.setTracer(object : CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                if (info.contains("FresenceSheet (") || info.contains("ModalBottomSheetDialog (")) composed += info
            }
            override fun traceEventEnd() {}
        })
        try {
            expanded.value = true
            repeat(40) {
                mainClock.advanceTimeByFrame()
                heights += height
            }
        } finally {
            Composer.setTracer(null)
        }
        assertTrue(heights.distinct().size > 2, "the content height did not animate: $heights")
        assertEquals(emptyList(), composed, "content animation recomposed the window: $composed")
    }
}
