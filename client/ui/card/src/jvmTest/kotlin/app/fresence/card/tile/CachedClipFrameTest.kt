package app.fresence.card.tile

import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.media.ClipDecoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private class StillDecoder(private val still: () -> ImageBitmap?) : ClipDecoder {
    var decodes = 0
        private set

    override fun firstFrame(file: String): ImageBitmap? {
        decodes++
        return still()
    }

    override suspend fun play(
        file: String,
        sound: Boolean,
        limit: Duration?,
        pausedAt: StateFlow<Duration?>,
        show: (frame: ImageBitmap, position: Duration, length: Duration) -> Unit,
    ) = Unit
}

class CachedClipFrameTest {
    @Test
    fun aDecodeWhoseCallerNeverResumesDoesNotBlockTheNextDecode() {
        val broken = StillDecoder { null }
        val abandoned = StandardTestDispatcher()
        CoroutineScope(abandoned).launch { cachedClipFrame("abandoned", "a.mp4", side = 100, decoder = broken) }
        abandoned.scheduler.runCurrent()

        runBlocking {
            withTimeout(DECODE_DEADLINE) {
                assertNull(cachedClipFrame("next", "b.mp4", side = 100, decoder = broken))
            }
        }
    }

    @Test
    fun tilesOfOneClipDecodeItsFrameOnce() {
        val decoder = StillDecoder { ImageBitmap(2, 2) }

        runBlocking {
            withTimeout(DECODE_DEADLINE) {
                List(TILES) { async { cachedClipFrame("tiled", "c.mp4", side = 100, decoder = decoder) } }.awaitAll()
            }
        }

        assertEquals(1, decoder.decodes)
    }

    @Test
    fun aClipWhoseTileGrewKeepsOnlyItsLargestFrame() = runBlocking {
        val decoder = StillDecoder { ImageBitmap(2, 2) }
        val stills = ClipStills()

        cachedClipFrame("grown", "d.mp4", side = 100, decoder = decoder, stills = stills)
        val large = cachedClipFrame("grown", "d.mp4", side = 400, decoder = decoder, stills = stills)

        assertEquals(2, decoder.decodes)
        assertSame(large, stills.decodedInTurn.get("grown", side = 100))
        assertSame(large, stills.frames.get("grown", side = 100))
    }

    private companion object {
        const val TILES = 6
        val DECODE_DEADLINE = 10.seconds
    }
}
