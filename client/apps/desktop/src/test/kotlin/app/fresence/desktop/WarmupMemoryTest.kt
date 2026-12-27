package app.fresence.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.fresence.desktop.start.composeOffScreen
import kotlinx.coroutines.runBlocking
import java.awt.Dimension
import kotlin.test.Test
import kotlin.test.assertTrue

private val LargeScreen = Dimension(2048, 2048)
private const val FRAMES = 60
private const val ALLOWED_GROWTH_MB = 300

class WarmupMemoryTest {
    @Test
    fun framesDrawnOffScreenDoNotStayInNativeMemory() = runBlocking {
        val before = checkNotNull(processMemory()).privateMb
        var after = 0L
        var frames = 0
        composeOffScreen(LargeScreen, 1f, FRAMES, onError = { throw it }, betweenFrames = {
            if (++frames == FRAMES) after = processMemory()!!.privateMb
        }) { Box(Modifier.fillMaxSize().background(Color.Red)) }

        val grown = after - before
        assertTrue(grown < ALLOWED_GROWTH_MB, "$FRAMES frames of $LargeScreen left $grown MB behind")
    }
}
