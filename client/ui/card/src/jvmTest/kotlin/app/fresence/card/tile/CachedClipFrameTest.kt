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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class CachedClipFrameTest {
    private val decoder = object : ClipDecoder {
        override fun firstFrame(file: String): ImageBitmap? = null

        override suspend fun play(
            file: String,
            sound: Boolean,
            limit: Duration?,
            pausedAt: StateFlow<Duration?>,
            show: (frame: ImageBitmap, position: Duration, length: Duration) -> Unit,
        ) = Unit
    }

    @Test
    fun aDecodeWhoseCallerNeverResumesDoesNotBlockTheNextDecode() {
        val abandoned = StandardTestDispatcher()
        CoroutineScope(abandoned).launch { cachedClipFrame("abandoned", "a.mp4", side = 100, decoder = decoder) }
        abandoned.scheduler.runCurrent()

        runBlocking {
            withTimeout(DECODE_DEADLINE) {
                assertNull(cachedClipFrame("next", "b.mp4", side = 100, decoder = decoder))
            }
        }
    }

    @Test
    fun tilesOfOneClipDecodeItsFrameOnce() {
        var decodes = 0
        val counting = object : ClipDecoder {
            override fun firstFrame(file: String): ImageBitmap? {
                decodes++
                return ImageBitmap(2, 2)
            }

            override suspend fun play(
                file: String,
                sound: Boolean,
                limit: Duration?,
                pausedAt: StateFlow<Duration?>,
                show: (frame: ImageBitmap, position: Duration, length: Duration) -> Unit,
            ) = Unit
        }

        runBlocking {
            withTimeout(DECODE_DEADLINE) {
                List(TILES) { async { cachedClipFrame("tiled", "c.mp4", side = 100, decoder = counting) } }.awaitAll()
            }
        }

        assertEquals(1, decodes)
    }

    private companion object {
        const val TILES = 6
        val DECODE_DEADLINE = 10.seconds
    }
}
