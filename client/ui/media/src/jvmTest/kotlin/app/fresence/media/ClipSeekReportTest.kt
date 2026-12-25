package app.fresence.media

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.uikit.runSkikoComposeUiTest
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalTestApi::class)
class ClipSeekReportTest {
    private data class Report(val id: Int, val at: Duration, val shown: Duration?)

    private lateinit var engine: FakeClipEngine
    private val seek = mutableStateOf<SeekRequest?>(null)
    private val reports = CopyOnWriteArrayList<Report>()
    private val logged = CopyOnWriteArrayList<String>()

    @Test
    fun aSeekToThePositionTheClipIsHeldAtIsReportedAgainUnderItsNewId() = runSkikoComposeUiTest(PHONE) {
        show(FakeClipEngine(), SeekRequest(2.seconds, 1))
        playUntil { reports.size == 1 }
        seek.value = SeekRequest(2.seconds, 2)
        playUntil { reports.size == 2 }
        assertEquals(listOf(Report(1, 2.seconds, 2.seconds), Report(2, 2.seconds, 2.seconds)), reports.toList())
        assertEquals(emptyList(), logged.toList(), "a reached seek was reported by the bounded wait")
    }

    @Test
    fun aSeekSupersededBeforeItsFrameIsNeverReported() = runSkikoComposeUiTest(PHONE) {
        show(FakeClipEngine(firstFrameAfter = SLOW_FRAME), SeekRequest(2.seconds, 1))
        play(FRAME * 2)
        seek.value = SeekRequest(5.seconds, 2)
        playUntil { reports.isNotEmpty() }
        play(LIMIT * 2)
        assertEquals(listOf(Report(2, 5.seconds, 5.seconds)), reports.toList())
        assertEquals(emptyList(), logged.toList(), "a reached seek was reported by the bounded wait")
    }

    @Test
    fun aSeekThePlayerNeverReachesIsReportedAfterTheBoundedWaitAndLogged() = runSkikoComposeUiTest(PHONE) {
        show(FakeClipEngine(firstFrameAfter = 1.hours), SeekRequest(2.seconds, 1))
        play(LIMIT / 2)
        assertEquals(emptyList(), reports.toList(), "a seek the player never reached was reported early")
        playUntil(frames = LIMIT_FRAMES) { reports.isNotEmpty() }
        assertEquals(listOf(Report(1, 2.seconds, null)), reports.toList())
        assertEquals(listOf(CLIP_SEEK_UNCONFIRMED_EVENT), logged.toList())
    }

    @Test
    fun aFrameThatArrivesAfterTheDefaultLimitIsReportedByItsFrameWhenTheLimitIsLifted() = runSkikoComposeUiTest(PHONE) {
        show(FakeClipEngine(firstFrameAfter = LIMIT * 3), SeekRequest(2.seconds, 1), limit = 1.hours)
        playUntil(frames = LIMIT_FRAMES * 2) { reports.isNotEmpty() }
        assertEquals(listOf(Report(1, 2.seconds, 2.seconds)), reports.toList())
        assertEquals(emptyList(), logged.toList(), "a reached seek was reported by the bounded wait")
    }

    private fun ComposeUiTest.show(engine: FakeClipEngine, first: SeekRequest, limit: Duration? = null) {
        this@ClipSeekReportTest.engine = engine
        seek.value = first
        val player = Leases.player(FILE)
        val host = MediaHost(engine).apply { seekReportLimit = limit }
        val logWarn: LogError = { event, _, _ -> logged += event }
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalMediaHost provides host, LocalLogWarn provides logWarn) {
                val playback = ClipPlayback(
                    onEnded = {},
                    onFailed = {},
                    onProgress = { _, _ -> },
                    pausedAt = null,
                    startAt = Duration.ZERO,
                    cover = null,
                    seek = seek.value,
                    onSeeked = { id, at -> reports += Report(id, at, engine.position(FILE)) },
                )
                player(playback, Modifier.size(100.dp))
            }
        }
    }

    private fun ComposeUiTest.play(by: Duration) = repeat((by / FRAME).toInt().coerceAtLeast(1)) {
        engine.advance(FRAME)
        mainClock.advanceTimeBy(FRAME.inWholeMilliseconds)
        waitForIdle()
    }

    private fun ComposeUiTest.playUntil(frames: Int = REACH_FRAMES, done: () -> Boolean) {
        repeat(frames) {
            if (done()) return
            play(FRAME)
        }
        assertEquals(true, done(), "no report within $frames frames, reports $reports")
    }

    private companion object {
        const val FILE = "seek.mp4"
        val PHONE = Size(360f, 640f)
        const val REACH_FRAMES = 20
        const val LIMIT_FRAMES = 80
        val FRAME = 16.milliseconds
        val SLOW_FRAME = 200.milliseconds
        val LIMIT = 500.milliseconds
    }
}
