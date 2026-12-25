package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.SceneClock
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.useRenderImageLoader
import app.fresence.desktop.withDescendants
import app.fresence.model.LocalFile
import app.fresence.ui.media.OutboxState
import app.fresence.ui.media.PostLayer
import app.fresence.ui.media.PostState
import app.fresence.ui.media.SEND_DISMISS_TAG
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SCALE = 2f
private const val DISMISS_MS = 400
private const val DURATION_MS = 1400
private const val TAIL_DP = 10f
private const val REST_DP = 0.5f
private const val PHOTO_PATH = "../../ui/screens/src/commonMain/composeResources/drawable/demo_cat.jpg"

class SendDismissMockups {
    private class Frame(val ms: Int, val top: Float?, val finger: Float, val shade: Int)

    private fun record(slowdown: Int, fixture: String? = null): List<Frame> {
        useRenderImageLoader()
        val sceneClock = SceneClock()
        val scope = CoroutineScope(Job() + sceneClock)
        val clock = DemoClock()
        val agent = SampleAgent(clock)
        val post = PostState(agent, Sample.friends, clock, null)
        val outbox = OutboxState(agent)
        val back = SceneBack()
        val events = fixture?.let(::load) ?: listOf(Recorded("completed", 0f, 0, 0f, 0))
        val duration = fixture?.let { DISMISS_MS + events.last().atMs.toInt() + 1000 } ?: DURATION_MS
        post.prepare(LocalFile(PHOTO_PATH), Kind.KIND_PHOTO)
        try {
            return ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE), coroutineContext = sceneClock) {
                val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
                DisposableEffect(dispatcher) {
                    dispatcher.addInput(back)
                    onDispose { dispatcher.removeInput(back) }
                }
                val scheme = fallbackColorScheme(true)
                MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                    CompositionLocalProvider(LocalContentColor provides scheme.onSurface, LocalRunner provides rememberRunner(rememberCoroutineScope())) {
                        Box(Modifier.fillMaxSize().background(scheme.surfaceContainerLowest), contentAlignment = Alignment.Center) {
                            Text("Friends")
                            PostLayer(post, outbox, null, DesktopPlatform(), desktop = false)
                        }
                    }
                }
            }.use { scene ->
                scene.settle(waitMs = 300).close()
                val trace = mutableListOf<Frame>()
                var sent = 0
                var finger = 0f
                var top: Float? = null
                var framed = -1
                var lastMs = -1
                val name = "send-dismiss/${fixture?.replace("/handler-", "-") ?: "dismiss"}" + if (slowdown == 1) "" else "-slow"
                saveVideo(
                    name,
                    scene,
                    duration,
                    slowdown = slowdown,
                    startNanos = 2_000_000_000L,
                    clock = sceneClock,
                    frame = { frame ->
                        if (frame.ms != framed) {
                            val at = (20 * frame.width + 20) * 4
                            trace += Frame(frame.ms, top, finger, frame.bgra[at].toInt() and 0xff)
                            framed = frame.ms
                        }
                    },
                ) { ms ->
                    if (lastMs == ms) return@saveVideo
                    while (sent < events.size && DISMISS_MS + events[sent].atMs <= ms) {
                        val event = events[sent++]
                        if (event.phase == "started" || event.phase == "progressed") finger = event.progress * HEIGHT_DP
                        back.dispatch(event)
                    }
                    val layer = scene.semanticsOwners.asSequence().flatMap { it.unmergedRootSemanticsNode.withDescendants() }
                        .firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == SEND_DISMISS_TAG }
                    top = layer?.positionInRoot?.y?.div(SCALE)
                    lastMs = ms
                }
                trace
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun dismiss() {
        val trace = record(1)
        record(3)
        val after = trace.filter { it.ms >= DISMISS_MS }
        val drawn = after.mapNotNull { it.top }
        assertTrue(drawn.size > 2, "the snapshot must stay drawn during the close")
        assertTrue(drawn.last() > HEIGHT_DP - REST_DP, "the snapshot must reach the exit")
        val overshoot = (drawn.max() - HEIGHT_DP).coerceAtLeast(0f)
        assertTrue(overshoot < 1f, "dismiss overshoot ${overshoot}dp")
        assertTrue(drawn.zipWithNext().all { (a, b) -> b >= a }, "dismiss must only move down")
        val restMs = after.first { it.top == null }.ms - DISMISS_MS
        val tail = after.zipWithNext().first { (a, b) -> a.top != null && b.top != null && b.top >= HEIGHT_DP - TAIL_DP }
        val speed = (tail.second.top!! - tail.first.top!!) / (tail.second.ms - tail.first.ms) * 1000
        val dir = File(System.getProperty("render.dir"), "send-dismiss")
        File(dir, "dismiss.txt").writeText(trace.joinToString("\n") { "${it.ms} ${it.top}" })
        File(dir, "dismiss-summary.txt").writeText("dismiss overshoot=${"%.2f".format(overshoot)}dp rest=${restMs}ms tailSpeed=${"%.1f".format(speed)}dp/s\n")
    }

    private fun jumps(frames: List<Frame>): Int {
        val steps = frames.zipWithNext { a, b -> if (a.top != null && b.top != null) abs(b.top - a.top) else 0f }
        val finger = frames.zipWithNext { a, b -> abs(b.finger - a.finger) }
        return steps.indices.count { at ->
            val neighbours = maxOf(steps.getOrNull(at - 1) ?: 0f, steps.getOrNull(at + 1) ?: 0f)
            val input = (at - 1..at + 1).maxOf { finger.getOrNull(it) ?: 0f }
            steps[at] > HEIGHT_DP * 0.03f && steps[at] > maxOf(2f * neighbours, input + 1f)
        }
    }

    @Test
    fun gestures() {
        val dir = File(System.getProperty("render.dir"), "send-dismiss").apply { mkdirs() }
        val summaries = mutableListOf<String>()
        val failures = mutableListOf<String>()
        for (phone in listOf("PJZ110", "23021RAAEG")) {
            for (kind in listOf("commit", "fling", "cancel-late", "cancel-5")) {
                val fixture = "$phone/handler-$kind"
                val frames = record(1, fixture)
                val slow = record(3, fixture)
                val release = DISMISS_MS + load(fixture).last().atMs.toInt()
                val leaves = kind == "commit" || kind == "fling"
                val after = frames.filter { it.ms >= release }
                val tops = (frames + slow).mapNotNull { it.top }
                val overshoot = maxOf((-tops.min()).coerceAtLeast(0f), (tops.max() - HEIGHT_DP).coerceAtLeast(0f))
                val reversals = if (leaves) {
                    listOf(frames, slow).sumOf { take ->
                        take.filter { it.ms >= release }.mapNotNull { it.top }.zipWithNext().count { (a, b) -> b < a }
                    }
                } else {
                    0
                }
                val rest = if (leaves) {
                    after.firstOrNull { it.top == null }?.ms
                } else {
                    after.getOrNull(after.indexOfLast { abs(it.top ?: 0f) > REST_DP } + 1)?.ms
                }
                val tail = after.zipWithNext().lastOrNull { (a, b) ->
                    a.top != null && b.top != null && if (leaves) a.top < HEIGHT_DP - TAIL_DP else a.top > TAIL_DP
                }
                val speed = tail?.let { (a, b) -> abs(b.top!! - a.top!!) / (b.ms - a.ms) * 1000 } ?: 0f
                val jumps = jumps(frames)
                val slowJumps = jumps(slow)
                val shadeStart = frames.first().shade
                val shadePeak = frames.maxBy { it.top ?: 0f }.shade
                val shadeEnd = frames.last().shade
                val line = "$phone $kind overshoot=${"%.2f".format(overshoot)}dp rest=${rest?.minus(release)}ms " +
                    "tailSpeed=${"%.1f".format(speed)}dp/s jumps=$jumps slowJumps=$slowJumps " +
                    "shade=$shadeStart/$shadePeak/$shadeEnd"
                summaries += line
                File(dir, "$phone-$kind.txt").writeText(
                    (listOf("ms top_dp finger_dp shade") + frames.map { "${it.ms} ${it.top} ${it.finger} ${it.shade}" }).joinToString("\n"),
                )
                if (overshoot >= 1f || reversals > 0 || rest == null || jumps > 0 || slowJumps > 0) failures += line
                if (frames.none { it.ms < release && (it.top ?: 0f) > 1f }) failures += "$line never followed"
                if (abs(shadePeak - shadeStart) <= 1 ||
                    if (leaves) abs(shadeEnd - shadeStart) <= 1 else abs(shadeEnd - shadeStart) > 1
                ) {
                    failures += "$line scrim"
                }
                if (leaves && frames.last().top != null || !leaves && frames.last().top != 0f) failures += "$line destination"
            }
        }
        File(dir, "summary.txt").writeText(summaries.joinToString("\n", postfix = "\n"))
        check(failures.isEmpty()) { failures.joinToString("\n") }
    }
}
