package app.fresence.desktop.explore

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.demo.DEMO_START
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.RoomsHomeHolders
import app.fresence.desktop.SizeClass
import app.fresence.desktop.boundsOf
import app.fresence.desktop.onUiThread
import app.fresence.desktop.postHolders
import app.fresence.desktop.roomsHome
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.touch
import app.fresence.desktop.useRenderImageLoader
import app.fresence.desktop.withDescendants
import app.fresence.model.AppModel
import app.fresence.model.RoomId
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.media.ClipRecorderState
import app.fresence.ui.media.PostLayer
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipCapture
import app.fresence.ui.platform.ClipOutcome
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipResult
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.DetachedClip
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.StillShot
import app.fresence.ui.rooms.RoomPosts
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.test.Test

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SCALE = 2f
private val WidthPx = (WIDTH_DP * SCALE).toInt()
private val HeightPx = (HEIGHT_DP * SCALE).toInt()
private const val DURATION_MS = 3600
private const val PULL_DURATION_MS = 2800
private const val PULL_FROM_MS = 500
private const val PULL_TO_MS = 1100
private const val RELEASE_MS = 1300
private const val PULL_DP = 320f
private const val TALL_FROM_DP = 150f
private const val TALL_PULL_DP = 560f
private const val UP_FROM_DP = 700f
private const val UP_PULL_DP = -460f
private const val UP_TALL_PULL_DP = -540f
private const val PULL_PERIOD_MS = 1350
private val Wheels = listOf(300 to 1f, 1500 to 1f, 2700 to -1f)
private const val DONE_DP = 0.5f
private const val MAX_REST_MS = 600
private const val CHANGE_AT_MS = 500
private const val CHANGE_DURATION_MS = 1800
private const val PANEL_AT_MS = 300
private const val PICK_AT_MS = 1300
private const val PICK_DURATION_MS = 2400
private const val PICKED = "Office"
private const val CLOSE_AT_MS = 1100
private const val REOPEN_AT_MS = 1700
private const val PANEL_PICK_AT_MS = 2700
private const val PANEL_TAKE_MS = 3800
private const val STALL_STEADY_MS = 33
private const val STALL_FRAME_MS = 90
private const val PANEL_START_NANOS = 1_000_000_000L
private const val NANOS_PER_MS = 1_000_000L

private object IdleRecorder : ClipRecorder {
    override val permitted = true

    override suspend fun requestPermissions() = true

    @Composable
    override fun rememberSession(): ClipSession = remember { IdleSession }
}

private object IdleSession : ClipSession {
    @Composable
    override fun Viewfinder(modifier: Modifier) {}

    override val capture: ClipCapture get() = ClipCapture.Idle

    override suspend fun use(camera: ClipCamera) = ClipOutcome.DONE

    override suspend fun start() = ClipOutcome.DONE

    override suspend fun pause() = ClipResult.Empty

    override suspend fun finish(cut: ClipCut?) = ClipResult.Empty

    override suspend fun delivered() {}

    override suspend fun stop() = Unit

    override suspend fun discard() {}

    override suspend fun shoot(framed: () -> Unit): StillShot? = null

    override suspend fun detach(): DetachedClip? = null
}

private class ClipPlatform(base: Platform) : Platform by base {
    override val clipRecorder: ClipRecorder = IdleRecorder
}

// summary.txt: per take, ms from the wheel step or the release until the room it rests on is within 0.5 dp of its rest, and its overshoot in dp,
// traced by the top of that room's page from the frame its title shows; `<take>.txt` has the trace.
class RoomSwitchMockups {
    private val platform = DesktopPlatform()

    init {
        useRenderImageLoader()
    }

    private fun scene(start: RoomId? = Sample.friends, edit: (AppModel) -> AppModel = { it }, onHome: (RoomsHomeHolders) -> Unit = {}, fab: Boolean = false) =
        ImageComposeScene(WidthPx, HeightPx, Density(SCALE)) {
            val scheme = fallbackColorScheme(true)
            CompositionLocalProvider(LocalNow provides remember { mutableStateOf(DEMO_START) }) {
                MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                    CompositionLocalProvider(LocalContentColor provides scheme.onSurface, LocalRunner provides rememberRunner(rememberCoroutineScope())) {
                        Surface(Modifier.fillMaxSize(), color = scheme.surface) {
                            val scope = rememberCoroutineScope()
                            val home = remember { roomsHome(start, edit = edit)(scope).also(onHome) }
                            val shown = if (fab) ClipPlatform(platform) else platform
                            val posts = remember { if (fab) postHolders(shown)(scope) else null }
                            val clips = remember { if (fab) ClipRecorderState(IdleRecorder) else null }
                            RoomsScreen(
                                home.rooms,
                                shown,
                                {},
                                {},
                                home.status,
                                {},
                                {},
                                postLayer = posts?.let { holders ->
                                    RoomPosts(holders.post) { PostLayer(holders.post, holders.outbox, clips, shown, desktop = false) }
                                },
                            )
                        }
                    }
                }
            }
        }

    private fun ImageComposeScene.title(): Offset? = boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == "room_title" }?.center

    private class Frame(val ms: Int, val title: String?, val pageTop: Float?)

    private class Move(val doneMs: Int?, val overshootDp: Float, val trace: List<Pair<Int, Float>> = emptyList()) {
        fun line(name: String) = "$name done=${doneMs}ms overshoot=${"%.2f".format(Locale.ROOT, overshootDp)}dp"
    }

    private fun ImageComposeScene.frame(ms: Int): Frame {
        val nodes = semanticsOwners.flatMap { it.rootSemanticsNode.withDescendants() }
        fun tagged(tag: String) = nodes.filter { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        val title = tagged("room_title").firstOrNull()?.config?.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
        val page = tagged("room_page").firstOrNull { it.children.isNotEmpty() }
        return Frame(ms, title, page?.positionInRoot?.y?.div(SCALE))
    }

    private fun move(frames: List<Frame>, from: Int, to: Int): Move {
        val part = frames.filter { it.ms in from until to }
        val end = part.lastOrNull() ?: return Move(null, 0f)
        val trace = part.filter { it.title == end.title }.mapNotNull { frame -> frame.pageTop?.let { frame.ms to it } }
        if (trace.size < 2) return Move(null, 0f)
        val rest = trace.last().second
        val down = trace.first().second < rest
        val done = trace.firstOrNull { abs(it.second - rest) <= DONE_DP }?.first?.minus(from)
        val overshoot = trace.maxOf { if (down) it.second - rest else rest - it.second }.coerceAtLeast(0f)
        return Move(done, overshoot, trace)
    }

    private fun record(name: String, slowdown: Int): List<Frame> = scene().use { scene ->
        scene.settle(waitMs = 1500).close()
        val at = scene.title() ?: error("no room title")
        val frames = mutableListOf<Frame>()
        var lastMs = -1
        saveVideo("room-switch/$name", scene, DURATION_MS, slowdown = slowdown, startNanos = 1_000_000_000L) { ms ->
            if (ms == lastMs) return@saveVideo
            Wheels.filter { (wheelAt, _) -> lastMs < wheelAt && ms >= wheelAt }.forEach { (_, delta) ->
                scene.sendPointerEvent(PointerEventType.Scroll, at, scrollDelta = Offset(0f, delta))
            }
            frames += scene.frame(ms)
            lastMs = ms
        }
        frames
    }

    private fun pull(
        name: String,
        slowdown: Int,
        start: RoomId = Sample.friends,
        edit: (AppModel) -> AppModel = { it },
        fromDp: Float = HEIGHT_DP / 2f,
        pullDp: Float = PULL_DP,
        pulls: Int = 1,
        fab: Boolean = false,
    ): List<Frame> = scene(start, edit, fab = fab).use { scene ->
        scene.settle(waitMs = 1500).close()
        val from = Offset(WIDTH_DP / 2f, fromDp) * SCALE
        val to = from + Offset(0f, pullDp * SCALE)
        val frames = mutableListOf<Frame>()
        var lastMs = -1
        val duration = PULL_DURATION_MS + (pulls - 1) * PULL_PERIOD_MS
        saveVideo("room-switch/$name", scene, duration, slowdown = slowdown, startNanos = 1_000_000_000L) { ms ->
            if (ms == lastMs) return@saveVideo
            val shift = (ms / PULL_PERIOD_MS).coerceAtMost(pulls - 1) * PULL_PERIOD_MS
            val at = ms - shift
            val lastAt = lastMs - shift
            when {
                lastAt < PULL_FROM_MS && at >= PULL_FROM_MS -> scene.touch(PointerEventType.Press, from, ms)
                at in PULL_FROM_MS..PULL_TO_MS -> {
                    val along = (at - PULL_FROM_MS).toFloat() / (PULL_TO_MS - PULL_FROM_MS)
                    scene.touch(PointerEventType.Move, lerp(from, to, along), ms)
                }
                lastAt < RELEASE_MS && at >= RELEASE_MS -> scene.touch(PointerEventType.Release, to, ms)
            }
            frames += scene.frame(ms)
            lastMs = ms
        }
        frames
    }

    private fun summary(lines: List<Pair<String, Move>>) {
        val dir = File(System.getProperty("render.dir"), "room-switch").apply { mkdirs() }
        val file = File(dir, "summary.txt")
        val kept = if (file.exists()) file.readLines().filter { line -> lines.none { line.startsWith("${it.first} ") } } else emptyList()
        file.writeText((kept + lines.map { (name, move) -> move.line(name) }).joinToString("\n", postfix = "\n"))
        lines.forEach { (name, move) ->
            File(dir, "$name.txt").writeText(move.trace.joinToString("\n") { (ms, y) -> "$ms $y" })
        }
        lines.forEach { (name, move) ->
            check(move.overshootDp <= SizeClass.Large.maxOvershootDp!!) { "room switch $name overshoots ${move.overshootDp}dp" }
            check(move.doneMs != null && move.doneMs <= MAX_REST_MS) { "room switch $name rests after ${move.doneMs}ms" }
        }
    }

    private fun pulled(name: String, frames: List<Frame>) = name to move(frames, RELEASE_MS, PULL_DURATION_MS)

    @Test
    fun pullDown() {
        val frames = pull("pull-down", 1)
        pull("pull-down-slow", 3)
        summary(listOf(pulled("pull-down", frames)))
    }

    private fun tallRoom(model: AppModel, tall: RoomId): AppModel {
        val friends = model.rooms.first { it.id == Sample.friends }
        return model.copy(
            rooms = model.rooms.map { if (it.id == tall) it.copy(members = friends.members) else it },
            cards = model.cards + (tall to model.cards.getValue(Sample.friends)),
        )
    }

    private fun tallRoomAbove(model: AppModel) = tallRoom(model, model.rooms.last().id)

    private fun tallRoomBelow(model: AppModel) = tallRoom(model, Sample.office)

    @Test
    fun pullDownIntoATallRoom() {
        val frames = pull("pull-tall", 1, Sample.weekend, ::tallRoomAbove, TALL_FROM_DP, TALL_PULL_DP, pulls = 2)
        pull("pull-tall-slow", 3, Sample.weekend, ::tallRoomAbove, TALL_FROM_DP, TALL_PULL_DP, pulls = 2)
        summary(listOf("pull-tall" to move(frames, RELEASE_MS + PULL_PERIOD_MS, PULL_DURATION_MS + PULL_PERIOD_MS)))
    }

    @Test
    fun pullUp() {
        val frames = pull("pull-up", 1, Sample.weekend, fromDp = UP_FROM_DP, pullDp = UP_PULL_DP, fab = true)
        pull("pull-up-slow", 3, Sample.weekend, fromDp = UP_FROM_DP, pullDp = UP_PULL_DP, fab = true)
        summary(listOf(pulled("pull-up", frames)))
    }

    @Test
    fun pullUpIntoATallRoom() {
        val frames = pull("pull-up-tall", 1, Sample.weekend, ::tallRoomBelow, UP_FROM_DP, UP_TALL_PULL_DP, fab = true)
        pull("pull-up-tall-slow", 3, Sample.weekend, ::tallRoomBelow, UP_FROM_DP, UP_TALL_PULL_DP, fab = true)
        summary(listOf(pulled("pull-up-tall", frames)))
    }

    private fun change(name: String, slowdown: Int, action: (RoomsHomeHolders) -> Unit) {
        var home: RoomsHomeHolders? = null
        scene(onHome = { home = it }).use { scene ->
            scene.settle(waitMs = 1500).close()
            var lastMs = -1
            saveVideo("room-switch/$name", scene, CHANGE_DURATION_MS, slowdown = slowdown, startNanos = 1_000_000_000L) { ms ->
                if (lastMs < CHANGE_AT_MS && ms >= CHANGE_AT_MS) action(home ?: error("no home"))
                lastMs = ms
            }
        }
    }

    private fun everyRoomLeft(home: RoomsHomeHolders) {
        home.rooms.ui.rooms.forEach { home.rooms.leave(it.id) }
    }

    @Test
    fun lastRoomLeft() {
        change("zero-rooms", 1, ::everyRoomLeft)
        change("zero-rooms-slow", 3, ::everyRoomLeft)
    }

    private fun pick(name: String, slowdown: Int): List<Frame> = scene().use { scene ->
        scene.settle(waitMs = 1500).close()
        val title = scene.title() ?: error("no room title")
        val frames = mutableListOf<Frame>()
        var lastMs = -1
        saveVideo("room-switch/$name", scene, PICK_DURATION_MS, slowdown = slowdown, startNanos = 1_000_000_000L) { ms ->
            if (ms == lastMs) return@saveVideo
            if (lastMs < PANEL_AT_MS && ms >= PANEL_AT_MS) scene.tap(title, ms)
            if (lastMs < PICK_AT_MS && ms >= PICK_AT_MS) {
                val row = scene.boundsOf { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == PICKED } == true }
                scene.tap(row?.center ?: error("no $PICKED row in the room panel"), ms)
            }
            frames += scene.frame(ms)
            lastMs = ms
        }
        frames
    }

    private fun ImageComposeScene.tap(at: Offset, ms: Int) {
        touch(PointerEventType.Press, at, ms)
        touch(PointerEventType.Release, at, ms)
    }

    @Test
    fun pickFromThePanel() {
        val frames = pick("pick", 1)
        pick("pick-slow", 3)
        summary(listOf("pick" to move(frames, PICK_AT_MS, PICK_DURATION_MS)))
    }

    private class PanelFrame(val ms: Int, val title: String?, val panelWidth: Float?)

    private fun panelTake(name: String, slowdown: Int): List<PanelFrame> = scene().use { scene ->
        scene.settle(waitMs = 1500).close()
        val title = scene.title() ?: error("no room title")
        val outside = Offset(WIDTH_DP / 2f, HEIGHT_DP - 60f) * SCALE
        val frames = mutableListOf<PanelFrame>()
        var lastMs = -1
        saveVideo("room-switch/$name", scene, PANEL_TAKE_MS, slowdown = slowdown, startNanos = 1_000_000_000L) { ms ->
            if (ms == lastMs) return@saveVideo
            fun at(mark: Int) = lastMs < mark && ms >= mark
            if (at(PANEL_AT_MS) || at(REOPEN_AT_MS)) scene.tap(title, ms)
            if (at(CLOSE_AT_MS)) scene.tap(outside, ms)
            if (at(PANEL_PICK_AT_MS)) {
                val row = scene.boundsOf { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == PICKED } == true }
                scene.tap(row?.center ?: error("no $PICKED row in the room panel"), ms)
            }
            val nodes = scene.semanticsOwners.flatMap { it.rootSemanticsNode.withDescendants() }
            val panel = nodes.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "room_panel" }
            val shown = nodes.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "room_title" }
            frames += PanelFrame(ms, shown?.config?.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }, panel?.boundsInRoot?.width?.div(SCALE))
            lastMs = ms
        }
        frames
    }

    private fun panelStall(): List<PanelFrame> = scene().use { scene ->
        scene.settle(waitMs = 1500).close()
        val title = scene.title() ?: error("no room title")
        val outside = Offset(WIDTH_DP / 2f, HEIGHT_DP - 60f) * SCALE
        val frames = mutableListOf<PanelFrame>()
        var ms = 0
        var lastMs = -1
        while (ms < PANEL_TAKE_MS) {
            onUiThread {
                fun at(mark: Int) = lastMs < mark && ms >= mark
                if (at(PANEL_AT_MS) || at(REOPEN_AT_MS)) scene.tap(title, ms)
                if (at(CLOSE_AT_MS)) scene.tap(outside, ms)
                val picked = at(PANEL_PICK_AT_MS)
                if (picked) {
                    val row = scene.boundsOf { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == PICKED } == true }
                    scene.tap(row?.center ?: error("no $PICKED row in the room panel"), ms)
                }
                Snapshot.sendApplyNotifications()
                scene.render(PANEL_START_NANOS + ms * NANOS_PER_MS).close()
                val nodes = scene.semanticsOwners.flatMap { it.rootSemanticsNode.withDescendants() }
                val panel = nodes.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "room_panel" }
                val shown = nodes.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "room_title" }
                frames += PanelFrame(ms, shown?.config?.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }, panel?.boundsInRoot?.width?.div(SCALE))
                lastMs = ms
                ms += if (picked) STALL_FRAME_MS else STALL_STEADY_MS
            }
        }
        frames
    }

    private fun panelLine(name: String, frames: List<PanelFrame>): String {
        val full = frames.mapNotNull { it.panelWidth }.maxOrNull() ?: error("no panel in $name")
        fun scaleAt(frame: PanelFrame?) = frame?.panelWidth?.let { "%.2f".format(Locale.ROOT, it / full) } ?: "gone"
        val closed = frames.filter { it.ms >= CLOSE_AT_MS && it.ms < REOPEN_AT_MS }
        val picked = frames.filter { it.ms >= PANEL_PICK_AT_MS }
        val crossing = picked.firstOrNull { it.title == PICKED }
        val closeGone = closed.firstOrNull { it.panelWidth == null }?.ms?.minus(CLOSE_AT_MS)
        val pickGone = picked.firstOrNull { it.panelWidth == null }?.ms?.minus(PANEL_PICK_AT_MS)
        val crossingMs = crossing?.ms?.minus(PANEL_PICK_AT_MS)
        check(pickGone != null && crossingMs != null && pickGone <= crossingMs) {
            "the panel of $name is gone at $pickGone ms, after the crossing at $crossingMs ms"
        }
        return "$name close_gone=${closeGone}ms crossing=${crossingMs}ms scale_at_crossing=${scaleAt(crossing)} pick_gone=${pickGone}ms"
    }

    @Test
    fun panelOverTheCrossing() {
        val dir = File(System.getProperty("render.dir"), "room-switch").apply { mkdirs() }
        val frames = panelTake("panel", 1)
        panelTake("panel-slow", 3)
        File(dir, "panel-summary.txt").writeText(panelLine("panel", frames) + "\n" + panelLine("panel-stall", panelStall()) + "\n")
    }

    @Test
    fun switch() {
        val frames = record("now", 1)
        record("now-slow", 3)
        val starts = Wheels.map { it.first } + DURATION_MS
        summary(starts.zipWithNext().mapIndexed { index, (from, to) -> "now-$index" to move(frames, from, to) })
    }
}
