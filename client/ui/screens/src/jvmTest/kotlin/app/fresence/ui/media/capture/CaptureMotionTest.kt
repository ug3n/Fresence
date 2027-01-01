package app.fresence.ui.media.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.media.ClipDecoder
import app.fresence.media.strip.ClipStripDecoder
import app.fresence.media.strip.ClipStripReader
import app.fresence.model.ClientError
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.media.MAX_POSTS
import app.fresence.ui.model.RoomChoice
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.ClipTake
import app.fresence.ui.platform.StillShot
import app.fresence.ui.platform.VideoFile
import app.fresence.ui.room.clip.ClipEditor
import app.fresence.ui.room.clip.ClipMaxLength
import app.fresence.uikit.FrameTrace
import app.fresence.uikit.LocalNow
import app.fresence.uikit.captureToImage
import app.fresence.uikit.traceFrames
import fresence.local.v1.ViewfinderShape
import fresence.media.v1.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asFlow
import okio.ByteString.Companion.encodeUtf8
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val SETTLED_MS = 1500L
private const val FRAME_MS = 16L
private const val FRAMES = 60
private const val MID_FLIGHT = 6
private const val SHARPEST_TURN_DP = 10f
private val CLIP_LENGTH = 3600.milliseconds

private fun solid(color: Color) = ImageBitmap(8, 8).apply { Canvas(this).drawRect(0f, 0f, 8f, 8f, Paint().apply { this.color = color }) }

private object CyanFrames : ClipMaker {
    override suspend fun open(file: String): VideoFile? = null

    override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = times.map { solid(Color.Cyan) }.asFlow()

    override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T =
        error("test_encodes_nothing")
}

private object YellowClip : ClipDecoder, ClipStripDecoder {
    override val stripDecodesOn = EmptyCoroutineContext

    override fun openStrip(file: String) = object : ClipStripReader {
        override val length = CLIP_LENGTH

        override fun frameAt(at: Duration, cell: IntSize) = solid(Color.Cyan)

        override fun close() = Unit
    }

    override fun firstFrame(file: String) = solid(Color.Yellow)

    override suspend fun play(
        file: String,
        sound: Boolean,
        limit: Duration?,
        pausedAt: StateFlow<Duration?>,
        show: (ImageBitmap, Duration, Duration) -> Unit,
    ) {
        show(solid(Color.Yellow), Duration.ZERO, CLIP_LENGTH)
        awaitCancellation()
    }
}

@OptIn(ExperimentalTestApi::class)
class CaptureMotionTest : MainClockTest() {
    private val geometry = CaptureGeometry(DpSize(390.dp, 844.dp), 24.dp, zoom = 1f..2f, lenses = 2)
    private val opened = PageGeometry(geometry, rooms = 0)
    private val rest = CaptureState(RoomId("friends".encodeUtf8()), CaptureStage.Rest)
    private val armed = rest.copy(stage = CaptureStage.Holding(pull = DpOffset((-80).dp, 0.dp), discardArmed = true))
    private val tiles = listOf(CAPTURE_MODE_TAG, CAPTURE_LEFT_TAG, CAPTURE_RIGHT_TAG, CAPTURE_SHUTTER_TAG, CAPTURE_FRAME_TAG)
    private val twoRooms = List(2) { RoomChoice(RoomId("room$it".encodeUtf8()), "Room $it", ready = true) }
    private var state by mutableStateOf(rest)
    private var shots by mutableStateOf(CaptureShotsUi())
    private var thrownCount by mutableIntStateOf(0)
    private var snappedCount by mutableIntStateOf(0)
    private var page by mutableStateOf(CapturePage())
    private var viewfinder by mutableStateOf(ViewfinderShape.VIEWFINDER_SHAPE_UNSPECIFIED)
    private var meter by mutableStateOf(CaptureMeter())
    private var actions = CaptureActions()

    private fun shot(key: Long, phase: ShotPhase = ShotPhase.Posted(MediaId("m$key".encodeUtf8()))) =
        StripItem.Shot(CaptureShot(ShotKey(key), Kind.KIND_PHOTO, null, setOf(rest.room), DEMO_START, phase, retryable = phase is ShotPhase.Failed))

    private fun sent(vararg items: StripItem) = CaptureShotsUi(items.toList(), items.size)

    private fun ComposeUiTest.show(from: CaptureState = rest, sent: CaptureShotsUi = CaptureShotsUi()) {
        mainClock.autoAdvance = false
        state = from
        shots = sent
        setContent {
            MaterialTheme {
                val media = LocalCardAmbient providesWithMedia remember { CardAmbient(YellowClip) }
                CompositionLocalProvider(*media, LocalNow provides remember { mutableStateOf(DEMO_START) }) {
                    Box(Modifier.size(390.dp, 844.dp)) {
                        CaptureTiles(
                            state,
                            shots,
                            geometry,
                            meter,
                            listOf(1f, 2f),
                            "Friends",
                            actions,
                            picture = { item, modifier -> Box(modifier.background(if ((item.id as ShotKey).value % 2 == 1L) Color.Red else Color.Blue)) },
                            preview = { Box(it.background(Color.Green)) },
                            page = page,
                            viewfinder = viewfinder,
                            thrown = thrownCount,
                            snapped = snappedCount,
                        )
                    }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLED_MS)
    }

    private fun ComposeUiTest.trace(vararg tags: String, pixels: Boolean = false, change: () -> Unit) =
        traceFrames(FRAMES, tags = tags.toList(), pixels = pixels) { frame -> if (frame == 0) change() }

    private fun FrameTrace.px(box: DpRect) = Rect(box.left.value * density, box.top.value * density, box.right.value * density, box.bottom.value * density)

    private fun FrameTrace.assertAt(tag: String, box: DpRect, seen: Rect, moment: String) {
        val wanted = px(box)
        val off = maxOf(abs(seen.left - wanted.left), abs(seen.top - wanted.top), abs(seen.right - wanted.right), abs(seen.bottom - wanted.bottom))
        assertTrue(off <= 2f * density, "$tag $moment at $seen, not at $wanted")
    }

    private fun FrameTrace.assertLastAt(tag: String, box: DpRect) = assertAt(tag, box, bounds.getValue(tag).last { it != null }!!, "ended")

    private fun FrameTrace.assertStandsAt(tag: String, box: DpRect) =
        bounds.getValue(tag).drop(1).forEachIndexed { frame, seen -> assertAt(tag, box, seen!!, "stood on frame $frame") }

    @Test
    fun noTileMovesFromRestToHoldToHandsFree() = runOnMainClock {
        show()
        trace(*tiles.toTypedArray()) { state = rest.copy(stage = CaptureStage.Holding()) }.assertContinuous(bystanders = tiles)
        trace(*tiles.toTypedArray()) { state = rest.copy(stage = CaptureStage.HandsFree) }.assertContinuous(bystanders = tiles)
        trace(*tiles.toTypedArray()) { state = rest }.assertContinuous(bystanders = tiles)
    }

    @Test
    fun aShotPopsInItsTileAndGrowsOnThePage() = runOnMainClock {
        show()
        val sending = trace(CAPTURE_SHOT_TAG) { shots = sent(shot(1)) }
        sending.assertContinuous(CAPTURE_SHOT_TAG)
        val start = sending.bounds.getValue(CAPTURE_SHOT_TAG).firstNotNullOf { it }
        val tile = sending.px(geometry.sent)
        assertTrue(start.width < tile.width * 0.85f && tile.contains(start.center), "the shot starts at $start, not small in $tile")
        sending.assertLastAt(CAPTURE_SHOT_TAG, geometry.sent)
        val opening = trace(CAPTURE_SHOT_TAG) { state = rest.copy(stage = CaptureStage.Looking) }
        opening.assertContinuous(CAPTURE_SHOT_TAG)
        opening.assertLastAt(CAPTURE_SHOT_TAG, opened.frame)
        val closing = trace(CAPTURE_SHOT_TAG) { state = rest }
        closing.assertContinuous(CAPTURE_SHOT_TAG)
        closing.assertLastAt(CAPTURE_SHOT_TAG, geometry.sent)
    }

    @Test
    fun tenFastShotsStayInTheThumbnailAndEachDarkensTheViewfinder() = runOnMainClock {
        show()
        val apart = 8
        var taken = emptyList<StripItem>()
        val trace = traceFrames(11 * apart, tags = listOf(CAPTURE_SHOT_TAG), pixels = true) { frame ->
            if (frame > 0 && frame % apart == 0 && taken.size <= 10) {
                val count = taken.size
                if (count > 1) {
                    val sent = with(density) {
                        Rect(geometry.sent.left.toPx(), geometry.sent.top.toPx(), geometry.sent.right.toPx(), geometry.sent.bottom.toPx())
                    }
                    val counted = onAllNodesWithText("$count", useUnmergedTree = true).fetchSemanticsNodes()
                    assertTrue(counted.any { sent.contains(it.boundsInRoot.center) }, "no count after shot $count")
                }
                val seen = onRoot().captureToImage().toPixelMap()
                val at = (geometry.sent.left + geometry.sent.right) / 2 to (geometry.sent.top + geometry.sent.bottom) / 2
                val (x, y) = with(density) { at.first.roundToPx() to at.second.roundToPx() }
                assertEquals(if (count % 2 == 1) Color.Red else Color.Blue, seen[x, y], "no picture after shot $count")
            }
            if (frame % apart == 0 && frame / apart < 10) {
                taken = listOf<StripItem>(shot(frame / apart + 1L)) + taken
                shots = sent(*taken.toTypedArray())
            }
        }
        val tile = trace.px(geometry.sent).inflate(1f)
        trace.bounds.getValue(CAPTURE_SHOT_TAG).forEachIndexed { frame, box ->
            if (box != null) {
                assertTrue(box.left >= tile.left && box.top >= tile.top && box.right <= tile.right && box.bottom <= tile.bottom, "frame $frame: $box")
            }
        }
        val centre = trace.px(geometry.frame).center
        val lit = trace.images.map { it[centre.x.toInt(), centre.y.toInt()].green }
        assertEquals(10, lit.zipWithNext().count { (before, after) -> before > 0.9f && after <= 0.9f }, "$lit")
        assertEquals(1f, lit.last(), 0.02f, "the viewfinder stayed dark")
    }

    @Test
    fun aDiscardedClipShrinksIntoTheLeftTileAndASentOneDoesNot() = runOnMainClock {
        show(from = armed)
        val thrown = trace(CAPTURE_THROWN_TAG, pixels = true) {
            state = rest
            thrownCount++
        }
        thrown.assertContinuous(CAPTURE_THROWN_TAG)
        val seen = thrown.bounds.getValue(CAPTURE_THROWN_TAG).filterNotNull()
        assertTrue(seen.last().width < thrown.px(geometry.left).width, "the clip ended at ${seen.last()}")
        val between = geometry.lensColumn.let { (it.left.value + 20) * thrown.density to (it.top.value + 6) * thrown.density }
        val green = thrown.framesWhere(between.first.toInt() to between.second.toInt()) { it.green > it.red + 0.2f && it.green > it.blue + 0.2f }
        assertTrue(green.isNotEmpty(), "the thrown clip had no picture")
        state = rest.copy(stage = CaptureStage.Holding())
        mainClock.advanceTimeBy(SETTLED_MS)
        val kept = trace(CAPTURE_THROWN_TAG) { state = rest }
        assertTrue(kept.bounds.getValue(CAPTURE_THROWN_TAG).all { it == null }, "a sent clip was thrown away")
    }

    @Test
    fun theShutterOpensStraightIntoVideoInsteadOfPassingThroughThePhotoLook() = runSkikoOnMainClock(Size(390f, 844f)) {
        val video = rest.copy(mode = CaptureMode.VIDEO)
        show(from = video.copy(stage = CaptureStage.Closed))
        val opening = trace(pixels = true) { state = video }
        val colors = lightColorScheme()
        val (from, to) = colors.primaryContainer to colors.errorContainer
        fun within(seen: Float, one: Float, other: Float) = seen >= minOf(one, other) - 0.02f && seen <= maxOf(one, other) + 0.02f
        val shutter = geometry.shutter
        val belowGlyph = (shutter.left + shutter.right).value / 2 * opening.density to
            ((shutter.top + shutter.bottom).value / 2 + 24f) * opening.density
        val astray = opening.framesWhere(belowGlyph.first.toInt() to belowGlyph.second.toInt()) {
            !(within(it.red, from.red, to.red) && within(it.green, from.green, to.green) && within(it.blue, from.blue, to.blue))
        }
        assertTrue(astray.isEmpty(), "the plate left the way from the room button to video in frames $astray")
    }

    @Test
    fun undoTurnsIntoRetryWithoutAPop() = runOnMainClock {
        show(sent = sent(shot(1, ShotPhase.Waiting)))
        val trace = trace(pixels = true) { shots = sent(shot(1, ShotPhase.Failed(ClientError.Offline))) }
        trace.assertNoPop("undo slot", trace.px(geometry.undo))
        trace.assertNoPop("sent shot", trace.px(geometry.sent))
    }

    private fun ComposeUiTest.refusedShotAtThePostLimit(): CaptureShotsUi {
        val clock = DemoClock()
        val sample = SampleAgent(clock)
        val shots = closing(CaptureShots(sample, clock))
        fun take(still: CompletableDeferred<StillShot?>, takenAt: Instant) = shots.add(PhotoShot(still) {}, Sample.friends, cover = null, takenAt = takenAt)
        sample.uploadRefusal = ClientError.Limit("posts", retryAfter = null)
        take(CompletableDeferred(StillShot("photo.jpg")), clock.now())
        mainClock.advanceTimeByFrame()
        repeat(MAX_POSTS - shots.ui.count) { take(CompletableDeferred(), clock.now() - 1.minutes) }
        mainClock.advanceTimeByFrame()
        return shots.ui.copy(items = shots.ui.items.filterIsInstance<StripItem.Shot>())
    }

    @Test
    fun aRefusedShotAtThePostLimitKeepsItsRetryAndATapDiscardsNothing() = runOnMainClock {
        val calls = mutableListOf<String>()
        actions = CaptureActions(undo = { calls += "undo" }, retry = { calls += "retry" }, share = { calls += "share" })
        show()
        shots = refusedShotAtThePostLimit()
        mainClock.advanceTimeBy(SETTLED_MS)

        onNodeWithText("Retry", useUnmergedTree = true).performClick()
        mainClock.advanceTimeBy(SETTLED_MS)
        state = rest.copy(stage = CaptureStage.Looking)
        page = CapturePage(chosen = shots.shots.first().key)
        mainClock.advanceTimeBy(SETTLED_MS)
        onNodeWithTag(CAPTURE_RIGHT_TAG).performClick()
        mainClock.advanceTimeBy(SETTLED_MS)

        assertEquals(emptyList(), calls)
    }

    private fun editing() = sent(shot(1, ShotPhase.Editing))
        .copy(editing = ClipEditing(ShotKey(1), VideoFile("sent.mp4", CLIP_LENGTH, 1080, 1920), CyanFrames))

    private fun FrameTrace.assertStripInsideTheTile() {
        val strip = px(geometry.strip)
        var drawn = 0
        images.forEachIndexed { frame, image ->
            val tile = bounds.getValue(CAPTURE_EDIT_TAG)[frame]?.inflate(1f)
            var outside = 0
            for (x in strip.left.toInt() until strip.right.toInt()) {
                for (y in strip.top.toInt() until strip.bottom.toInt()) {
                    val color = image[x, y]
                    if (color.green - color.red < 0.2f || color.blue - color.red < 0.2f) continue
                    drawn++
                    if (tile == null || !tile.contains(Offset(x.toFloat(), y.toFloat()))) outside++
                }
            }
            assertEquals(0, outside, "strip frames show outside the tile $tile at frame $frame")
        }
        assertTrue(drawn > 0, "the strip had no frames, the check would pass on its own")
    }

    @Test
    fun theEditorCrossfadesOverTheLivePictureAndItsStripStaysInTheWideningTile() = runOnMainClock {
        show(sent = sent(shot(1)))
        val opening = trace(CAPTURE_EDIT_TAG, pixels = true) { shots = editing() }
        opening.assertContinuous(CAPTURE_EDIT_TAG)
        opening.assertLastAt(CAPTURE_EDIT_TAG, geometry.strip)
        opening.assertStripInsideTheTile()
        val middle = opening.px(geometry.frame).center.let { it.x.toInt() to it.y.toInt() }
        val blank = opening.framesWhere(middle) { it.green < 0.9f || it.blue > 0.1f }
        assertTrue(blank.isEmpty(), "neither the live picture nor the clip at frames $blank")
        assertTrue(opening.images.last()[middle.first, middle.second].red > 0.9f, "the clip did not come")
        opening.assertNoPop("frame", opening.px(geometry.frame))
    }

    @Test
    fun theEditorClosesOnBackAndOnSendWithoutAPop() = runOnMainClock {
        show(sent = editing())
        listOf(ShotPhase.Waiting, ShotPhase.Finishing).forEach { phase ->
            shots = editing()
            mainClock.advanceTimeBy(SETTLED_MS)
            val closing = trace(CAPTURE_EDIT_TAG, pixels = true) { shots = sent(shot(1, phase)) }
            closing.assertContinuous(CAPTURE_EDIT_TAG)
            closing.assertStripInsideTheTile()
            closing.assertNoPop("frame into $phase", closing.px(geometry.frame))
            closing.assertNoPop("sent tile into $phase", closing.px(geometry.sent))
        }
    }

    @Test
    fun aShotTakenOverAnUploadingOneNeitherDoublesNorCutsItsUploadRing() = runOnMainClock {
        val older = shot(1, ShotPhase.Sending(0.7f))
        show(sent = sent(older))
        mainClock.advanceTimeBy(SETTLED_MS)
        val taking = trace(CAPTURE_SHOT_TAG, pixels = true) { shots = sent(shot(2, ShotPhase.Waiting), older) }
        val tile = taking.px(geometry.sent)
        val dash = (tile.center.x + 8 * taking.density).toInt()
        // Only the ring has any green here: the pictures are red and blue.
        val rows = taking.images.map { image -> (tile.top.toInt()..tile.center.y.toInt()).filter { image[dash, it].green > 0.2f } }
        val resting = rows.last()
        rows.forEachIndexed { frame, lit ->
            assertTrue(lit.isNotEmpty() && lit.all { row -> resting.any { abs(it - row) <= 1 } }, "frame $frame: dashes at $lit, not $resting")
        }
        val (x, y) = tile.center.x.toInt() to (tile.bottom - 4.5f * taking.density).toInt()
        val arrived = taking.images.zip(taking.bounds.getValue(CAPTURE_SHOT_TAG)).dropWhile { (_, box) -> box!!.width > tile.width * 0.8f }
        val opaque = arrived.filter { (_, box) -> box!!.width > tile.width * 0.83f }
        assertTrue(opaque.isNotEmpty() && opaque.all { (image, _) -> image[x, y].green < 0.1f }, "the covered ring still shows")
    }

    @Test
    fun aClipSentFromTheEditorGetsItsUploadRingWithoutAJump() = runOnMainClock {
        show(sent = editing())
        mainClock.advanceTimeBy(SETTLED_MS)
        val closing = trace(pixels = true) { shots = sent(shot(1, ShotPhase.Waiting)) }
        val tile = closing.px(geometry.sent)
        val (x, y) = tile.left.toInt() + (4.5f * closing.density).toInt() to tile.center.y.toInt()
        val ring = closing.images.map { it[x, y].red }
        assertTrue(ring.last() < 0.75f, "the waiting clip got no ring: $ring")
        val drop = ring.zipWithNext { before, after -> before - after }.max()
        assertTrue(drop < 0.15f, "the ring came in by $drop in one frame: $ring")
    }

    @Test
    fun theUploadRingClosesBeforeItGoes() = runOnMainClock {
        show(sent = sent(shot(1, ShotPhase.Sending(0.3f))))
        val posting = trace(pixels = true) { shots = sent(shot(1)) }
        val tile = posting.px(geometry.sent)
        val (x, y) = tile.left.toInt() + (4.5f * posting.density).toInt() to tile.center.y.toInt()
        val white = posting.images.map { it[x, y].blue }
        assertTrue(white.max() > 0.8f, "the ring left before it reached the last quarter: $white")
        assertEquals(0f, white.last(), 0.02f, "the ring stays on a posted shot")
    }

    @Test
    fun aShotKeepsTheShapeOfTheViewfinderFromTheShutterToItsTile() = runOnMainClock {
        viewfinder = ViewfinderShape.VIEWFINDER_SHAPE_CLOVER
        show()
        val sending = trace(CAPTURE_SHOT_TAG, pixels = true) { shots = sent(shot(1)) }
        sending.images.zip(sending.bounds.getValue(CAPTURE_SHOT_TAG)).forEachIndexed { frame, (image, box) ->
            if (box == null) return@forEachIndexed
            assertNotEquals(Color.Red, image[(box.left + box.width * 0.05f).toInt(), (box.top + box.height * 0.05f).toInt()], "a square corner in frame $frame")
            if (box.width < sending.px(geometry.sent).width * 0.85f) return@forEachIndexed
            assertEquals(Color.Red, image[(box.left + box.width * 0.3f).toInt(), (box.top + box.height * 0.3f).toInt()], "no picture in frame $frame")
        }
        sending.assertLastAt(CAPTURE_SHOT_TAG, geometry.sent)
    }

    @Test
    fun theViewfinderNeverShowsThroughPostsThatAreSwitchedFastOrDeleted() = runOnMainClock {
        val items = listOf<StripItem>(shot(1), shot(2), shot(3))
        show(sent = sent(*items.toTypedArray()))
        state = rest.copy(stage = CaptureStage.Looking)
        mainClock.advanceTimeBy(SETTLED_MS)
        val switches = listOf(1, 0, 2, 1, 2, 0)
        val trace = traceFrames(FRAMES, tags = emptyList(), pixels = true) { frame ->
            if (frame % 4 == 0 && frame / 4 in switches.indices) page = CapturePage(chosen = items[switches[frame / 4]].id)
            if (frame == 4 * switches.size + 4) shots = sent(items[1], items[2])
        }
        trace.assertNothingLive()
    }

    private fun FrameTrace.assertNothingLive() {
        val middle = px(opened.frame).center
        val green = images.map { it[middle.x.toInt(), middle.y.toInt()].green }
        assertTrue(green.max() < 0.02f, "the live picture shows through: $green")
    }

    @Test
    fun aDeletedPostStaysUnderTheOnesFadingInWhileTheStripChanges() = runOnMainClock {
        show(sent = sent(shot(1), shot(2), shot(3)))
        state = rest.copy(stage = CaptureStage.Looking)
        mainClock.advanceTimeBy(SETTLED_MS)
        val trace = traceFrames(FRAMES, tags = emptyList(), pixels = true) { frame ->
            if (frame < FRAMES / 2) shots = sent(shot(2), shot(3, ShotPhase.Sending(frame.toFloat() / FRAMES)))
            if (frame == 3) page = CapturePage(chosen = ShotKey(3))
        }
        trace.assertNothingLive()
    }

    @Test
    fun theChosenPostPlaysOnThePageAndOnlyThere() = runOnMainClock {
        val playing = mutableStateMapOf<Any, Boolean>()
        val player: ShotPlayer = { item, watched, _ ->
            SideEffect { playing[item.id] = watched }
            DisposableEffect(Unit) { onDispose { playing.remove(item.id) } }
        }
        page = CapturePage(player = player)
        show(sent = sent(shot(1), shot(2)))
        assertEquals(emptyMap(), playing.toMap(), "a small shot plays")
        state = rest.copy(stage = CaptureStage.Looking)
        mainClock.advanceTimeBy(SETTLED_MS)
        assertEquals(mapOf<Any, Boolean>(ShotKey(1) to true), playing.toMap())
        page = CapturePage(chosen = ShotKey(2), player = player)
        mainClock.advanceTimeBy(FRAME_MS * 3)
        assertEquals(mapOf<Any, Boolean>(ShotKey(1) to false, ShotKey(2) to true), playing.toMap(), "the one before is heard under the new one")
        mainClock.advanceTimeBy(SETTLED_MS)
        assertEquals(mapOf<Any, Boolean>(ShotKey(2) to true), playing.toMap())
        state = rest
        mainClock.advanceTimeBy(SETTLED_MS)
        assertEquals(emptyMap(), playing.toMap(), "a clip plays on behind the camera")
    }

    private fun clip(key: Long): StripItem.Shot {
        val posted = ShotPhase.Posted(MediaId("m$key".encodeUtf8()))
        return StripItem.Shot(CaptureShot(ShotKey(key), Kind.KIND_CLIP, null, setOf(rest.room), DEMO_START, posted, file = "clip-$key"))
    }

    private val posts = listOf<StripItem>(shot(1), shot(2), clip(3), shot(4), shot(5))

    private val cellTags = posts.map { "$CAPTURE_CELL_TAG${it.id}" }.toTypedArray()

    private fun ComposeUiTest.showPosts(chosen: StripItem, clips: Map<Any, ClipEditor> = emptyMap()) {
        page = CapturePage(chosen = chosen.id, clips = clips)
        show(sent = sent(*posts.toTypedArray()))
        state = rest.copy(stage = CaptureStage.Looking)
        mainClock.advanceTimeBy(SETTLED_MS)
    }

    @Test
    fun theChosenClipWidensToAFilmOfThreeCellsAndTheOthersMakeRoom() = runOnMainClock {
        val editor = ClipEditor(ClipTake("clip-3", ClipMaxLength))
        val clips = mapOf<Any, ClipEditor>(ShotKey(3) to editor)
        showPosts(posts[0], clips)
        val widening = trace(*cellTags) { page = CapturePage(chosen = ShotKey(3), clips = clips) }
        cellTags.forEach { widening.assertContinuous(it) }
        posts.indices.forEach { rank ->
            val box = if (rank == 2) opened.filmCell(rank) else opened.postCell(rank + opened.besideFilm(rank, 2))
            widening.assertLastAt(cellTags[rank], box)
        }
        editor.length = CLIP_LENGTH
        editor.position = CLIP_LENGTH / 2
        mainClock.advanceTimeBy(SETTLED_MS)
        val film = opened.filmCell(2)
        val shown = traceFrames(0, pixels = true)
        val pixels = shown.images.single()
        val box = shown.px(film)
        fun at(part: Float) = pixels[(box.left + box.width * part).toInt(), box.center.y.toInt()]
        assertEquals(1f, at(0.25f).green, 0.05f, "no frames on the played side")
        assertEquals(0.55f, at(0.75f).green, 0.05f, "the unplayed side is not shaded")
        assertEquals(Color.White, at(0.5f), "no playhead in the middle")
        val back = trace(*cellTags) { page = CapturePage(chosen = ShotKey(1), clips = clips) }
        cellTags.forEach { back.assertContinuous(it) }
        posts.indices.forEach { back.assertLastAt(cellTags[it], opened.postCell(it)) }
    }

    @Test
    fun aChosenPhotoMovesNoPost() = runOnMainClock {
        showPosts(posts[0])
        val choosing = trace(*cellTags) { page = CapturePage(chosen = ShotKey(4)) }
        posts.indices.forEach { rank ->
            assertEquals(1, choosing.bounds.getValue(cellTags[rank]).distinct().size, "post $rank moved")
            choosing.assertLastAt(cellTags[rank], opened.postCell(rank))
        }
    }

    @Test
    fun theFilmGoesWithItsDeletedClip() = runOnMainClock {
        showPosts(posts[2])
        val left = posts - posts[2]
        val kept = cellTags.toList() - cellTags[2]
        val deleting = trace(*cellTags) { shots = sent(*left.toTypedArray()) }
        kept.forEachIndexed { rank, tag ->
            deleting.assertContinuous(tag)
            deleting.assertLastAt(tag, opened.postCell(rank))
        }
        deleting.assertContinuous(cellTags[2])
        val lastSeen = deleting.bounds.getValue(cellTags[2]).last { it != null }!!
        val place = deleting.px(opened.postCell(1)).topLeft
        assertTrue((lastSeen.topLeft - place).getDistance() <= 2f * deleting.density, "the deleted clip faded at $lastSeen, not at $place")
    }

    @Test
    fun noGridCellGlidesFromAnOldSlotWhenTheRoomsChangeTheColumns() = runOnMainClock {
        val eight = List<StripItem>(8) { shot(it + 1L) }
        page = CapturePage(rooms = twoRooms, chosen = eight[0].id)
        show(sent = sent(*eight.toTypedArray()))
        state = rest.copy(stage = CaptureStage.Looking)
        mainClock.advanceTimeBy(SETTLED_MS)
        val tags = eight.map { "$CAPTURE_CELL_TAG${it.id}" }
        for (offered in listOf(twoRooms.take(1), twoRooms)) {
            val changing = trace(*tags.toTypedArray()) { page = page.copy(rooms = offered) }
            val laid = PageGeometry(geometry, rooms = offered.size)
            tags.forEachIndexed { rank, tag -> changing.assertStandsAt(tag, laid.postCell(rank)) }
        }
    }

    @Test
    fun aGridCellDoesNotJumpWhenASecondPostIsTrashedWhileItWraps() = runOnMainClock {
        val eight = List<StripItem>(8) { shot(it + 1L) }
        page = CapturePage(rooms = twoRooms, chosen = eight[0].id)
        show(sent = sent(*eight.toTypedArray()))
        state = rest.copy(stage = CaptureStage.Looking)
        mainClock.advanceTimeBy(SETTLED_MS)
        val kept = eight.drop(2)
        val tags = kept.map { "$CAPTURE_CELL_TAG${it.id}" }
        val wrapping = "$CAPTURE_CELL_TAG${eight[5].id}"
        val moving = traceFrames(FRAMES, tags = tags) { frame ->
            if (frame == 0) shots = sent(*eight.drop(1).toTypedArray())
            if (frame == MID_FLIGHT) shots = sent(*kept.toTypedArray())
        }
        moving.assertContinuous(*tags.toTypedArray(), retreatDp = Float.POSITIVE_INFINITY)
        // A re-aimed spring may hold a frame, and the first two frames of a move are its take-off.
        val path = moving.bounds.getValue(wrapping).map { it!!.topLeft / moving.density }
        val steps = path.zipWithNext { from, to -> to - from }.filter { it != Offset.Zero }.drop(2)
        val turn = steps.zipWithNext { before, after -> (after - before).getDistance() }.max()
        assertTrue(turn <= SHARPEST_TURN_DP, "the wrapping post changed its step by $turn dp in one frame: $steps")
        val page = PageGeometry(geometry, rooms = twoRooms.size)
        tags.forEachIndexed { rank, tag -> moving.assertLastAt(tag, page.postCell(rank)) }
    }

    @Test
    fun aDeletedShotLeavesNoCellOnThePage() = runOnMainClock {
        showPosts(posts[0])
        val deleted = listOf(posts[0], posts[4])
        shots = sent(*(posts - deleted.toSet()).toTypedArray())
        mainClock.advanceTimeBy(SETTLED_MS)
        deleted.forEach { onNodeWithTag("$CAPTURE_CELL_TAG${it.id}", useUnmergedTree = true).assertDoesNotExist() }
    }

    @Test
    fun aTakenBackShotFadesOut() = runOnMainClock {
        show(sent = sent(shot(1)))
        val trace = trace(pixels = true) { shots = CaptureShotsUi() }
        trace.assertNoPop("sent shot", trace.px(geometry.sent))
    }

    @Test
    fun theStoppedFrameFadesInAndOut() = runOnMainClock {
        show()
        val stopping = trace(pixels = true) { state = rest.copy(blocked = CaptureBlock.DENIED) }
        stopping.assertNoPop("frame", stopping.px(geometry.frame))
        val allowed = trace(pixels = true) { state = rest }
        allowed.assertNoPop("frame", allowed.px(geometry.frame))
    }

    @Test
    fun modeRecordingAndPageCrossWithoutAPop() = runOnMainClock {
        show(sent = sent(shot(1)))
        val video = rest.copy(mode = CaptureMode.VIDEO)
        val steps = listOf(video, video.copy(stage = CaptureStage.HandsFree), video, video.copy(stage = CaptureStage.Looking), video)
        val boxes = mapOf("mode" to geometry.mode, "left" to geometry.left, "shutter" to geometry.shutter)
        steps.forEachIndexed { index, next ->
            val trace = trace(pixels = true) { state = next }
            boxes.filter { (name, _) -> index > 0 || name != "left" }.forEach { (name, box) -> trace.assertNoPop("$name at step $index", trace.px(box)) }
        }
    }

    @Test
    fun theCameraGrowsOutOfItsButton() = runOnMainClock {
        show(from = rest.copy(stage = CaptureStage.Closed))
        val opening = trace(CAPTURE_SHUTTER_TAG, pixels = true) { state = rest }
        opening.assertContinuous(CAPTURE_SHUTTER_TAG)
        opening.assertLastAt(CAPTURE_SHUTTER_TAG, geometry.shutter)
        opening.assertNoPop("card", opening.px(geometry.card))
    }

    @Test
    fun theFirstOpeningDoesNotHitchOnAllTheTilesBuiltInOneFrame() = runOnMainClock {
        val tagged = listOf(CAPTURE_MODE_TAG, CAPTURE_LENS_TAG, CAPTURE_LEFT_TAG, CAPTURE_RIGHT_TAG).map { hasTestTag(it) }
        val groups = tagged + hasContentDescription("Flash") + hasText("Friends")
        fun ComposeUiTest.built() = groups.filter { onAllNodes(it, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        fun ComposeUiTest.placed(group: SemanticsMatcher) = onAllNodes(group, useUnmergedTree = true).fetchSemanticsNodes().any { it.layoutInfo.isPlaced }
        show(from = rest.copy(stage = CaptureStage.Closed))
        state = rest
        var before = emptyList<SemanticsMatcher>()
        var builtUnseen = false
        repeat(FRAMES) { frame ->
            mainClock.advanceTimeBy(FRAME_MS)
            val now = built()
            val fresh = now - before.toSet()
            assertTrue(fresh.size <= 2, "frame $frame built ${fresh.map { it.description }} at once")
            if (now.size == groups.size && before.size < groups.size) builtUnseen = now.none { placed(it) }
            before = now
        }
        assertTrue(builtUnseen, "a tile could be tapped or read out before it was seen")
        groups.forEach { assertTrue(placed(it), "${it.description} never came") }
    }

    @Test
    fun theLivePictureStaysInsideTheGrowingAndShrinkingCard() = runOnMainClock {
        show(from = rest.copy(stage = CaptureStage.Closed))
        listOf(rest, rest.copy(stage = CaptureStage.Closed)).forEach { next ->
            val trace = trace(CAPTURE_CARD_TAG, CAPTURE_FRAME_TAG, pixels = true) { state = next }
            trace.assertContinuous(CAPTURE_CARD_TAG)
            var drawn = 0
            trace.images.forEachIndexed { frame, image ->
                val card = trace.bounds.getValue(CAPTURE_CARD_TAG)[frame]?.inflate(1f)
                var outside = 0
                for (x in 0 until image.width step 4) {
                    for (y in 0 until image.height step 4) {
                        val color = image[x, y]
                        if (color.green - color.red < 0.2f || color.green - color.blue < 0.2f) continue
                        drawn++
                        if (card == null || !card.contains(Offset(x.toFloat(), y.toFloat()))) outside++
                    }
                }
                assertEquals(0, outside, "the live picture shows outside the card $card at frame $frame into ${next.stage}")
            }
            assertTrue(drawn > 0, "the live picture never showed, the check would pass on its own")
        }
    }

    private fun ComposeUiTest.shutterPixels(): List<Color> {
        val box = around(geometry.shutter, RoomButton)
        val pixels = onRoot().captureToImage().toPixelMap()
        return with(density) {
            (box.left.roundToPx() until box.right.roundToPx()).flatMap { x -> (box.top.roundToPx() until box.bottom.roundToPx()).map { y -> pixels[x, y] } }
        }
    }

    @Test
    fun theShutterShowsWhichCameraIsOnFromTheRoomButtonToTheOpenCamera() = runSkikoOnMainClock(Size(390f, 844f)) {
        val closed = rest.copy(stage = CaptureStage.Closed)
        show(from = closed)
        val plate = lightColorScheme().primaryContainer
        listOf(closed, rest, rest.copy(stage = CaptureStage.Looking)).forEach { shown ->
            val (back, front) = listOf(ClipCamera.BACK, ClipCamera.FRONT).map { camera ->
                state = shown.copy(camera = camera)
                mainClock.advanceTimeBy(SETTLED_MS)
                shutterPixels()
            }
            assertTrue(back != front, "both cameras look the same in ${shown.stage}")
            if (shown == closed) assertTrue(back.count { it == plate } > back.size / 2, "the closed shutter is not the colour of the room button")
        }
    }

    private fun ComposeUiTest.nearTheCornerOf(frame: DpRect): Color {
        mainClock.advanceTimeBy(SETTLED_MS)
        val inside = frame.width * 0.05f
        val (x, y) = with(density) { (frame.left + inside).roundToPx() to (frame.top + inside).roundToPx() }
        return onRoot().captureToImage().toPixelMap()[x, y]
    }

    @Test
    fun theLiveViewfinderTakesTheChosenShapeAndTheOpenedShotStaysUncut() = runOnMainClock {
        show(sent = sent(shot(1)))
        ViewfinderShape.entries.forEach { shape ->
            viewfinder = shape
            state = rest
            val square = shape == ViewfinderShape.VIEWFINDER_SHAPE_UNSPECIFIED
            assertEquals(square, nearTheCornerOf(geometry.frame) == Color.Green, "the live preview under $shape")
            state = rest.copy(stage = CaptureStage.Looking)
            assertEquals(Color.Red, nearTheCornerOf(opened.frame), "the opened shot under $shape")
        }
    }

    @Test
    fun oldFacesAreGoneBeforeNewOnesCome() {
        for (step in 0..100) assertEquals(0f, leaving(step / 100f) * coming(step / 100f), "both faces show at $step%")
    }

    @Test
    fun aSideTileTakesTheColourOnTheWayAndIsWholeBeforeItIsArmed() {
        fun takenAt(pull: Int) = takenBy(rest.copy(stage = CaptureStage.Holding(pull = DpOffset((-pull).dp, 0.dp))).discardReach)
        assertEquals(0f, takenAt(28), 0.001f)
        assertTrue(takenAt(30) in 0.01f..0.1f, "the colour jumps to ${takenAt(30)}")
        assertEquals(1f, takenAt(70), 0.001f)
    }

    private fun held(pull: Int) = rest.copy(mode = CaptureMode.VIDEO, stage = CaptureStage.Holding(pull = DpOffset(pull.dp, 0.dp)))

    @Test
    fun aSideTileKeepsItsPlaceWhileTheCookieRollsOntoIt() = runOnMainClock {
        show(from = held(0))
        listOf(-80 to CAPTURE_LEFT_TAG, 80 to CAPTURE_RIGHT_TAG).forEach { (pull, tag) ->
            trace(tag) { state = held(pull) }.assertContinuous(bystanders = listOf(tag))
        }
    }

    @Test
    fun nothingShowsWhereTheCookieWasWhileItIsPulledAway() = runOnMainClock {
        show(from = held(0))
        fun seatCornerBehind(pull: DpOffset): Color {
            state = rest.copy(mode = CaptureMode.VIDEO, stage = CaptureStage.Holding(pull = pull))
            mainClock.advanceTimeBy(SETTLED_MS)
            val corner = if (pull.x < 0.dp) geometry.shutter.right - 12.dp else geometry.shutter.left + 12.dp
            val (x, y) = with(density) { corner.roundToPx() to (geometry.shutter.top + 12.dp).roundToPx() }
            return onRoot().captureToImage().toPixelMap()[x, y]
        }
        val card = seatCornerBehind(DpOffset.Zero)
        val aside = listOf(-80, -50, -26, 26, 50, 80).map { DpOffset(it.dp, 0.dp) }
        val zooming = listOf(-60, -26, 60).map { DpOffset(it.dp, (-120).dp) }
        (aside + zooming).forEach { pull -> assertEquals(card, seatCornerBehind(pull), "a plate shows under a pull of $pull") }
    }

    private fun FrameTrace.assertShutterSize(atMost: DpRect) {
        val wanted = px(atMost)
        val grown = bounds.getValue(CAPTURE_SHUTTER_TAG).filterNotNull().filter { it.width > wanted.width + 1f || it.height > wanted.height + 1f }
        assertTrue(grown.isEmpty(), "the shutter grew to $grown")
    }

    @Test
    fun theShutterIsContinuousAndKeepsItsSizeOnATapAStartAndAStop() = runOnMainClock {
        show()
        val tapping = trace(CAPTURE_SHUTTER_TAG, pixels = true) { snappedCount++ }
        tapping.assertContinuous(CAPTURE_SHUTTER_TAG)
        tapping.assertNoPop("tapped shutter", tapping.px(geometry.shutter))
        listOf(rest.copy(mode = CaptureMode.VIDEO, stage = CaptureStage.HandsFree), rest.copy(mode = CaptureMode.VIDEO)).forEach { next ->
            val trace = trace(CAPTURE_SHUTTER_TAG, pixels = true) { state = next }
            trace.assertContinuous(CAPTURE_SHUTTER_TAG)
            trace.assertShutterSize(geometry.shutter)
            trace.assertNoPop("shutter into ${next.stage}", trace.px(geometry.shutter))
        }
    }

    @Test
    fun theShutterRollsOntoTheFlipTileAndBackWithoutAJump() = runOnMainClock {
        show(from = held(0))
        val out = trace(CAPTURE_SHUTTER_TAG) { state = held(80) }
        out.assertContinuous(CAPTURE_SHUTTER_TAG)
        out.assertShutterSize(geometry.shutter)
        val there = out.bounds.getValue(CAPTURE_SHUTTER_TAG).last()!!
        assertEquals(out.px(geometry.right).center.x, there.center.x, 2f * out.density)
        val home = trace(CAPTURE_SHUTTER_TAG) { state = held(0) }
        home.assertContinuous(CAPTURE_SHUTTER_TAG)
        home.assertLastAt(CAPTURE_SHUTTER_TAG, geometry.shutter)
    }

    @Test
    fun aDeletedClipsShutterDropsIntoTheCanAndComesBackInTheCentre() = runOnMainClock {
        show(from = held(0))
        state = armed
        mainClock.advanceTimeBy(SETTLED_MS)
        val dropping = trace(CAPTURE_DROPPED_TAG, CAPTURE_SHUTTER_TAG, pixels = true) {
            state = rest
            thrownCount++
        }
        dropping.assertContinuous(CAPTURE_DROPPED_TAG)
        val falling = dropping.bounds.getValue(CAPTURE_DROPPED_TAG).filterNotNull()
        assertEquals(dropping.px(geometry.left).center.x, falling.first().center.x, 8f * dropping.density)
        assertTrue(falling.last().width < dropping.px(geometry.left).width / 2, "the cookie ended at ${falling.last()}")
        assertTrue(dropping.bounds.getValue(CAPTURE_DROPPED_TAG).last() == null, "the dropped cookie stayed")
        dropping.assertLastAt(CAPTURE_SHUTTER_TAG, geometry.shutter)
        dropping.assertNoPop("returning shutter", dropping.px(geometry.shutter))
    }

    @Test
    fun anInterruptedPullLeavesTheShutterInTheCentre() = runOnMainClock {
        listOf(-80, 80).forEach { pull ->
            if (pull < 0) {
                show(from = held(pull))
            } else {
                state = held(pull)
                mainClock.advanceTimeBy(SETTLED_MS)
            }
            val trace = trace(CAPTURE_SHUTTER_TAG) { state = held(pull).copy(stage = CaptureStage.HandsFree) }
            trace.assertContinuous(CAPTURE_SHUTTER_TAG)
            trace.assertLastAt(CAPTURE_SHUTTER_TAG, geometry.shutter)
        }
    }

    @Test
    fun theVoiceRingFadesOutWhenTheSoundIsTurnedOff() = runOnMainClock {
        meter = CaptureMeter(voice = 0.2f)
        show(rest.copy(mode = CaptureMode.VIDEO, stage = CaptureStage.HandsFree))
        val off = trace(CAPTURE_SOUND_TAG, pixels = true) { meter = meter.copy(silent = true) }
        val glyph = off.regionOf(CAPTURE_SOUND_TAG).center
        val loudRing = glyph.x - 39f * off.density
        off.assertNoPop("voice ring", Rect(loudRing - off.density, glyph.y - off.density, loudRing + off.density, glyph.y + off.density))
        val gone = off.images.last()
        val y = glyph.y.toInt()
        assertEquals(gone[(glyph.x - 45f * off.density).toInt(), y], gone[loudRing.toInt(), y], "the ring stayed with the sound off")
    }

    @Test
    fun theMicrophoneDoesNotJumpWhenTheSoundIsToggled() = runOnMainClock {
        show(rest.copy(mode = CaptureMode.VIDEO, stage = CaptureStage.HandsFree))
        for (silent in listOf(true, false)) {
            val toggle = trace(CAPTURE_SOUND_TAG, pixels = true) { meter = meter.copy(silent = silent) }
            val glyph = toggle.regionOf(CAPTURE_SOUND_TAG).center
            val around = Rect(
                glyph.x - 18f * toggle.density,
                glyph.y - 32f * toggle.density,
                glyph.x + 18f * toggle.density,
                glyph.y + 17f * toggle.density,
            )
            toggle.assertStaysPut("the microphone, silent=$silent", around)
        }
    }

    @Test
    fun noSoundUnderTheMicrophoneIsNotCutAtItsFirstAndLastLetter() = runOnMainClock {
        meter = CaptureMeter(silent = true)
        show(rest.copy(mode = CaptureMode.VIDEO, stage = CaptureStage.HandsFree))
        val shown = trace(CAPTURE_SOUND_TAG, pixels = true) { meter = meter.copy(elapsed = 1.milliseconds) }
        val image = shown.images.last()
        val dp = shown.density
        val glyph = shown.regionOf(CAPTURE_SOUND_TAG).center
        val columns = (glyph.x - 56f * dp).toInt()..(glyph.x + 56f * dp).toInt()
        val rows = (glyph.y + 17f * dp).toInt()..(glyph.y + 45f * dp).toInt()
        val ink = columns.flatMap { x -> rows.filter { y -> image[x, y].let { it.red - it.green > 0.3f } }.map { y -> x to y } }
        fun height(of: List<Pair<Int, Int>>) = of.maxOf { it.second } - of.minOf { it.second } + 1
        val left = ink.minOf { it.first }
        val right = ink.maxOf { it.first }
        val first = height(ink.filter { it.first <= left + 2f * dp })
        val last = height(ink.filter { it.first >= right - 2f * dp })
        assertTrue(first > height(ink) * 0.8f, "the first letter is $first px high of ${height(ink)}")
        assertTrue(last > height(ink) * 0.8f, "the last letter is $last px high of ${height(ink)}")
        onAllNodesWithText("No sound").assertCountEquals(0)
        onNode(hasContentDescription("Sound off")).assertHasClickAction()
    }

    @Test
    fun aShotThatCameBackDoesNotPopAgain() {
        val held = HeldShots()
        held.follow(emptyList())
        assertEquals(0f, held.follow(listOf(shot(1))).single().pop.value)
        val left = held.follow(emptyList()).single()
        assertTrue(left.leaving)
        val back = held.follow(listOf(shot(1))).single()
        assertTrue(back === left && !back.leaving)
        assertEquals(1f, HeldShots().follow(listOf(shot(2))).single().pop.value, "a shot already there when the camera opens does not pop")
    }
}
