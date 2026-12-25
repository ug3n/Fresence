package app.fresence.desktop.explore

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.PostHolders
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.SceneClock
import app.fresence.desktop.SizeClass
import app.fresence.desktop.VideoFrame
import app.fresence.desktop.boundsOf
import app.fresence.desktop.checkMove
import app.fresence.desktop.postHolders
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.tapText
import app.fresence.desktop.touch
import app.fresence.desktop.useRenderImageLoader
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.model.UploadView
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.clip.ClipHints
import app.fresence.ui.media.ARRIVAL_PILL_TAG
import app.fresence.ui.media.ClipRecorderState
import app.fresence.ui.media.PostLayer
import app.fresence.ui.media.SEND_PREVIEW_TAG
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipCapture
import app.fresence.ui.platform.ClipOutcome
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipResult
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.ClipTake
import app.fresence.ui.room.MEDIA_MENU_TAG
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.SHEET_HANDLE_TAG
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import fresence.media.v1.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.toByteString
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.jetbrains.skia.Image as SkiaImage

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SCALE = 2f
private const val START_NANOS = 2_000_000_000L
private const val SLOWDOWN = 3
private const val MORE_POSTS = 3
private const val MENU_LABEL = "Photos and clips"
private const val POSTS_LABEL = "Your posts"
private const val SEND_LABEL = "Send"
private const val NOTIFY_LABEL = "Notify friends"
private const val OPEN_FULL_LABEL = "Open full size"
private val DELETE_LABELS = listOf("Delete photo", "Delete clip")
private const val CONFIRM_DELETE_LABEL = "Delete"
private const val SERVER_ANSWER_MS = 5900
private const val PHOTO_PATH = "../../ui/screens/src/commonMain/composeResources/drawable/demo_cat.jpg"
private const val CLIP_PATH = "flow-clip.mp4"
private val CLIP_LENGTH = 3.seconds
private const val SCRIM_PROBE_X = 24
private const val SCRIM_PROBE_Y = 100
private const val EXTENT_REF_X = 8
private const val EXTENT_REF_Y = 690
private const val EXTENT_FROM = 540
private const val EXTENT_TO = 740
private const val EXTENT_LEVELS = 4
private const val REST_DP = 0.5f
private const val PILL_RISE_MS = 700
private const val PILL_PROBE_BELOW_DP = 18
private const val PILL_PROBE_SIDE_DP = 8
private const val PILL_PROBE_HALF_WIDTH_DP = 12
private const val PILL_PROBE_LEVELS = 12
private val FAILED = UploadStatus.Failed(ClientError.Offline)
private val SENDING = UploadStatus.Uploading(3_200_000, 8_000_000)

private class FlowRecorder(override var hints: ClipHints) : ClipRecorder {
    var now: () -> Duration = { Duration.ZERO }
    private val session = FlowSession(CueTake { now() })

    override val permitted = true

    override suspend fun requestPermissions() = true

    @Composable
    override fun rememberSession(): ClipSession = session
}

private class FlowSession(private val take: CueTake) : ClipSession {
    @Composable
    override fun Viewfinder(modifier: Modifier) = Image(CatFrame, null, modifier, contentScale = ContentScale.Crop)

    override val capture: ClipCapture get() = take.capture

    override suspend fun use(camera: ClipCamera) = ClipOutcome.DONE

    override suspend fun start() = ClipOutcome.DONE.also { take.start() }

    override suspend fun pause() = ClipResult.Done(ClipTake(CLIP_PATH, CLIP_LENGTH)).also { take.pause() }

    override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = times.map { CatFrame }.asFlow()

    override suspend fun finish(cut: ClipCut?) = ClipResult.Done(CLIP_PATH).also { take.clear() }

    override suspend fun delivered() {}

    override suspend fun discard() = take.clear()
}

private val CatFrame by lazy { SkiaImage.makeFromEncoded(File(PHOTO_PATH).readBytes()).toComposeImageBitmap() }

// The room's media menu as shipped: the button opens the menu, the posts tile opens the list, a post opens over it, then back out step by step.
// `flow.mp4` and `flow-slow.mp4` (3x); `flow.txt`: ms, top and bottom of the menu surface (dp), top of the sheet handle, room brightness at a probe pixel above the menu, the menu extent in pixels, top of the arrival pill in its layout and how far its drawn bottom edge sits below the layout (pixel probe: the rise is a layer translation that semantics bounds do not see), centre x, y and width of the send preview.
// Takes with a send write `<take>.summary` (send preview open and flight, arrival pill rise), gathered in `summary.txt`.
class MediaMenuFlowMockups {
    init {
        useRenderImageLoader()
    }

    private val platform = DesktopPlatform()

    private fun scene(holders: PostHolders, clips: ClipRecorderState?, clock: SceneClock) =
        ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE), coroutineContext = clock) {
            val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = true)
            CompositionLocalProvider(LocalNow provides remember { mutableStateOf(DEMO_START) }) {
                MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                    CompositionLocalProvider(LocalContentColor provides scheme.onSurface, LocalRunner provides rememberRunner(rememberCoroutineScope())) {
                        MediaScreenLayout {
                            Surface(Modifier.fillMaxSize(), color = scheme.surface) {
                                Box(Modifier.fillMaxSize()) {
                                    Text("Friends", Modifier.align(Alignment.Center))
                                    PostLayer(holders.post, holders.outbox, clips = clips, platform = platform, desktop = false)
                                }
                            }
                        }
                    }
                }
            }
        }

    private fun ImageComposeScene.tapLabel(label: String) {
        val node = { n: SemanticsNode -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }
        val at = boundsOf(node)?.center ?: error("nothing labelled $label")
        tap(at)
    }

    private fun ImageComposeScene.tapAction(label: String) {
        val node = { n: SemanticsNode -> n.config.getOrNull(SemanticsActions.OnClick)?.label == label }
        tap(boundsOf(node)?.center ?: error("nothing with the action $label"))
    }

    private fun ImageComposeScene.tap(at: Offset) {
        sendPointerEvent(PointerEventType.Press, at, type = PointerType.Touch)
        sendPointerEvent(PointerEventType.Release, at, type = PointerType.Touch)
    }

    private fun ImageComposeScene.boundsOfTag(tag: String) = boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private class Frame(val ms: Int, val menuTop: Float?, val menuBottom: Float?, val handle: Float?, val pill: Rect?, val preview: Rect?) {
        var pillDrop: Float? = null
    }

    private class Step(val at: Int, val act: Stage.() -> Unit)

    private class SlowDelete(private val inner: Agent, private val answer: Deferred<Unit>) : Agent by inner {
        override suspend fun deleteMedia(media: MediaId) {
            answer.await()
            inner.deleteMedia(media)
        }
    }

    private class ContentAgent(inner: Agent, private val contents: Contents) : Agent by inner {
        override val model = contents.flow

        override suspend fun notifyMedia(media: MediaId) = contents.notified(DEMO_START) { it == media }
    }

    private class Contents {
        private val seed = sampleModel(DemoClock().now())
        private val mine = seed.media.items.getValue(Sample.friends).first { it.owner == seed.me?.account }
        val flow = MutableStateFlow(seed.copy(media = seed.media.copy(items = emptyMap(), uploads = emptyList())))

        fun posts(vararg shown: Int) = flow.update { model ->
            val items = shown.map { n ->
                val id = MediaId(mine.ref.id.bytes.toByteArray().also { it[0] = (it[0] + n).toByte() }.toByteString())
                mine.copy(ref = mine.ref.copy(id = id), postedAt = mine.postedAt?.minus(n.hours), expiresAt = mine.expiresAt + n.hours)
            }
            model.copy(media = model.media.copy(items = mapOf(Sample.friends to items)))
        }

        fun uploads(vararg shown: UploadStatus) = flow.update { model ->
            val views = shown.mapIndexed { n, status -> UploadView(UploadId("up-$n"), Kind.KIND_PHOTO, setOf(Sample.friends), status) }
            model.copy(media = model.media.copy(uploads = views))
        }

        fun notified(at: Instant?, which: (MediaId) -> Boolean = { true }) = flow.update { model ->
            val items = model.media.items.mapValues { (_, shown) -> shown.map { if (which(it.ref.id)) it.copy(notifyAt = at) else it } }
            model.copy(media = model.media.copy(items = items))
        }
    }

    private class Stage(
        val holders: PostHolders,
        val scene: ImageComposeScene,
        val scrimTap: Offset,
        val answer: CompletableDeferred<Unit>,
        val contents: Contents?,
    ) {
        var fabAt = Offset.Zero
        var bellAt = Offset.Zero
        var ms = 0
        val queued = holders.outbox.ui.rows.map { it.id }.toSet()
    }

    private fun Stage.openMenu() = scene.tapLabel(MENU_LABEL)

    private fun Stage.pressFab() {
        val node = { n: SemanticsNode -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(MENU_LABEL) == true }
        val at = scene.boundsOf(node)?.center ?: error("nothing labelled $MENU_LABEL")
        fabAt = at
        scene.touch(PointerEventType.Press, at, ms)
    }

    private fun Stage.liftFab() = scene.touch(PointerEventType.Release, fabAt, ms)

    private fun Stage.takePhoto() = holders.post.prepare(LocalFile(File(PHOTO_PATH).absolutePath), Kind.KIND_PHOTO)

    private fun Stage.sendPending() {
        check(scene.tapText(SEND_LABEL)) { "no $SEND_LABEL button" }
    }

    private fun Stage.finishUpload() = holders.outbox.ui.rows.filter { it.id !in queued }.forEach { row -> runBlocking { holders.agent.cancelUpload(row.id) } }

    private fun Stage.deletePost() = check(DELETE_LABELS.any { scene.tapText(it) }) { "no delete button" }

    private fun Stage.confirmDelete() = check(scene.tapText(CONFIRM_DELETE_LABEL)) { "no $CONFIRM_DELETE_LABEL button" }

    private fun Stage.openList() = scene.tapLabel(POSTS_LABEL)

    private fun Stage.openPost(index: Int) = holders.post.open(holders.post.ui.posts[index].media)

    private fun Stage.backToList() = holders.post.closeSheet()

    private fun Stage.openFull() = scene.tapAction(OPEN_FULL_LABEL)

    private fun Stage.exitFull() = scene.tap(scene.boundsOfTag(VIEWER_CLOSE)?.center ?: error("no viewer close button"))

    private fun Stage.tapScrim() = scene.tap(scrimTap)

    @Suppress("ktlint:standard:max-line-length")
    private fun record(
        name: String,
        slowdown: Int,
        durationMs: Int,
        morePosts: Int,
        withClips: Boolean,
        slowAgent: Boolean,
        fresh: Boolean,
        withContents: Boolean,
        steps: List<Step>,
    ): Pair<String, List<Frame>> {
        val job = Job()
        val clock = SceneClock()
        val answer = CompletableDeferred<Unit>().also { if (!slowAgent) it.complete(Unit) }
        val contents = if (withContents) Contents() else null
        val through: (Agent) -> Agent = { agent -> SlowDelete(agent, answer).let { if (contents == null) it else ContentAgent(it, contents) } }
        val holders = postHolders(platform, morePosts = morePosts, withUploads = !fresh, through = through)(CoroutineScope(job + clock))
        val recorder = FlowRecorder(if (fresh) ClipHints() else ClipHints.Learned)
        val clips = if (withClips) ClipRecorderState(recorder).also { state -> recorder.now = { state.control.now } } else null
        val frames = mutableListOf<Frame>()
        val scrim = mutableMapOf<Int, Float>()
        val extent = mutableMapOf<Int, String>()
        scene(holders, clips, clock).use { scene ->
            scene.settle(waitMs = 1500).close()
            val stage = Stage(holders, scene, Offset(SCRIM_PROBE_X * SCALE, SCRIM_PROBE_Y * SCALE), answer, contents)
            var lastMs = -1
            saveVideo(
                name + if (slowdown == 1) "" else "-slow",
                scene,
                durationMs,
                slowdown = slowdown,
                startNanos = START_NANOS,
                clock = clock,
                frame = { frame ->
                    val at = (SCRIM_PROBE_Y * SCALE).toInt() * frame.width + (SCRIM_PROBE_X * SCALE).toInt()
                    scrim[frame.ms] = (0..2).sumOf { frame.bgra[at * 4 + it].toInt() and 0xFF } / 3f
                    extent[frame.ms] = menuExtent(frame)
                    frames.lastOrNull()?.takeIf { it.ms == frame.ms }?.let { it.pillDrop = it.pill?.let { pill -> pillDrop(frame, pill) } }
                },
            ) { ms ->
                if (ms == lastMs) return@saveVideo
                stage.ms = ms
                steps.filter { lastMs < it.at && ms >= it.at }.forEach { it.act(stage) }
                val menu = scene.boundsOfTag(MEDIA_MENU_TAG)
                val preview = scene.boundsOfTag(SEND_PREVIEW_TAG)?.inDp()
                frames +=
                    Frame(
                        ms,
                        menu?.top?.div(SCALE),
                        menu?.bottom?.div(SCALE),
                        scene.boundsOfTag(SHEET_HANDLE_TAG)?.top?.div(SCALE),
                        scene.boundsOfTag(ARRIVAL_PILL_TAG)?.inDp(),
                        preview,
                    )
                lastMs = ms
            }
        }
        job.cancel()
        return frames.joinToString("\n") { line(it, scrim[it.ms], extent[it.ms]) } to frames
    }

    private fun line(frame: Frame, scrim: Float?, extent: String?): String {
        val preview = frame.preview?.let { "%.1f %.1f %.1f".format(it.center.x, it.center.y, it.width) } ?: "-"
        val pillDrop = frame.pillDrop?.let { "%.1f".format(it) } ?: "-"
        return "${frame.ms} ${frame.menuTop} ${frame.menuBottom} ${frame.handle} $scrim $extent ${frame.pill?.top} $pillDrop $preview"
    }

    private fun sendCurves(name: String, frames: List<Frame>, sendAt: Int): List<String> {
        val shown = frames.filter { it.preview != null }
        val open = shown.filter { it.ms < sendAt }
        val flight = frames.filter { it.ms >= sendAt && it.preview != null }
        val pillFrom = frames.firstOrNull { it.pillDrop != null }?.ms
        val pill = frames.filter { pillFrom != null && it.pillDrop != null && it.ms <= pillFrom + PILL_RISE_MS }
        return listOf(
            curve("$name send-open width", open, SizeClass.Large) { it.preview!!.width },
            curve("$name send-flight y", flight, SizeClass.Large) { it.preview!!.center.y },
            curve("$name send-flight width", flight, SizeClass.Large) { it.preview!!.width },
            curve("$name arrival-pill drop", pill, SizeClass.Small) { it.pillDrop!! },
        )
    }

    private fun curve(name: String, window: List<Frame>, size: SizeClass, pick: (Frame) -> Float): String {
        if (window.size < 3) return "$name no samples"
        val start = pick(window.first())
        val end = pick(window.last())
        val sign = if (end >= start) 1f else -1f
        val overshoot = window.maxOf { (pick(it) - end) * sign }.coerceAtLeast(0f)
        val late = window.lastOrNull { abs(pick(it) - end) > REST_DP }
        val rest = if (late == null) 0 else window.firstOrNull { it.ms > late.ms }?.ms?.minus(window.first().ms)
        val step = window.zipWithNext().maxOf { (a, b) -> abs(pick(b) - pick(a)) }
        checkMove(name, size, overshoot, rest)
        return "$name ${"%.1f".format(start)}->${"%.1f".format(end)}dp rest=${rest}ms overshoot=${"%.2f".format(overshoot)}dp maxStep=${"%.1f".format(step)}dp"
    }

    private fun lum(frame: VideoFrame, x: Int, y: Int): Int {
        val at = (y * frame.width + x) * 4
        return (0..2).sumOf { frame.bgra[at + it].toInt() and 0xFF } / 3
    }

    private fun Rect.inDp() = Rect(left / SCALE, top / SCALE, right / SCALE, bottom / SCALE)

    private fun pillDrop(frame: VideoFrame, pill: Rect): Float? {
        val cx = (pill.center.x * SCALE).toInt()
        val from = (pill.top * SCALE).toInt()
        val below = ((pill.bottom + PILL_PROBE_BELOW_DP) * SCALE).toInt().coerceAtMost(frame.height - 1)
        val ref = lum(frame, ((pill.left - PILL_PROBE_SIDE_DP) * SCALE).toInt().coerceAtLeast(0), (pill.center.y * SCALE).toInt())
        val columns = (-PILL_PROBE_HALF_WIDTH_DP..PILL_PROBE_HALF_WIDTH_DP step PILL_PROBE_HALF_WIDTH_DP).map { cx + (it * SCALE).toInt() }
        val edge = (below downTo from).firstOrNull { y -> columns.any { x -> abs(lum(frame, x, y) - ref) > PILL_PROBE_LEVELS } } ?: return null
        return (edge + 1) / SCALE - pill.bottom
    }

    private fun menuExtent(frame: VideoFrame): String {
        val cx = (WIDTH_DP / 2 * SCALE).toInt()
        val ref = lum(frame, (EXTENT_REF_X * SCALE).toInt(), (EXTENT_REF_Y * SCALE).toInt())
        val differs = { x: Int, y: Int -> kotlin.math.abs(lum(frame, x, y) - ref) > EXTENT_LEVELS }
        val ys = ((EXTENT_FROM * SCALE).toInt()..(EXTENT_TO * SCALE).toInt()).filter { differs(cx, it) }
        if (ys.isEmpty()) return "-"
        val mid = (ys.first() + ys.last()) / 2
        val xs = (0 until frame.width).filter { differs(it, mid) }
        if (xs.isEmpty()) return "-"
        return "${ys.first() / SCALE} ${ys.last() / SCALE} ${(xs.last() - xs.first()) / SCALE}"
    }

    @Suppress("ktlint:standard:max-line-length")
    private fun run(
        name: String,
        durationMs: Int,
        morePosts: Int,
        steps: List<Step>,
        withClips: Boolean = false,
        slowAgent: Boolean = false,
        fresh: Boolean = false,
        sendAt: Int? = null,
        withContents: Boolean = false,
    ) {
        val (trace, frames) = record("media-menu-flow/$name", 1, durationMs, morePosts, withClips, slowAgent, fresh, withContents, steps)
        record("media-menu-flow/$name", SLOWDOWN, durationMs, morePosts, withClips, slowAgent, fresh, withContents, steps)
        val dir = File(System.getProperty("render.dir"), "media-menu-flow")
        File(dir, "$name.txt").writeText(trace)
        val summary = File(dir, "$name.summary")
        if (sendAt == null) summary.delete() else summary.writeText(sendCurves(name, frames, sendAt).joinToString("\n"))
        File(dir, "summary.txt").writeText(
            dir.listFiles { f ->
                f.name.endsWith(".summary")
            }.orEmpty().sortedBy { it.name }.joinToString("\n") { it.readText() },
        )
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun flow() = run(
        "flow",
        8000,
        0,
        listOf(
            Step(300) {
                openMenu()
            },
            Step(1500) { openList() },
            Step(2800) { openPost(0) },
            Step(4000) { backToList() },
            Step(5200) { tapScrim() },
            Step(6600) { tapScrim() },
        ),
    )

    @Test
    fun contents() = run(
        "contents",
        10000,
        0,
        listOf(
            Step(300) { openMenu() },
            Step(1300) { contents?.posts(0) },
            Step(2300) { contents?.uploads(FAILED) },
            Step(3200) { openList() },
            Step(4000) { contents?.posts(0, 1, 2) },
            Step(5000) { contents?.uploads(FAILED, SENDING) },
            Step(6000) { contents?.uploads(FAILED) },
            Step(7000) { contents?.uploads() },
            Step(8000) { contents?.posts(0, 2) },
        ),
        withContents = true,
    )

    private fun Stage.tapBell() {
        val label = { n: SemanticsNode -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(NOTIFY_LABEL) == true }
        bellAt = scene.boundsOf(label)?.center ?: error("nothing labelled $NOTIFY_LABEL")
        scene.tap(bellAt)
    }

    // There is no way back for the user: the model takes the mark back to show the reverse move.
    @Test
    fun notifyBell() = run(
        "notify",
        7000,
        0,
        listOf(
            Step(0) {
                contents?.posts(0)
                contents?.notified(null)
            },
            Step(300) { openMenu() },
            Step(1300) { openList() },
            Step(2200) { openPost(0) },
            Step(3400) { tapBell() },
            Step(4600) { contents?.notified(null) },
            Step(5800) { tapBell() },
            Step(5900) { scene.tap(bellAt) },
        ),
        withContents = true,
    )

    @Test
    fun tapOpen() = run(
        "tap",
        4000,
        0,
        listOf(
            Step(300) { pressFab() },
            Step(380) { liftFab() },
            Step(1500) { pressFab() },
            Step(1580) { liftFab() },
            Step(2500) { pressFab() },
            Step(2580) { liftFab() },
            Step(3300) { pressFab() },
            Step(3380) { liftFab() },
        ),
        withClips = true,
    )

    @Test
    fun addImage() = run(
        "image",
        7000,
        0,
        listOf(
            Step(300) { pressFab() },
            Step(380) { liftFab() },
            Step(1500) { takePhoto() },
            Step(3000) { sendPending() },
            Step(3800) { finishUpload() },
        ),
        withClips = true,
        sendAt = 3000,
    )

    @Test
    fun addImageWide() = run(
        "image-wide",
        7000,
        0,
        listOf(
            Step(300) { pressFab() },
            Step(380) { liftFab() },
            Step(1500) { takePhoto() },
            Step(3000) { sendPending() },
            Step(3800) { finishUpload() },
        ),
        withClips = true,
        fresh = true,
        sendAt = 3000,
    )

    @Test
    fun addClip() = run(
        "clip",
        8000,
        0,
        listOf(
            Step(300) { pressFab() },
            Step(2300) { liftFab() },
            Step(4300) { sendPending() },
            Step(5300) { finishUpload() },
        ),
        withClips = true,
        sendAt = 4300,
    )

    @Test
    fun removeOne() = run("remove", 8000, MORE_POSTS, removeSteps(1), withClips = true, slowAgent = true)

    @Test
    fun removeLast() = run("remove-last", 8000, 0, removeSteps(0), withClips = true, slowAgent = true)

    private fun removeSteps(index: Int) = listOf(
        Step(300) { pressFab() },
        Step(380) { liftFab() },
        Step(1500) { openList() },
        Step(2800) { openPost(index) },
        Step(4200) { deletePost() },
        Step(5200) { confirmDelete() },
        Step(SERVER_ANSWER_MS) { answer.complete(Unit) },
    )

    @Test
    fun severalPosts() = run(
        "several",
        11000,
        MORE_POSTS,
        listOf(
            Step(300) { openMenu() },
            Step(1500) { openList() },
            Step(2800) { openPost(1) },
            Step(4000) { backToList() },
            Step(5200) { openPost(2) },
            Step(6400) { backToList() },
            Step(7600) { tapScrim() },
            Step(9000) { tapScrim() },
        ),
    )

    @Test
    fun viewerFromList() = run(
        "viewer-list",
        6000,
        MORE_POSTS,
        listOf(Step(300) { openMenu() }, Step(1500) { openList() }, Step(2800) { openFull() }, Step(4200) { exitFull() }),
    )

    @Test
    fun viewerFromDetail() = run(
        "viewer-detail",
        7000,
        MORE_POSTS,
        listOf(Step(300) { openMenu() }, Step(1500) { openList() }, Step(2800) { openPost(1) }, Step(4000) { openFull() }, Step(5400) { exitFull() }),
    )
}
