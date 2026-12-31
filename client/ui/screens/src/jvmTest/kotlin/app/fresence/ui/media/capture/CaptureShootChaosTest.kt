package app.fresence.ui.media.capture

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.media.MAX_POSTS
import app.fresence.ui.model.RoomChoice
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.FakeClipSession
import app.fresence.uikit.Chaos
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.LocalNow
import app.fresence.uikit.captureWindowLayers
import app.fresence.uikit.hardCutProblem
import app.fresence.uikit.jumpProblem
import app.fresence.uikit.notDrawnProblem
import app.fresence.uikit.patchAt
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private const val SEED = 20261231
private const val SWEEP_PARTS = 4
private const val ACTIONS = 200
private const val FRAME_MS = 16L
private const val SETTLE_FRAMES = 6
private const val REST_FRAMES = 200
private const val SHORTEST_GAP = 3
private const val LONGEST_GAP = 9
private const val SHORTEST_HOLD = 8
private const val LONGEST_HOLD = 30
private const val SOON_FRAMES = 40
private const val LATE_FRAMES = 160
private const val LATE_ONE_IN = 12
private const val GATE_ONE_IN = 4
private const val FAIL_ONE_IN = 6
private const val LARGEST_PART_OF_TRAVEL = 0.35f
private const val MIN_PLAYED = 3
private const val LOG = 12
private const val PICTURE_TAG = "shoot-picture-"
private val Screen = DpSize(360.dp, 760.dp)
private val sentFelt = Haptic.SENT.token.compose

private val Kinds = listOf("tap", "hold", "undo", "look", "camera", "choose", "trash", "right", "room", "zoom", "close", "mode", "server")

private val OnTheCamera =
    listOf("tap", "tap", "tap", "tap", "hold", "hold", "undo", "undo", "look", "look", "right", "zoom", "close", "mode", "server", "server")
private val OnThePage = listOf("choose", "choose", "choose", "trash", "trash", "trash", "room", "room", "right", "camera", "server", "server", "close")

private const val SETTLED = 45
private const val CARD_MARGIN = 3f
private const val SAME = 0.02f
private const val LEAK = 0.1f
private const val SATURATED = 0.2f
private const val CELL = "the cell "
private val Preview = Color.Magenta

// Green is each picture's strongest channel and the preview's weakest, so any blend of pictures keeps it and a leak of the preview does not.
private val Pictures = listOf(Color.Cyan, Color.Yellow, Color(0xFF80FF80))
private val InFrame = listOf(Offset(0.3f, 0.3f), Offset(0.7f, 0.3f), Offset(0.3f, 0.7f), Offset(0.7f, 0.7f), Offset(0.3f, 0.5f), Offset(0.7f, 0.5f))

// Clear of the trouble circle in the middle and of the count in the top right, and inside the tile as small as a new shot starts:
// nearer the edge, its growing corner crosses the point and reads as a cut.
private val InTile = listOf(Offset(0.25f, 0.25f), Offset(0.25f, 0.75f), Offset(0.75f, 0.75f))

// Between the trouble circle and the upload ring, which bends over the corner at 0.12.
private val InCell = listOf(Offset(0.2f, 0.2f))

private fun isPicture(c: Color): Boolean {
    val strongest = maxOf(c.red, c.green, c.blue)
    return c.green >= maxOf(c.red, c.blue) - LEAK && strongest - minOf(c.red, c.green, c.blue) >= SATURATED * strongest
}

private fun isPreview(c: Color) = c.red >= 0.5f && c.blue >= 0.5f && c.green <= LEAK

private class Track(val from: Int, var last: Rect) {
    val steps = mutableListOf<Float?>()
}

private data class ShootSeen(val card: Rect?, val frame: Rect?, val looking: Boolean, val cells: Set<String>, val selected: String?)

/**
 * One seed by default. The sweep is opt-in: `tools/build/gradle :screens:jvmTest --tests '*CaptureShootChaosTest' -Dtwitchy.seeds=20`
 * plays 20 seeds in one run, and `-Dtwitchy.seed=<n>` replays the one a failure names.
 */
@OptIn(ExperimentalTestApi::class)
class CaptureShootChaosTest : MainClockTest() {
    @Test
    fun fastShootingLosesNothingAndShowsEveryShotAsItself() = play(part = 0)

    @Test
    fun secondQuarterOfTheSweep() = play(part = 1)

    @Test
    fun thirdQuarterOfTheSweep() = play(part = 2)

    @Test
    fun lastQuarterOfTheSweep() = play(part = 3)

    // A sweep in one method outlives the five minutes a test is given.
    private fun play(part: Int) {
        val touches = twitchyTouches(ACTIONS)
        val all = SEED until SEED + (System.getProperty("twitchy.seeds")?.toInt() ?: 1)
        val seeds = all.filter { (it - SEED) % SWEEP_PARTS == part }
        val failures = seeds.mapNotNull { seed ->
            runCatching { runOnMainClock(testTimeout = twitchyTimeout(touches)) { with(ShootRun(seed)) { play(touches) } } }
                .exceptionOrNull()?.let { seed to it }
        }
        failures.firstOrNull()?.let { (_, first) ->
            val each = failures.joinToString("\n") { (seed, failure) -> "SEEDFAIL $seed ${failure.message?.substringAfter("]:")?.take(160)}" }
            throw AssertionError("failed seeds ${failures.map { it.first }}\n$each\nthe first: ${first.message}", first)
        }
    }
}

@OptIn(ExperimentalTestApi::class)
private class ShootRun(private val seed: Int) {
    private val geometry = CaptureGeometry(Screen)
    private val clock = DemoClock()
    private val sample = SampleAgent(clock)
    private var frameCount = 0
    private val parked = LinkedHashMap<UploadId, Int>()
    private val retries = mutableListOf<CompletableDeferred<Unit>>()
    private val retried = mutableSetOf<UploadId>()
    private val resending = mutableSetOf<UploadId>()
    private var postFails = false
    private val gates = mutableListOf<CompletableDeferred<Boolean>>()
    private val felt = mutableListOf<HapticFeedbackType>()
    private lateinit var control: CaptureControl
    private lateinit var session: FakeClipSession
    private lateinit var shots: CaptureShots
    private lateinit var chaos: Chaos
    private var hosted by mutableStateOf<CaptureControl?>(null)
    private var gating = true

    private val keys = mutableSetOf<ShotKey>()
    private val covers = mutableMapOf<ShotKey, ImageBitmap?>()
    private val keyOfUpload = mutableMapOf<UploadId, ShotKey>()
    private val removed = mutableSetOf<Any>()
    private var last: ShootSeen? = null
    private val history = mutableMapOf<ShotKey, MutableList<String>>()
    private var doing = ""
    private var choosing = false
    private val gone = mutableSetOf<String>()

    private val agent = object : Agent by sample {
        override suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId {
            if (postFails) throw ClientError.Failed("offline")
            val id = sample.postHeld(file, kind, rooms, ttl, notify)
            parked[id] = frameCount + if (chaos.random.nextInt(LATE_ONE_IN) == 0) LATE_FRAMES else chaos.random.nextInt(1, SOON_FRAMES)
            return id
        }

        override suspend fun retryUpload(id: UploadId) {
            retried += id
            // The real agent answers once the upload is queued again in its model.
            resending += id
            CompletableDeferred<Unit>().also { retries += it }.await()
            sample.retryUpload(id)
            resending -= id
        }
    }

    private val rooms: List<RoomChoice> by lazy {
        sample.model.value.rooms.filter { !it.joining && !it.updateNeeded }.mapIndexed { index, room -> RoomChoice(room.id, "Room $index", true) }
    }

    private val outside = CaptureActions(
        toggleRoom = { item, room ->
            if (item is StripItem.Post) {
                val next = if (room in item.rooms) item.rooms - room else item.rooms + room
                if (next.isNotEmpty()) runBlocking { sample.setMediaRooms(item.ref.id, next) }
            }
        },
        delete = { if (it is StripItem.Post) runBlocking { sample.deleteMedia(it.ref.id) } },
    )

    private var liveFor = 0
    private var cameraFor = 0
    private var pageFor = 0
    private var openFor = 0
    private var itemsFor = 0
    private var patches = mapOf<String, List<Color>>()
    private var cardLook: List<Color>? = null
    private val pictured = mutableSetOf<String>()
    private val tracks = mutableMapOf<String, Track>()
    private val doings = mutableMapOf<Int, String>()

    @Composable
    private fun TestPicture(whole: WholeShot?, item: StripItem, modifier: Modifier = Modifier) {
        val colour = Pictures[item.id.hashCode().mod(Pictures.size)]
        Box(modifier.testTag("$PICTURE_TAG${item.id}").background(colour)) {
            val picture = item.cover ?: return@Box
            val size = Size(picture.width.toFloat(), picture.height.toFloat())
            WholePicture(whole, size, Modifier.fillMaxSize()) { placed, scale -> Image(picture, null, placed, contentScale = scale) }
        }
    }

    private fun ComposeUiTest.host() {
        session = FakeClipSession { mainClock.currentTime.milliseconds }
        session.maxZoom = 4f
        session.viewfinder = { Box(it.background(Preview)) }
        session.onShoot = { gate() }
        session.onFinish = { check(gate()) { "the clip was not finished" } }
        shots = closing(CaptureShots(agent, clock))
        val haptics = Haptics(
            null,
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    felt += hapticFeedbackType
                }
            },
        )
        mainClock.autoAdvance = false
        setContent {
            val scope = rememberCoroutineScope()
            LaunchedEffect(Unit) {
                control = CaptureControl(CaptureState(Sample.friends, CaptureStage.Rest), shots, haptics, scope, deleteFile = {})
                hosted = control
            }
            MaterialTheme {
                CompositionLocalProvider(LocalNow provides remember { mutableStateOf(DEMO_START) }) {
                    Box(Modifier.size(Screen)) {
                        hosted?.let { control ->
                            LaunchedEffect(control) { control.watch() }
                            val ui by shots.uiState.collectAsState()
                            CaptureCamera(
                                control,
                                session,
                                ui,
                                geometry,
                                listOf(1f, 2f),
                                rooms,
                                "Friends",
                                outside,
                                picture = { item, modifier -> TestPicture(this, item, modifier) },
                            )
                        }
                    }
                }
            }
        }
        repeat(SETTLE_FRAMES) { mainClock.advanceTimeBy(FRAME_MS) }
    }

    private suspend fun gate(): Boolean {
        if (!gating || chaos.random.nextInt(GATE_ONE_IN) != 0) return true
        return CompletableDeferred<Boolean>().also { gates += it }.await()
    }

    private fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }

    private val SemanticsNode.tag get() = config.getOrNull(SemanticsProperties.TestTag)

    private val SemanticsNode.described get() = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

    private fun SemanticsNode.shows(text: String) = config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.startsWith(text) }

    private fun ComposeUiTest.nodes() = onRoot(useUnmergedTree = true).fetchSemanticsNode().all()

    private fun ComposeUiTest.frame() {
        clock.advance(FRAME_MS.milliseconds)
        frameCount++
        mainClock.advanceTimeByFrame()
        waitForIdle()
        read()
        parked.filterValues { it <= frameCount }.keys.toList().forEach(::release)
    }

    private fun release(id: UploadId) {
        parked.remove(id) ?: return
        if (gating && chaos.random.nextInt(FAIL_ONE_IN) == 0) sample.uploadRefusal = ClientError.Failed("refused")
        runBlocking { sample.releaseUpload(id) }
        sample.uploadRefusal = null
    }

    private fun ComposeUiTest.frames(count: Int) = repeat(count) { frame() }

    private fun ComposeUiTest.read() {
        val what = chaos.what()
        val ui = shots.ui
        checkItems(ui, what)
        val nodes = nodes()
        val cells = nodes.mapNotNull { node -> node.tag?.takeIf { it.startsWith(CAPTURE_CELL_TAG) }?.let { it.removePrefix(CAPTURE_CELL_TAG) to node } }
        cells.forEach { (id, node) ->
            val drawn = node.all().mapNotNull { child -> child.tag?.takeIf { it.startsWith(PICTURE_TAG) }?.removePrefix(PICTURE_TAG) }
            assertTrue(drawn.all { it == id }, "$what: the slot of $id shows the pictures of $drawn")
        }
        val now = ShootSeen(
            nodes.firstOrNull { it.tag == CAPTURE_CARD_TAG }?.boundsInRoot,
            nodes.firstOrNull { it.tag == CAPTURE_FRAME_TAG }?.boundsInRoot,
            control.state.stage == CaptureStage.Looking,
            cells.mapTo(mutableSetOf()) { it.first },
            cells.firstOrNull { (_, node) -> node.all().any { it.config.getOrNull(SemanticsProperties.Selected) == true } }?.first,
        )
        doings[frameCount] = doing
        follow("the card", now.card)
        follow("the frame", now.frame)
        (tracks.keys.filter { it.startsWith(CELL) } - cells.mapTo(mutableSetOf()) { CELL + it.first }).forEach(::arrive)
        if (now.looking) cells.forEach { (id, node) -> follow(CELL + id, node.boundsInRoot) }
        checkPixels(now, cells.map { it.first to it.second.boundsInRoot }, what)
        val before = last
        last = now
        if (before == null) return
        checkStep("the card", before.card, now.card, what)
        checkStep("the frame", before.frame, now.frame, what)
        if (!before.looking || !now.looking) {
            gone.clear()
            return
        }
        val back = now.cells.filter { it in gone }
        assertTrue(back.isEmpty(), "$what: the slot of $back blinks on the page")
        gone += before.cells - now.cells
        val staying = ui.items.any { "${it.id}" == before.selected }
        if (!choosing && before.selected != null && staying) {
            assertEquals(before.selected, now.selected, "$what: the chosen picture switched by itself")
        }
    }

    private fun follow(name: String, rect: Rect?) {
        if (rect == null) return arrive(name)
        val track = tracks.getOrPut(name) { Track(frameCount, rect) }
        val from = track.last
        if (track.last !== rect) {
            track.steps += maxOf(abs(rect.left - from.left), abs(rect.top - from.top), abs(rect.right - from.right), abs(rect.bottom - from.bottom))
        }
        track.last = rect
    }

    // A path is judged whole: a step is a jump only against the steps around it.
    private fun arrive(name: String) {
        val track = tracks.remove(name) ?: return
        jumpProblem(name, track.steps)?.let { problem ->
            val at = track.steps.indices.filter { jumpProblem(name, track.steps.take(it + 2)) != null }.firstOrNull() ?: 0
            fail("seed $seed, path from frame ${track.from}, ${doings[track.from + at + 1]}: $problem")
        }
    }

    private fun ComposeUiTest.checkPixels(now: ShootSeen, cells: List<Pair<String, Rect>>, what: String) {
        val state = control.state
        val camera = state.open && !now.looking
        cameraFor = if (camera) cameraFor + 1 else 0
        liveFor = if (camera && state.blocked == null) liveFor + 1 else 0
        pageFor = if (now.looking) pageFor + 1 else 0
        openFor = if (state.open) openFor + 1 else 0
        itemsFor = if (shots.ui.items.isNotEmpty()) itemsFor + 1 else 0
        val image = captureWindowLayers()
        val seen = mutableMapOf<String, List<Color>>()
        val where = "seed $seed, frame $frameCount, $what"
        fun look(name: String, region: Rect, at: List<Offset>, drawn: (Color) -> Boolean, cuts: Boolean = true) {
            val patch = image.patchAt(region, at)
            notDrawnProblem(name, patch, drawn)?.let { fail("$where: $it") }
            patches[name]?.takeIf { cuts }?.let { before -> hardCutProblem(name, before, patch)?.let { fail("$where: $it") } }
            seen[name] = patch
        }
        val frame = now.frame
        if (frame != null && liveFor > SETTLED) look("the live frame", frame, InFrame, ::isPreview)
        if (frame != null && pageFor > SETTLED && itemsFor > SETTLED) look("the frame of the page", frame, InFrame, ::isPicture)
        if (cameraFor > SETTLED && itemsFor > SETTLED) look("the sent tile", geometry.sent.px(), InTile, ::isPicture)
        val card = now.card
        if (card != null && openFor > SETTLED) {
            val edges = listOf(card.left + CARD_MARGIN, card.right - CARD_MARGIN).map { x -> image[x.toInt(), card.center.y.toInt()] }
            val look = cardLook ?: edges.also { cardLook = it }
            hardCutProblem("the card", look, edges, SAME)?.let { fail("$where: $it") }
        }
        if (pageFor > SETTLED) {
            // A clip plays its own frames over its cell, and this test has no file to decode.
            val standing = shots.ui.items.filter { it.kind == MediaKind.KIND_PHOTO }.mapTo(mutableSetOf()) { "${it.id}" }
            // A post crossing on its way to another slot covers its neighbour, mark and all.
            val clear = cells.filter { (id, region) -> cells.none { it.first != id && it.second.overlaps(region) } }
            clear.filter { it.first in standing }.forEach { (id, region) ->
                val patch = image.patchAt(region, InCell)
                if (patch.all(::isPicture)) pictured += id
                if (id in pictured) notDrawnProblem("the cell of $id", patch, ::isPicture)?.let { fail("$where: $it") }
            }
        } else {
            pictured.clear()
        }
        patches = seen
    }

    private fun DpRect.px() = Rect(left.value, top.value, right.value, bottom.value)

    private fun checkStep(name: String, before: Rect?, now: Rect?, what: String) {
        if (before == null || now == null) return
        val limit = Screen.height.value * LARGEST_PART_OF_TRAVEL / 2
        val step = maxOf(abs(now.left - before.left), abs(now.top - before.top), abs(now.right - before.right), abs(now.bottom - before.bottom))
        assertTrue(step <= limit, "$what: $name jumps from $before to $now")
    }

    private fun checkItems(ui: CaptureShotsUi, what: String) {
        val model = sample.model.value
        ui.shots.forEach { shot ->
            keys += shot.key
            shot.upload?.let { keyOfUpload[it] = shot.key }
        }
        val keyOfMedia: Map<MediaId, ShotKey> = keyOfUpload.mapNotNull { (upload, key) -> model.media.postIds[upload]?.let { it to key } }.toMap()
        ui.items.forEach { item ->
            val key = when (item) {
                is StripItem.Shot -> item.shot.key
                is StripItem.Post -> item.shot?.key
            }
            if (item is StripItem.Post) {
                assertEquals(keyOfMedia[item.ref.id], key, "$what: the post of a shot came back as another picture")
            }
            if (key != null) assertTrue(covers.getOrPut(key) { item.cover } === item.cover, "$what: $key changed its picture")
        }
        keys.forEach { key ->
            val item = ui.items.firstOrNull { it.id == key }
            val now = when (item) {
                null -> "gone"
                is StripItem.Shot -> "${item.shot.phase} ${item.shot.upload?.value} visit=${item.shot.ofThisVisit}"
                is StripItem.Post -> "post"
            }
            val seen = history.getOrPut(key) { mutableListOf() }
            if (seen.lastOrNull()?.substringBefore(" @") != now) seen += "$now @$frameCount $doing"
        }
        assertEquals(ui.items.size, ui.items.map { it.id }.toSet().size, "$what: two slots of one shot")
        val media = ui.items.mapNotNull { it.media }
        assertEquals(media.size, media.toSet().size, "$what: one post in two slots")
        val standing = ui.items.count { it !is StripItem.Shot || it.shot.phase !is ShotPhase.Failed || it.shot.upload in resending }
        val live = model.media.items.values.flatMapTo(mutableSetOf()) { items -> items.map { it.ref.id } }
        val slotted = ui.shots.mapNotNullTo(mutableSetOf()) { it.upload }
        val unslotted = model.media.uploads.count {
            (it.status !is UploadStatus.Failed || it.id in resending) && model.media.postIds[it.id] !in live && it.id !in slotted
        }
        assertEquals(standing + unslotted, ui.count, "$what: the count disagrees with the slots")
        assertTrue(ui.count <= MAX_POSTS, "$what: ${ui.count} posts of $MAX_POSTS")
    }

    private fun DpRect.middle() = Offset((left.value + right.value) / 2, (top.value + bottom.value) / 2)

    private fun ComposeUiTest.tap(at: Offset) {
        // No time passes in the gesture itself: a click() would run frames nobody looks at.
        onRoot().performTouchInput {
            down(at)
            up()
        }
        waitForIdle()
    }

    private fun ComposeUiTest.tapNode(found: (SemanticsNode) -> Boolean): Boolean {
        val node = nodes().filter(found).filter { !it.boundsInRoot.isEmpty }.randomOrNull(chaos.random) ?: return false
        tap(node.boundsInRoot.center)
        return true
    }

    /** A tap by the person: what it takes out of the strip is theirs to take, anything else that goes is lost. */
    private fun ComposeUiTest.byHand(act: () -> Boolean): Boolean {
        val before = shots.ui.items.map { it.id }.toSet()
        val done = act()
        removed.addAll(before - shots.ui.items.map { it.id }.toSet())
        return done
    }

    private fun ComposeUiTest.act(kind: String): Boolean {
        val stage = control.state.stage
        val random = chaos.random
        return when (kind) {
            "tap" -> stage.let { it == CaptureStage.Rest || it == CaptureStage.HandsFree } && shoot()
            "hold" -> stage == CaptureStage.Rest && control.state.blocked == null && hold()
            "undo" -> stage == CaptureStage.Rest && shots.ui.undoable != null && byHand { tap(geometry.undo.middle()).let { true } }
            "look" -> stage == CaptureStage.Rest && tapNode { "Your posts" in it.described }.also { choosing = true }
            "camera" -> stage == CaptureStage.Looking && tapNode { it.tag == CAPTURE_SHUTTER_TAG }
            "choose" -> stage == CaptureStage.Looking && tapNode { it.tag?.startsWith(CAPTURE_CELL_TAG) == true }.also { choosing = true }
            "trash" -> stage == CaptureStage.Looking && trash()
            "right" -> control.state.open && byHand { tapNode { it.tag == CAPTURE_RIGHT_TAG } }
            "room" -> stage == CaptureStage.Looking && tapNode { it.shows("Room ") }
            "zoom" -> control.state.open && zoom()
            "close" -> closeOrOpen()
            "mode" -> stage == CaptureStage.Rest && mode()
            else -> {
                if (gates.isNotEmpty()) gates.removeAt(random.nextInt(gates.size)).complete(random.nextInt(FAIL_ONE_IN) != 0)
                parked.keys.toList().randomOrNull(random)?.let(::release)
                retries.removeFirstOrNull()?.complete(Unit)
                postFails = random.nextInt(FAIL_ONE_IN) == 0
                true
            }
        }
    }

    private fun ComposeUiTest.shoot(): Boolean {
        val photo = control.state.stage == CaptureStage.Rest && control.state.mode == CaptureMode.PHOTO && control.state.blocked == null
        session.shown = picture()
        val taken = session.photographed
        val failed = felt.size
        tap(geometry.shutter.middle())
        frames(2)
        if (photo) {
            assertEquals(1, session.photographed - taken, "${chaos.what()}: a tap on the shutter gives one photo, felt ${felt.drop(failed)}")
        }
        return true
    }

    private fun ComposeUiTest.hold(): Boolean {
        session.shown = picture()
        val at = geometry.shutter.middle()
        onRoot().performTouchInput { down(at) }
        frames(chaos.random.nextInt(SHORTEST_HOLD, LONGEST_HOLD))
        onRoot().performTouchInput { up() }
        waitForIdle()
        return true
    }

    private fun picture(): ImageBitmap = when (chaos.random.nextInt(3)) {
        0 -> ImageBitmap(90, 160)
        1 -> ImageBitmap(100, 100)
        else -> ImageBitmap(160, 90)
    }

    private fun ComposeUiTest.trash(): Boolean {
        choosing = true
        val trash = { node: SemanticsNode -> node.tag == CAPTURE_LEFT_TAG }
        val selected = last?.selected ?: shots.ui.items.firstOrNull()?.let { "${it.id}" }
        val before = shots.ui.items.map { it.id }.toSet()
        byHand { tapNode(trash) }
        if (chaos.random.nextInt(3) == 0) return true
        frames(chaos.random.nextInt(SHORTEST_GAP, LONGEST_GAP))
        byHand { tapNode(trash) }
        val went = (before - shots.ui.items.map { it.id }.toSet()).map { "$it" }
        assertTrue(went.all { it == selected }, "${chaos.what()}: the trash of $selected removed $went")
        return true
    }

    private fun zoom(): Boolean {
        val actions = control.actions(outside)
        actions.zoomBy(if (chaos.random.nextBoolean()) 1.6f else 0.6f)
        actions.zoomed()
        return true
    }

    private fun closeOrOpen(): Boolean = when (control.state.stage) {
        CaptureStage.Closed -> {
            control.openFor(control.state.mode)
            true
        }
        CaptureStage.Rest, CaptureStage.Looking, CaptureStage.HandsFree -> {
            control.back()
            true
        }
        else -> false
    }

    private fun mode(): Boolean {
        control.actions(outside).mode(CaptureMode.entries.first { it != control.state.mode })
        return true
    }

    fun ComposeUiTest.play(touches: Int) {
        chaos = Chaos(this, seed, Kinds, LOG)
        host()
        frames(SETTLE_FRAMES)
        val initial = shots.ui.items.map { it.id }.toSet()
        repeat(touches) { touch ->
            val kind = pick()
            chaos.note("$touch: $kind from ${control.state.stage}")
            doing = "$touch:$kind:${control.state.stage}"
            choosing = false
            if (act(kind)) chaos.played(kind)
            frame()
            choosing = false
            frames(chaos.random.nextInt(SHORTEST_GAP, LONGEST_GAP))
        }
        rest()
        tracks.keys.toList().forEach(::arrive)
        checkRest(initial)
        if (chaos.fixed && seed == SEED) {
            Kinds.forEach { assertTrue(chaos.count(it) >= MIN_PLAYED, "$it is played too rarely: ${Kinds.associateWith(chaos::count)}, $keys") }
        }
    }

    private fun pick(): String = when (control.state.stage) {
        CaptureStage.Closed -> listOf("close", "server")
        CaptureStage.Looking -> OnThePage
        CaptureStage.HandsFree -> listOf("tap", "tap", "close", "right", "zoom", "server")
        else -> OnTheCamera
    }.random(chaos.random)

    private fun ComposeUiTest.rest() {
        chaos.note("everything comes to rest")
        gating = false
        postFails = false
        if (control.state.stage == CaptureStage.HandsFree) control.back()
        if (control.state.stage == CaptureStage.Closed) control.openFor(CaptureMode.PHOTO)
        repeat(REST_FRAMES) {
            gates.toList().also { gates.clear() }.forEach { it.complete(true) }
            parked.keys.toList().forEach(::release)
            while (retries.isNotEmpty()) retries.removeFirst().complete(Unit)
            frame()
        }
    }

    private fun checkRest(initial: Set<Any>) {
        val what = chaos.what()
        val running = if (control.state.recording) 1 else 0
        assertEquals(session.started, session.detached + session.discarded + running, "$what: every recording ends once")
        assertEquals(felt.count { it == sentFelt }, session.detached + session.photographed, "$what: every order to send brings one shot")
        assertEquals(session.detached + session.photographed, keys.size, "$what: every shot reaches the strip")
        val busy = shots.ui.shots.filter {
            it.phase == ShotPhase.Finishing || it.phase is ShotPhase.Sending || it.phase == ShotPhase.Editing ||
                it.phase == ShotPhase.Waiting && it.upload !in retried
        }
        assertTrue(busy.isEmpty(), "$what: in flight at rest: $busy")
        val outbox = sample.model.value.media.uploads.mapNotNull { keyOfUpload[it.id] }.toSet()
        val slots = shots.ui.items.map { it.id }.toSet()
        val lost = (initial + keys) - slots - removed - outbox
        assertTrue(lost.isEmpty(), "LOST ${lost.map { it to history[it] }} // $what")
        val extra = slots - initial - keys
        assertTrue(extra.isEmpty(), "$what: a shot sent twice or shown as another one: $extra")
    }
}
