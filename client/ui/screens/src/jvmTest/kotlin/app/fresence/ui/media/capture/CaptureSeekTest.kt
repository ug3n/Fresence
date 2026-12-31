package app.fresence.ui.media.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DEMO_START
import app.fresence.media.ClipDecoder
import app.fresence.media.FakeClipEngine
import app.fresence.media.strip.ClipStripDecoder
import app.fresence.media.strip.ClipStripReader
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.model.RoomChoice
import app.fresence.ui.room.clip.ClipEditor
import app.fresence.uikit.FrameTrace
import app.fresence.uikit.LocalNow
import app.fresence.uikit.traceFrames
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import fresence.media.v1.Kind
import okio.ByteString.Companion.encodeUtf8
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private const val SEEK_SEED = 20261231
private const val TOUCHES = 40
private const val REACH = 200f
private const val FRAME_MS = 16L
private const val SETTLED_FRAMES = 60
private const val TRACE_FRAMES = 40
private const val DELETE_ONE_IN = 8
private const val MIN_SOUGHT = 3
private const val HOST = "seek-host"
private val SIDES = 6.dp

private class Engine(val fake: FakeClipEngine = FakeClipEngine()) :
    ClipDecoder by fake,
    ClipStripDecoder {
    override val stripDecodesOn = EmptyCoroutineContext

    override fun openStrip(file: String) = object : ClipStripReader {
        override val length = fake.length

        override fun frameAt(at: Duration, cell: IntSize) = fake.frameAt(file, at)

        override fun close() = Unit
    }
}

@OptIn(ExperimentalTestApi::class)
class CaptureSeekTest : MainClockTest() {
    private val rest = CaptureState(RoomId("friends".encodeUtf8()), CaptureStage.Looking)
    private val engine = Engine()
    private val length = engine.fake.length
    private val clips = mutableStateMapOf<Any, ClipEditor>()
    private val selected = mutableListOf<Any>()
    private var shots by mutableStateOf(CaptureShotsUi())
    private var chosen by mutableStateOf<Any?>(null)
    private lateinit var geometry: CaptureGeometry
    private lateinit var opened: PageGeometry

    private fun shot(key: Long, kind: Kind = Kind.KIND_PHOTO): StripItem.Shot {
        val posted = ShotPhase.Posted(MediaId("m$key".encodeUtf8()))
        val file = "clip-$key".takeIf { kind == Kind.KIND_CLIP }
        return StripItem.Shot(CaptureShot(ShotKey(key), kind, null, setOf(rest.room), DEMO_START, posted, file = file))
    }

    private fun posts(count: Int, clip: Int) = List(count) { shot(it + 1L, if (it == clip || it == 0) Kind.KIND_CLIP else Kind.KIND_PHOTO) }

    private fun tag(key: Long) = "$CAPTURE_CELL_TAG${ShotKey(key)}"

    private fun ComposeUiTest.show(posts: List<StripItem>, clip: Int, screen: DpSize = DpSize(390.dp, 844.dp), rooms: Int = 0) {
        mainClock.autoAdvance = false
        geometry = CaptureGeometry(screen, 24.dp, zoom = 1f..2f, lenses = 2)
        opened = PageGeometry(geometry, rooms)
        shots = CaptureShotsUi(posts, posts.size)
        chosen = posts[clip].id
        val choices = List(rooms) { RoomChoice(RoomId("room$it".encodeUtf8()), "Room $it", ready = true) }
        setContent {
            MaterialTheme {
                val media = LocalCardAmbient providesWithMedia remember { CardAmbient(engine) }
                CompositionLocalProvider(*media, LocalNow provides remember { mutableStateOf(DEMO_START) }) {
                    Box(Modifier.testTag(HOST).size(screen)) {
                        CaptureTiles(
                            rest,
                            shots,
                            geometry,
                            CaptureMeter(),
                            listOf(1f, 2f),
                            "Friends",
                            CaptureActions(select = { selected += it.id }),
                            picture = { _, modifier -> Box(modifier.background(Color.Gray)) },
                            preview = { Box(it.background(Color.Black)) },
                            page = CapturePage(
                                choices,
                                chosen,
                                player = { item, watched, modifier ->
                                    val file = (item as StripItem.Shot).shot.file
                                    if (file != null) WatchedFile(item.id, file, watched, clips, modifier)
                                },
                                clips = clips,
                            ),
                        )
                    }
                }
            }
        }
        frames(SETTLED_FRAMES)
    }

    private fun ComposeUiTest.frames(count: Int) = repeat(count) {
        mainClock.advanceTimeBy(FRAME_MS)
        engine.fake.advance(FRAME_MS.milliseconds)
        waitForIdle()
    }

    private fun ComposeUiTest.px(box: DpRect) = with(density) {
        Rect(box.left.toPx(), box.top.toPx(), box.right.toPx(), box.bottom.toPx())
    }

    private fun ComposeUiTest.pixels() = traceFrames(0, pixels = true).images.single()

    private fun ComposeUiTest.pictured(): Duration? {
        val frame = px(opened.frame)
        return engine.fake.positionIn(pixels()[(frame.left + frame.width / 4).toInt(), frame.center.y.toInt()])
    }

    private fun TouchInjectionScope.spot(cell: DpRect, film: DpRect, part: Float): Offset {
        val x = film.left + SIDES + (film.width - SIDES * 2) * part
        return Offset((x - cell.left).toPx(), height / 2f)
    }

    private fun ComposeUiTest.drag(key: Long, cell: DpRect, film: DpRect, to: Float, from: Float = 0.1f, up: Boolean = true) {
        onNodeWithTag(tag(key)).performTouchInput {
            down(spot(cell, film, from))
            moveTo(spot(cell, film, (from + to) / 2))
        }
        frames(2)
        val now = onNodeWithTag(tag(key)).fetchSemanticsNode().boundsInRoot.left
        onNodeWithTag(tag(key)).performTouchInput {
            moveTo(Offset(spot(cell, film, to).x + cell.left.toPx() - now, height / 2f))
        }
        frames(4)
        if (up) onNodeWithTag(tag(key)).performTouchInput { up() }
    }

    private fun assertAt(part: Float, actual: Duration?, what: String) {
        assertNotNull(actual, "$what: nothing")
        val wanted = length * part.toDouble()
        assertTrue((actual - wanted).absoluteValue < 250.milliseconds, "$what is at $actual, not at $wanted")
    }

    @Test
    fun aDragOnTheFilmShowsTheFrameUnderTheFingerAndLettingGoPlaysOn() = runOnMainClock {
        show(posts(5, clip = 2), clip = 2)
        val film = opened.filmCell(2)
        val editor = clips.getValue(ShotKey(3))
        editor.togglePause()
        frames(4)
        drag(3, film, film, to = 0.75f, up = false)
        assertAt(0.75f, editor.scrub, "the scrub")
        frames(SETTLED_FRAMES)
        assertAt(0.75f, pictured(), "the big picture")
        val box = px(film)
        val playhead = box.left + SIDES.value * density.density + (box.width - SIDES.value * density.density * 2) * 0.75f
        val lit = pixels()[playhead.toInt(), box.center.y.toInt()]
        assertTrue(minOf(lit.red, lit.green, lit.blue) > 0.8f, "the playhead is not under the finger: $lit")
        onNodeWithTag(tag(3)).performTouchInput { up() }
        waitForIdle()
        assertNull(editor.scrub)
        assertNull(editor.paused, "letting go does not play on")
        assertAt(0.75f, editor.position, "the playhead after release")
        frames(SETTLED_FRAMES)
        assertTrue(editor.position > length * 0.75 + 400.milliseconds, "stands at ${editor.position}")
        assertEquals(emptyList(), selected, "a drag chose the post")
    }

    @Test
    fun aTapOnTheFilmOnlySelects() = runOnMainClock {
        show(posts(5, clip = 2), clip = 2)
        val film = opened.filmCell(2)
        val editor = clips.getValue(ShotKey(3))
        val before = editor.position
        onNodeWithTag(tag(3)).performTouchInput {
            down(spot(film, film, 0.9f))
            up()
        }
        frames(4)
        assertEquals(listOf<Any>(ShotKey(3)), selected)
        assertNull(editor.scrub)
        assertTrue(editor.position - before < 200.milliseconds, "a tap sought from $before to ${editor.position}")
    }

    @Test
    fun withNoRoomForAFilmItGrowsUnderTheFingerAndShrinksAfter() = runOnMainClock {
        val posts = posts(9, clip = 4)
        show(posts, clip = 4, screen = DpSize(360.dp, 640.dp), rooms = 3)
        assertTrue(!opened.filmFits(posts.size))
        val editor = clips.getValue(ShotKey(5))
        val cell = opened.postCell(4)
        val film = opened.filmCell(4)
        val tags = Array(posts.size) { tag(it + 1L) }
        fun at(rank: Int) = px(opened.postCell(rank))
        val resting = traceFrames(0, tags = tags.toList()).bounds
        tags.indices.forEach { assertNear(at(it), resting.getValue(tags[it]).single()!!, "post $it at rest") }
        val growing = traceFrames(TRACE_FRAMES, tags = tags.toList()) { frame ->
            if (frame == 0) {
                onNodeWithTag(tag(5)).performTouchInput {
                    down(spot(cell, film, 0.9f))
                    moveTo(spot(cell, film, 0.5f))
                }
            }
        }
        assertStill(growing, tags, film = 4, ends = px(film))
        assertAt(0.5f, editor.scrub, "the scrub on the grown film")
        val shrinking = traceFrames(TRACE_FRAMES, tags = tags.toList()) { frame ->
            if (frame == 0) onNodeWithTag(tag(5)).performTouchInput { up() }
        }
        assertStill(shrinking, tags, film = 4, ends = at(4))
        assertNull(editor.scrub)
        assertNull(editor.paused)
    }

    private fun ComposeUiTest.assertStill(trace: FrameTrace, tags: Array<String>, film: Int, ends: Rect) {
        trace.assertContinuous(tags[film])
        assertNear(ends, trace.bounds.getValue(tags[film]).last()!!, "the film")
        tags.indices.filter { it != film }.forEach {
            assertEquals(1, trace.bounds.getValue(tags[it]).distinct().size, "post $it moved")
        }
    }

    private fun ComposeUiTest.assertNear(wanted: Rect, actual: Rect, what: String) {
        val off = maxOf(abs(actual.left - wanted.left), abs(actual.top - wanted.top), abs(actual.right - wanted.right), abs(actual.bottom - wanted.bottom))
        assertTrue(off <= 2f * density.density, "$what is at $actual, not at $wanted")
    }

    @Test
    fun deletingOrChoosingAwayUnderTheFingerLeavesNothingHeld() = runOnMainClock {
        val posts = posts(5, clip = 2)
        show(posts, clip = 2)
        val film = opened.filmCell(2)
        val editor = clips.getValue(ShotKey(3))
        drag(3, film, film, to = 0.6f, up = false)
        chosen = ShotKey(2)
        frames(SETTLED_FRAMES)
        assertNull(editor.scrub, "another choice left the scrub")
        onNodeWithTag(HOST).performTouchInput { up() }
        chosen = ShotKey(3)
        frames(SETTLED_FRAMES)
        val again = clips.getValue(ShotKey(3))
        drag(3, film, film, to = 0.6f, up = false)
        shots = CaptureShotsUi(posts - posts[2], posts.size - 1)
        chosen = ShotKey(2)
        frames(SETTLED_FRAMES)
        assertNull(again.scrub, "a delete left the scrub")
        onNodeWithTag(HOST).performTouchInput { up() }
        chosen = ShotKey(1)
        frames(SETTLED_FRAMES)
        val next = clips.getValue(ShotKey(1))
        val before = next.position
        frames(SETTLED_FRAMES)
        assertNull(next.paused, "a delete mid-drag left the next clip paused")
        assertTrue(next.position != before, "the next clip stands at $before")
    }

    @Test
    fun twitchyDragsOnAFilmLeaveNothingHeld() = chaos(clip = 2, count = 5)

    @Test
    fun twitchyDragsWithNoRoomForAFilmLeaveTheCellItsSize() = chaos(clip = 4, count = 9)

    private fun chaos(clip: Int, count: Int) {
        val touches = twitchyTouches(TOUCHES)
        runOnMainClock(testTimeout = twitchyTimeout(touches)) {
            val posts = posts(count, clip)
            val short = count > 5
            val screen = if (short) DpSize(360.dp, 640.dp) else DpSize(390.dp, 844.dp)
            show(posts, clip, screen, rooms = if (short) 3 else 0)
            val seed = twitchySeed(SEEK_SEED + clip)
            val random = Random(seed)
            val key = clip + 1L
            val resting = if (short) opened.postCell(clip) else opened.filmCell(clip)
            var sought = 0
            repeat(touches) { touch ->
                val editor = clips.getValue(ShotKey(key))
                val delete = random.nextInt(DELETE_ONE_IN) == 0
                var scrubbed = false
                val gesture = twitch(onNodeWithTag(HOST), random, REACH, px(resting), cancels = true) {
                    frames(1)
                    if (editor.scrub != null) {
                        scrubbed = true
                        if (delete) {
                            shots = CaptureShotsUi(posts - posts[clip], count - 1)
                            chosen = posts[0].id
                        }
                    }
                }
                frames(SETTLED_FRAMES / 2)
                val what = "touch $touch of seed $seed, ${gesture.text}"
                if (scrubbed) sought++
                assertNull(editor.scrub, "$what: a finger is up")
                if (chosen != ShotKey(key) || shots.shots.size < count) {
                    shots = CaptureShotsUi(posts, count)
                    chosen = posts[clip].id
                    frames(SETTLED_FRAMES)
                }
                val cell = onNodeWithTag(tag(key)).fetchSemanticsNode().boundsInRoot
                assertNear(px(resting), cell, "$what: the cell of the clip")
                if (scrubbed && "second finger" !in gesture.text) assertNull(clips.getValue(ShotKey(key)).paused, "$what: left paused")
            }
            if (seed == SEEK_SEED + clip) assertTrue(sought >= MIN_SOUGHT, "only $sought of $touches touches sought")
        }
    }
}
