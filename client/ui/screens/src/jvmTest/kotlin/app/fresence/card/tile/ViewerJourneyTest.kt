@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.tile

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.VIEWER_DOTS
import app.fresence.card.media.without
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountId
import app.fresence.model.toWire
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.firstHomeModel
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.FRESH_THUMB_TAG
import app.fresence.ui.rooms.RoomCards
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.rooms.SampleCards
import app.fresence.ui.rooms.SamplesPlace
import app.fresence.ui.rooms.rememberSampleTouch
import app.fresence.ui.rooms.roomUi
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.blinkProblem
import app.fresence.uikit.handoverProblem
import app.fresence.uikit.jumpProblem
import app.fresence.uikit.popProblem
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.retreatProblem
import app.fresence.uikit.traceFrames
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import fresence.content.v1.Photo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.hours
import org.jetbrains.skia.Rect as SkiaRect

@OptIn(ExperimentalTestApi::class, ExperimentalSharedTransitionApi::class, DelicateCoilApi::class)
class ViewerJourneyTest : MainClockTest() {
    private enum class Entry { TILE, PILL }

    private data class Journey(val seed: Int, val entry: Entry, val owner: AccountId, val scroll: Boolean = false, val pageAndDrag: Boolean = false)

    private data class Marker(val id: String, val color: Color) {
        val shares = color.let { floatArrayOf(it.red, it.green, it.blue) }.let { rgb ->
            val low = rgb.min()
            val chroma = rgb.max() - low
            floatArrayOf((rgb[0] - low) / chroma, (rgb[1] - low) / chroma, (rgb[2] - low) / chroma)
        }
    }

    private data class Feature(val bounds: Rect?, val ink: Float, val patch: List<Color>) {
        override fun toString() = "bounds=$bounds centre=${bounds?.center} ink=$ink patch=${patch.map { it.toArgb().toUInt().toString(16) }}"
    }

    private data class Frame(val time: Long, val action: String, val flying: Boolean, val features: Map<String, Feature>)

    private val records = mutableListOf<Frame>()
    private lateinit var screen: MediaScreen
    private lateinit var markers: List<Marker>
    private var scanBelow = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val output = File("../../../unsynced/check/viewer-journey")

    @BeforeTest
    fun loadImagesSynchronously() {
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context).fetcherCoroutineContext(Dispatchers.Unconfined).decoderCoroutineContext(Dispatchers.Unconfined).build()
        }
    }

    @AfterTest
    fun releaseImages() {
        scope.cancel()
        SingletonImageLoader.reset()
    }

    @Test
    fun aTilePhotoKeepsItsPlaceAndColourWhenItLands() = journey(Journeys[0])

    @Test
    fun theFadedPillThumbKeepsItsColourUntilTheProxyIsRemoved() = journey(Journeys[1])

    @Test
    fun aPhotoClosesAtItsFullscreenCentreWhenItsTileIsLessThanHalfInSight() = journey(Journeys[2])

    @Test
    fun theFirstDismissMovePullsThePhotoAndPagingShowsOnlyTheTwoNeighbours() = journey(Journeys[3])

    private fun journey(journey: Journey) = runSkikoOnMainClock(PhoneWindow) {
        val random = Random(journey.seed)
        try {
            mount(journey)
            mainClock.advanceTimeBy(random.nextLong(1, 5) * 16)
            val initial = sample("source").features.values.filter { it.bounds != null }.maxByOrNull { it.ink }
            assertNotNull(initial, "the sample has no patterned media")
            val tile = initial.bounds!!
            if (journey.entry == Entry.PILL) {
                onAllNodesWithTag(FRESH_THUMB_TAG, useUnmergedTree = true).onLast().performTouchInput { click() }
            } else {
                onRoot().performTouchInput { click(tile.center + Offset(random.nextFloat() * 8 - 4, random.nextFloat() * 8 - 4)) }
            }
            val opening = record("open", 65)
            val shown = opening.last().features.maxBy { it.value.ink }.key
            assertFlight("open", opening, shown)
            if (journey.pageAndDrag) {
                page(random, shown)
                drag(random)
            }
            if (journey.scroll) {
                val source = tile
                val scrolledFrom = scroll.value
                runOnIdle { runBlocking { scroll.scrollTo((scrolledFrom + source.bottom - source.height * (0.1f + random.nextFloat() * 0.2f)).toInt()) } }
                mainClock.advanceTimeBy(100)
                scanBelow = 60
                sample("scroll under open viewer")
                assertTrue(source.bottom - (scroll.value - scrolledFrom) < source.height / 2, "the source tile is still at least half in sight")
            }
            val beforeClose = sample("before close")
            val closingItem = beforeClose.features.maxBy { it.value.ink }.key
            onNodeWithContentDescription("Close").performTouchInput { click() }
            val closing = record("close", 80)
            if (journey.scroll) {
                val centre = beforeClose.features.getValue(closingItem).bounds!!.center
                val visible = closing.takeWhile { it.flying }.map { it.features.getValue(closingItem) }.filter { it.ink > 20 }
                assertTrue(visible.size > 3, "no visible in-place close")
                for ((axis, origin) in listOf("y" to centre.y, "x" to centre.x)) {
                    val path = listOf(origin) + visible.map { if (axis == "x") it.bounds!!.center.x else it.bounds!!.center.y } + origin
                    retreatProblem("close to hidden tile centre.$axis", path, IN_PLACE_SLACK_PX)?.let { fail(it) }
                }
            } else {
                assertFlight("close", closing, closingItem)
                val lastFlight = closing.indexOfLast { it.flying }
                handoverProblem(
                    "${journey.entry} marker",
                    closing.map {
                        it.features.getValue(closingItem).bounds
                    },
                    closing.map { it.features.getValue(closingItem).patch },
                    lastFlight,
                )?.let { fail(it) }
                assertTrue(screen.opened.isEmpty(), "the closed proxy remains mounted")
            }
        } catch (error: Throwable) {
            val trace = File(output, "${journey.seed}.txt").apply {
                parentFile.mkdirs()
                writeText(
                    buildString {
                        appendLine("seed=${journey.seed} journey=$journey failure=${error.message}")
                        records.forEachIndexed { index, frame ->
                            appendLine("frame=$index time=${frame.time} action=${frame.action} flying=${frame.flying}")
                            frame.features.forEach { (name, feature) -> appendLine("  $name $feature") }
                        }
                    },
                )
            }
            throw AssertionError("seed=${journey.seed} $journey: ${error.message}; trace=${trace.canonicalPath}", error)
        }
    }

    private lateinit var scroll: ScrollState

    private fun ComposeUiTest.mount(journey: Journey) {
        val clock = DemoClock()
        val original = if (journey.owner == Sample.ilya) firstHomeModel(DEMO_START) else sampleModel(DEMO_START)
        val model = original.copy(
            cards = original.cards.mapValues { (_, cards) ->
                cards.mapValues { (_, member) ->
                    member.copy(
                        elements = member.elements.mapValues { (_, elements) ->
                            elements.mapValues { (_, element) ->
                                val photo = element.photo ?: element.clip?.let { Photo(media_id = it.media_id, key = it.key, posted_at = it.posted_at) }
                                element.copy(clip = null, photo = photo?.copy(width = 240, height = 180, expires_at = (DEMO_START + 23.hours).toWire()))
                            }
                        },
                    )
                }
            },
        )
        val agent = SampleAgent(clock, model)
        val state = closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin()))
        val room = checkNotNull(roomUi(model, Sample.friends, DEMO_START))
        val person = room.cards.filterIsInstance<PersonUi>().single { it.account == journey.owner }
        markers = person.card.posts.sortedBy { it.postedAt }.mapIndexed { index, post -> Marker(post.postId, Colors[index]) }
        markers.forEach { marker ->
            val path = File(output, "media/${marker.id}.png").apply { parentFile.mkdirs() }
            pattern(path, marker.color)
            state.media.lend(marker.id, path.absolutePath)
        }
        scroll = ScrollState(0)
        val seen = MemorySeenMedia()
        mainClock.autoAdvance = false
        setContent {
            val runner = rememberRunner(rememberCoroutineScope())
            TileTime(DEMO_START, LocalRunner provides runner, LocalSeenMedia provides seen.takeIf { journey.entry == Entry.TILE }) {
                MaterialTheme(lightColorScheme()) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                        MediaScreenLayout {
                            screen = checkNotNull(LocalMediaScreen.current)
                            RoomCards(
                                room.copy(cards = emptyList()),
                                onUpdate = {},
                                onLeave = {},
                                scroll = scroll,
                                samples = SamplesPlace.Below { follow ->
                                    SampleCards(listOf(person), follow = follow, touch = rememberSampleTouch(state))
                                    Spacer(Modifier.height(1400.dp))
                                },
                            )
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(1200)
        if (journey.entry == Entry.TILE) {
            onNodeWithText(person.card.name.value).performTouchInput { click() }
            mainClock.advanceTimeBy(1200)
            val photo = onAllNodesWithContentDescription("Photo").fetchSemanticsNodes().first().boundsInRoot
            runOnIdle { runBlocking { scroll.scrollTo((photo.top - 150).toInt().coerceAtLeast(0)) } }
            mainClock.advanceTimeBy(500)
        }
    }

    private fun pattern(file: File, color: Color) {
        Surface.makeRasterN32Premul(240, 180).use { surface ->
            surface.canvas.clear(color.toArgb())
            Paint().use { paint ->
                paint.color = Color(0xFF343434).toArgb()
                for (i in 0..5) surface.canvas.drawRect(SkiaRect.makeXYWH(i * 40f + 5, 25f, 8f, 25f), paint)
                paint.color = Color.White.toArgb()
                surface.canvas.drawRect(SkiaRect.makeXYWH(100f, 125f, 40f, 15f), paint)
            }
            surface.makeImageSnapshot().use { image -> file.writeBytes(checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes) }
        }
    }

    private fun ComposeUiTest.sample(action: String): Frame = record(action, 0).single()

    private fun ComposeUiTest.record(action: String, frames: Int): List<Frame> {
        val trace = traceFrames(
            frames,
            tags = listOf(VIEWER_DOTS),
            pixels = true,
            probes = mapOf(
                "flying" to {
                    if (screen.flying || screen.opened.any { it.phase.fullScreen }) {
                        1f
                    } else {
                        0f
                    }
                },
            ),
        )
        val strips = trace.bounds.getValue(VIEWER_DOTS)
        val start = mainClock.currentTime - frames * 16
        return trace.images.mapIndexed { index, pixels ->
            Frame(start + index * 16, action, trace.series.getValue("flying")[index] > 0, pixels.without(strips[index]).features()).also { records += it }
        }
    }

    private fun PixelMap.markerHits(): IntArray {
        val hits = IntArray(width * height)
        var seen = Long.MIN_VALUE
        var mask = 0
        for (y in 0 until height) {
            val row = bufferOffset + y * stride
            for (x in 0 until width) {
                val argb = buffer[row + x]
                if (argb.toLong() != seen) {
                    seen = argb.toLong()
                    mask = markerMask(argb)
                }
                hits[y * width + x] = mask
            }
        }
        return hits
    }

    private fun markerMask(argb: Int): Int {
        val red = ((argb shr 16) and 0xFF) / 255f
        val green = ((argb shr 8) and 0xFF) / 255f
        val blue = (argb and 0xFF) / 255f
        val low = minOf(red, green, blue)
        val chroma = maxOf(red, green, blue) - low
        if (chroma < 0.40f) return 0
        val redShare = (red - low) / chroma
        val greenShare = (green - low) / chroma
        val blueShare = (blue - low) / chroma
        var mask = 0
        for (index in markers.indices) {
            val shares = markers[index].shares
            if (maxOf(abs(redShare - shares[0]), abs(greenShare - shares[1]), abs(blueShare - shares[2])) < 0.025f) mask = mask or (1 shl index)
        }
        return mask
    }

    private fun PixelMap.features(): Map<String, Feature> {
        val hits = markerHits()
        val left = IntArray(markers.size) { width }
        val right = IntArray(markers.size) { -1 }
        val top = IntArray(markers.size) { height }
        val bottom = IntArray(markers.size) { -1 }
        val ink = IntArray(markers.size)
        for (y in scanBelow until height) {
            val row = y * width
            for (x in 0 until width) {
                var solid = hits[row + x]
                if (solid == 0) continue
                solid = solid and hits[row + (x - 1).coerceAtLeast(0)] and hits[row + (x + 1).coerceAtMost(width - 1)] and
                    hits[(y - 1).coerceAtLeast(0) * width + x] and hits[(y + 1).coerceAtMost(height - 1) * width + x]
                while (solid != 0) {
                    val index = solid.countTrailingZeroBits()
                    solid = solid and (solid - 1)
                    left[index] = minOf(left[index], x)
                    right[index] = maxOf(right[index], x)
                    top[index] = minOf(top[index], y)
                    bottom[index] = maxOf(bottom[index], y)
                    ink[index]++
                }
            }
        }
        return markers.withIndex().associate { (index, marker) ->
            val shown = if (ink[index] < 16) 0 else ink[index]
            val bounds = if (shown == 0) null else Rect(left[index].toFloat(), top[index].toFloat(), right[index] + 1f, bottom[index] + 1f)
            marker.id to Feature(bounds, shown.toFloat(), bounds?.center?.let { patch(Rect(it.x - 1, it.y - 1, it.x + 2, it.y + 2)) }.orEmpty())
        }
    }

    private fun PixelMap.patch(rect: Rect): List<Color> = (rect.top.toInt().coerceAtLeast(0) until rect.bottom.toInt().coerceAtMost(height)).flatMap { y ->
        (rect.left.toInt().coerceAtLeast(0) until rect.right.toInt().coerceAtMost(width)).map { x -> this[x, y] }
    }

    private fun assertFlight(name: String, frames: List<Frame>, item: String) {
        val features = frames.map { it.features.getValue(item) }
        blinkProblem(name, features.map { it.ink }, tolerance = 0f, mustStayVisible = true)?.let { fail(it) }
        val rects = features.map { it.bounds!! }
        val steps = rects.zipWithNext { a, b -> maxOf(abs(a.left - b.left), abs(a.top - b.top), abs(a.right - b.right), abs(a.bottom - b.bottom)) }
        val flight = frames.indexOfLast { it.flying }.takeIf { name == "close" } ?: steps.lastIndex
        val reference = steps.take(flight.coerceAtLeast(1))
        jumpProblem(name, steps, ratio = 1f, minJumpDp = (reference.maxOrNull() ?: 0f) + 1, referenceSteps = reference)?.let { fail(it) }
        popProblem(name, rects.map { it.width * it.height }, minInk = 1f)?.let { fail(it) }
    }

    private fun ComposeUiTest.page(random: Random, outgoing: String) {
        assertTrue(markers.size >= 3, "paging needs a third marker to expose a wrong neighbour")
        val index = markers.indexOfFirst { it.id == outgoing }
        val next = if (index == 0) {
            1
        } else if (index == markers.lastIndex) {
            index - 1
        } else {
            index + if (random.nextBoolean()) 1 else -1
        }
        val incoming = markers[next].id
        val direction = if (next > index) -1 else 1
        val start = Offset(PhoneWindow.width * if (direction < 0) 0.82f else 0.18f, PhoneWindow.height * 0.4f)
        onRoot().performTouchInput { down(start) }
        val page = mutableListOf<Frame>()
        repeat(8) { step ->
            onRoot().performTouchInput { moveTo(start + Offset(direction * (step + 1) * (26f + random.nextFloat()), 0f), delayMillis = 16) }
            page += record("page move $step", 1)
        }
        onRoot().performTouchInput { up() }
        page += record("page settle", 65)
        val unexpected = page.flatMapIndexed { index, frame ->
            frame.features.filter { (id, feature) -> id != outgoing && id != incoming && feature.ink > 0 }.keys.map { "$it at frame $index" }
        }
        assertTrue(unexpected.isEmpty(), "paging showed an item past its neighbour: $unexpected")
        assertTrue(page.last().features.getValue(incoming).ink > 100, "paging did not show the incoming item")
        assertTrue(page.all { it.features.getValue(outgoing).ink + it.features.getValue(incoming).ink > 0 }, "paging blinked")
    }

    private fun ComposeUiTest.drag(random: Random) {
        val before = sample("before first dismiss move").features.maxBy { it.value.ink }
        val top = before.value.bounds!!.top
        val distance = random.nextInt(110, 141).toFloat()
        val start = Offset(PhoneWindow.width / 2, PhoneWindow.height * 0.4f)
        var expected = 0f
        onRoot().performTouchInput {
            down(start)
            moveTo(start + Offset(0f, distance), delayMillis = 16)
            expected = distance - viewConfiguration.touchSlop - 2
        }
        val held = record("first dismiss move $distance", 4)
        val pulled = held.last().features.getValue(before.key).bounds!!.top - top
        assertTrue(pulled >= expected, "first dismiss move dropped: photo moved $pulled px for $distance px, expected at least $expected")
        onRoot().performTouchInput {
            moveTo(start + Offset(0f, 20f), delayMillis = 160)
            up()
        }
        val returning = record("drag return", 65)
        blinkProblem(
            "dismiss drag and return",
            (held + returning).map {
                it.features.getValue(before.key).ink
            },
            tolerance = 0f,
            mustStayVisible = true,
        )?.let { fail(it) }
    }

    private companion object {
        val Journeys =
            listOf(
                Journey(20261204, Entry.TILE, Sample.ilya),
                Journey(20261205, Entry.PILL, Sample.nora),
                Journey(20261206, Entry.TILE, Sample.maya, scroll = true),
                Journey(20261207, Entry.TILE, Sample.maya, pageAndDrag = true),
            )
        val Colors = listOf(Color(0xFFEF1165), Color(0xFF17DC53), Color(0xFF3921ED))
        const val IN_PLACE_SLACK_PX = 4f
    }
}
