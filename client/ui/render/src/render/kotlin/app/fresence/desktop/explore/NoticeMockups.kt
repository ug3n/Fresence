package app.fresence.desktop.explore

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.desktop.SizeClass
import app.fresence.desktop.boundsOf
import app.fresence.desktop.checkMove
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.sizeClass
import app.fresence.uikit.NOTICE_TAG
import app.fresence.uikit.Notice
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.Notices
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SCALE = 2f
private const val DURATION_MS = 2600
private const val SHOW_AT_MS = 300
private const val SWIPE_AT_MS = 1500
private const val SWIPE_MS = 120
private const val SWIPE_DP = 140f
private const val DONE_DP = 0.5f
private const val MAX_REST_MS = 500
private const val SLOWDOWN = 3

// A notice enters from below on the panel spring and is thrown away with the speed of a flick: `notice.mp4` and a 3x slowed `notice-slow.mp4`, the top edge in dp per frame in `notice.txt`.
class NoticeMockups {
    private val notices = Notices()

    private fun scene() = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
        MaterialTheme(motionScheme = MotionScheme.expressive()) {
            val request = remember { mutableStateOf<Notice?>(null) }
            LaunchedEffect(request.value) { request.value?.let { notices.show(it) } }
            requested = request
            Box(Modifier.fillMaxSize()) { NoticeHost(notices) }
        }
    }

    private var requested = mutableStateOf<Notice?>(null)

    private fun ImageComposeScene.top(): Float? = boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == NOTICE_TAG }?.top?.div(SCALE)

    private fun record(slowdown: Int) = scene().use { scene ->
        scene.settle(waitMs = 200).close()
        val trace = mutableListOf<Pair<Int, Float?>>()
        var lastMs = -1
        val at = Offset(WIDTH_DP / 2f * SCALE, (HEIGHT_DP - 40f) * SCALE)
        fun send(type: PointerEventType, position: Offset, ms: Int) = scene.sendPointerEvent(type, position, timeMillis = ms.toLong(), type = PointerType.Touch)
        saveVideo(if (slowdown == 1) "notice/notice" else "notice/notice-slow", scene, DURATION_MS, slowdown = slowdown, startNanos = 1_000_000_000L) { ms ->
            if (ms == lastMs) return@saveVideo
            if (ms >= SHOW_AT_MS && lastMs < SHOW_AT_MS) requested.value = Notice("Copied", "Undo", window = null)
            val into = ms - SWIPE_AT_MS
            val left = Offset(at.x - SWIPE_DP * SCALE * into / SWIPE_MS, at.y)
            when {
                ms >= SWIPE_AT_MS && lastMs < SWIPE_AT_MS -> scene.top()?.let { send(PointerEventType.Press, at, ms) }
                into in 1..SWIPE_MS -> send(PointerEventType.Move, left, ms)
                into > SWIPE_MS && lastMs - SWIPE_AT_MS <= SWIPE_MS -> send(PointerEventType.Release, Offset(at.x - SWIPE_DP * SCALE, at.y), ms)
            }
            trace += ms to scene.top()
            lastMs = ms
        }
        trace
    }

    @Test
    fun enterAndThrow() {
        val trace = record(1)
        record(SLOWDOWN)
        File(System.getProperty("render.dir"), "notice/notice.txt").writeText(trace.joinToString("\n") { "${it.first} ${it.second}" })
        val entered = trace.filter { it.first >= SHOW_AT_MS && it.first < SWIPE_AT_MS && it.second != null }
        val rest = entered.last().second!!
        val overshoot = (rest - entered.minOf { it.second!! }).coerceAtLeast(0f).let { if (entered.first().second!! > rest) it else 0f }
        val restMs = entered.firstOrNull { abs(it.second!! - rest) <= DONE_DP && it.first > entered.first().first }?.first?.minus(entered.first().first)
        val thrown = trace.filter { it.first > SWIPE_AT_MS + SWIPE_MS }
        val goneMs = thrown.firstOrNull { it.second == null }?.first?.minus(SWIPE_AT_MS + SWIPE_MS)
        val summary = "enter rest=${restMs}ms overshoot=${"%.2f".format(overshoot)}dp\nthrow gone=${goneMs}ms"
        File(System.getProperty("render.dir"), "notice/summary.txt").writeText(summary)
        val size = sizeClass(WIDTH_DP / 2f, 48f, WIDTH_DP.toFloat(), HEIGHT_DP.toFloat())
        checkMove("notice enter", if (size == SizeClass.Small) SizeClass.Between else size, overshoot, restMs)
        assertTrue(goneMs != null && goneMs <= MAX_REST_MS, "a thrown notice is still there ${goneMs}ms after the release")
    }
}
