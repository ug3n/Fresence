@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.tile

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.card.media.HostedViewer
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.viewerStrip
import app.fresence.card.media.without
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.MediaBytes
import app.fresence.model.MediaId
import app.fresence.model.MediaRef
import app.fresence.model.toWire
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.media.OutboxState
import app.fresence.ui.media.POST_THUMB_TAG
import app.fresence.ui.media.PostLayer
import app.fresence.ui.media.PostState
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.firstHomeModel
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.FRESH_PILL_TAG
import app.fresence.ui.rooms.FRESH_THUMB_TAG
import app.fresence.ui.rooms.RoomCards
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.rooms.SampleCards
import app.fresence.ui.rooms.SamplesPlace
import app.fresence.ui.rooms.rememberSampleTouch
import app.fresence.ui.rooms.roomUi
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.captureToImage
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import fresence.content.v1.Element
import fresence.content.v1.Photo
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okio.Buffer
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.fail
import kotlin.time.Duration.Companion.hours
import org.jetbrains.skia.Rect as SkiaRect

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class LandingContractTest : MainClockTest() {
    private enum class Route { TILE, RINGED_TILE, PILL, POSTS_ROW, TILELESS }

    private lateinit var screen: MediaScreen
    private var markers = listOf<Color>()
    private val tilelessOpen = mutableStateOf(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val output = File("../../../unsynced/check/landing-contract")
    private val patterns = createTempDirectory("landing-patterns").toFile()
    private val trace = StringBuilder()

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
        patterns.deleteRecursively()
    }

    @Test
    fun aPhotoOpenedFromASeenTileAndClosedLandsAsOnePictureInItsTile() = contract(Route.TILE)

    @Test
    fun aPhotoOpenedFromARingedTileAndClosedLandsAsOnePictureInItsTile() = contract(Route.RINGED_TILE)

    @Test
    fun aPhotoOpenedFromThePillAndClosedLandsAsOnePictureOnItsRoundThumb() = contract(Route.PILL)

    @Test
    fun aPhotoOpenedFromItsPostsRowAndClosedLandsAsOnePictureOnItsThumbnail() = contract(Route.POSTS_ROW)

    @Test
    fun aPhotoOpenedWithoutAThumbAndClosedShrinksAsOnePictureIntoWhereItGrewFrom() = contract(Route.TILELESS)

    private fun contract(route: Route) = runSkikoOnMainClock(PhoneWindow) {
        val landing = LandingLimits.LANDING_DP * density.density
        val problems = mutableListOf<String>()
        dumpRoute = route.name.lowercase()
        dumpIndex = 0
        try {
            val source = when (route) {
                Route.TILE -> mountCard(Sample.ilya, firstHome = true, seen = true)
                Route.RINGED_TILE -> mountCard(Sample.ilya, firstHome = true, seen = false)
                Route.PILL -> mountCard(Sample.nora, firstHome = false, seen = null)
                Route.POSTS_ROW -> mountPosts()
                Route.TILELESS -> mountTileless()
            }
            val before = onRoot().captureToImage().toPixelMap()
            val marker = if (route == Route.TILELESS) markers.single() else markers.maxBy { before.picture(it, within = source).ink }
            val left = before.picture(marker)
            if (route != Route.TILELESS && left.ink == 0) fail("$route: the source shows no picture at $source")
            when (route) {
                Route.PILL -> onAllNodesWithTag(FRESH_THUMB_TAG, useUnmergedTree = true).onLast().performTouchInput { click() }
                Route.TILELESS -> tilelessOpen.value = true
                else -> onRoot().performTouchInput { click(source.center) }
            }
            val opening = record("open", OPEN_FRAMES)
            problems += leg(route, LegKind.OPEN, opening, marker, destination = null, landing, LandingRests(before, opening.last().pixels, density.density))
            onNodeWithContentDescription(CLOSE).performTouchInput { click() }
            val closing = record("close", CLOSE_FRAMES)
            val destination = when (route) {
                Route.RINGED_TILE -> onAllNodesWithContentDescription(PHOTO).fetchSemanticsNodes().first().boundsInRoot
                Route.TILELESS -> source
                else -> left.bounds
            }
            problems +=
                leg(route, LegKind.CLOSE, closing, marker, destination, landing, LandingRests(opening.last().pixels, closing.last().pixels, density.density))
        } catch (error: Throwable) {
            problems += "$route: ${error.message}"
        }
        if (problems.isNotEmpty()) {
            val file = File(output, "${route.name.lowercase()}.txt").apply {
                parentFile.mkdirs()
                writeText(problems.joinToString("\n", postfix = "\n") + trace)
            }
            fail(problems.joinToString("\n") + "\ntrace=${file.canonicalPath}")
        }
    }

    private fun ComposeUiTest.mountCard(owner: AccountId, firstHome: Boolean, seen: Boolean?): Rect {
        val clock = DemoClock()
        val original = if (firstHome) firstHomeModel(DEMO_START) else sampleModel(DEMO_START)
        val model = original.mapElements { element ->
            val photo = element.photo ?: element.clip?.let { Photo(media_id = it.media_id, key = it.key, posted_at = it.posted_at) }
            element.copy(clip = null, photo = photo?.patternSized()?.copy(expires_at = (DEMO_START + 23.hours).toWire()))
        }
        val state = closing(RoomsState(SampleAgent(clock, model), clock, awaitedJoin = AwaitedJoin()))
        val room = checkNotNull(roomUi(model, Sample.friends, DEMO_START))
        val person = room.cards.filterIsInstance<PersonUi>().single { it.account == owner }
        val posts = person.card.posts.sortedBy { it.postedAt }
        check(posts.size <= Colors.size) { "${posts.size} posts for ${Colors.size} marker colours" }
        markers = Colors.take(posts.size)
        posts.forEachIndexed { index, post -> state.media.lend(post.postId, pattern(post.postId, markers[index]).absolutePath) }
        val seenMedia = when (seen) {
            true -> MemorySeenMedia(posts.associate { it.postId to DEMO_START + 23.hours })
            false -> MemorySeenMedia()
            null -> null
        }
        val scroll = ScrollState(0)
        mainClock.autoAdvance = false
        setContent {
            val runner = rememberRunner(rememberCoroutineScope())
            TileTime(DEMO_START, LocalRunner provides runner, LocalSeenMedia provides seenMedia) {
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
        mainClock.advanceTimeBy(SETTLE_MS)
        if (seen == null) return onNodeWithTag(FRESH_PILL_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        onNodeWithText(person.card.name.value).performTouchInput { click() }
        mainClock.advanceTimeBy(SETTLE_MS)
        val photo = onAllNodesWithContentDescription(PHOTO).fetchSemanticsNodes().first().boundsInRoot
        runOnIdle { runBlocking { scroll.scrollTo((photo.top - 150).toInt().coerceAtLeast(0)) } }
        mainClock.advanceTimeBy(SETTLE_MS / 2)
        return onAllNodesWithContentDescription(PHOTO).fetchSemanticsNodes().first().boundsInRoot
    }

    private fun ComposeUiTest.mountPosts(): Rect {
        val clock = DemoClock()
        val base = sampleModel(clock.now()).mapElements { it.copy(photo = it.photo?.patternSized()) }
        val photos = base.media.items.values.flatten().map { it.ref }.filter { it.kind == Kind.KIND_PHOTO }.distinctBy { it.id }
        check(photos.size <= Colors.size) { "${photos.size} photos for ${Colors.size} marker colours" }
        markers = Colors.take(photos.size)
        val files: Map<MediaId, String> = photos.withIndex().associate { (index, ref) -> ref.id to pattern(ref.id.bytes.hex(), markers[index]).absolutePath }
        val sample = SampleAgent(clock, base.copy(media = base.media.copy(files = base.media.files + files)))
        val agent = object : Agent by sample {
            override suspend fun openMedia(item: MediaRef): MediaBytes =
                files[item.id]?.let { MediaBytes(Buffer().apply { write(File(it).readBytes()) }) } ?: sample.openMedia(item)
        }
        setContent {
            MaterialTheme(lightColorScheme()) {
                val scope = rememberCoroutineScope()
                val post = remember { closing(PostState(agent, Sample.friends, clock, null)) }
                val outbox = remember { closing(OutboxState(agent)) }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(now, LocalRunner provides rememberRunner(scope), LocalMinute provides rememberMinute(now)) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                        MediaScreenLayout(Modifier.fillMaxSize()) {
                            screen = checkNotNull(LocalMediaScreen.current)
                            PostLayer(post, outbox, null, BarePlatform(), desktop = false)
                        }
                    }
                }
                posts = post
            }
        }
        onNodeWithContentDescription(FAB_LABEL).performClick()
        waitForIdle()
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(SETTLE_MS)
        val shown = onRoot().captureToImage().toPixelMap()
        return onAllNodesWithTag(POST_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
            .firstOrNull { thumb -> markers.any { shown.picture(it, within = thumb).ink > 0 } } ?: fail("no strip thumbnail shows a marker photo")
    }

    private lateinit var posts: PostState

    private fun ComposeUiTest.mountTileless(): Rect {
        markers = Colors.take(1)
        val item = photoOf("tileless", DEMO_START + 23.hours).copy(width = 240, height = 180)
            .toShot(pattern("tileless", markers.single()).absolutePath)
        val origin = Rect(Offset(PhoneWindow.width / 2, PhoneWindow.height / 2), TILELESS_ORIGIN_DP * density.density)
        mainClock.autoAdvance = false
        setContent {
            TileTime(DEMO_START) {
                MaterialTheme(lightColorScheme()) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                        MediaScreenLayout {
                            screen = checkNotNull(LocalMediaScreen.current)
                            if (tilelessOpen.value) {
                                HostedViewer(TileSeries(listOf(item), setOf(item.id)), 0, origin, {}, { tilelessOpen.value = false })
                            }
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        return origin
    }

    private fun ComposeUiTest.record(leg: String, frames: Int): List<LandingShot> {
        val shots = mutableListOf<LandingShot>()
        repeat(frames + 1) {
            if (it > 0) mainClock.advanceTimeBy(FRAME_MS)
            val image = onRoot().captureToImage()
            dump(image)
            shots +=
                LandingShot(
                    screen.flying,
                    image.toPixelMap().without(viewerStrip()),
                )
        }
        trace.appendLine("$leg:")
        return shots
    }

    private var dumpRoute = ""
    private var dumpIndex = 0

    private fun dump(image: ImageBitmap) {
        val root = (System.getProperty("LANDING_DUMP_DIR") ?: System.getenv("LANDING_DUMP_DIR"))?.takeIf { it.isNotEmpty() } ?: return
        val file = File(root, "$dumpRoute/${"%04d".format(dumpIndex++)}.png").apply { parentFile.mkdirs() }
        Image.makeFromBitmap(image.asSkiaBitmap()).use { file.writeBytes(checkNotNull(it.encodeToData(EncodedImageFormat.PNG)).bytes) }
    }

    private fun leg(
        route: Route,
        kind: LegKind,
        shots: List<LandingShot>,
        marker: Color,
        destination: Rect?,
        landing: Float,
        rests: LandingRests,
    ): List<String> {
        val name = kind.name.lowercase()
        return landingProblems(
            "$route $name",
            kind,
            tileless = route == Route.TILELESS,
            shots,
            marker,
            destination,
            landing,
            rests,
            trace,
        ) { pixels, frame -> save(pixels, "${route.name.lowercase()}-$name-$frame") }
    }

    private fun save(pixels: PixelMap, name: String) {
        output.mkdirs()
        Surface.makeRasterN32Premul(pixels.width, pixels.height).use { surface ->
            Paint().use { paint ->
                for (y in 0 until pixels.height) {
                    for (x in 0 until pixels.width) {
                        paint.color = pixels[x, y].toArgb()
                        surface.canvas.drawRect(SkiaRect.makeXYWH(x.toFloat(), y.toFloat(), 1f, 1f), paint)
                    }
                }
            }
            surface.makeImageSnapshot().use { File(output, "$name.png").writeBytes(checkNotNull(it.encodeToData(EncodedImageFormat.PNG)).bytes) }
        }
    }

    private fun AppModel.mapElements(transform: (Element) -> Element): AppModel = copy(
        cards = cards.mapValues { (_, cards) ->
            cards.mapValues { (_, member) ->
                member.copy(elements = member.elements.mapValues { (_, elements) -> elements.mapValues { (_, element) -> transform(element) } })
            }
        },
    )

    private fun Photo.patternSized(): Photo = copy(width = PATTERN_WIDTH, height = PATTERN_HEIGHT)

    private fun pattern(name: String, color: Color): File = File(patterns, "$name.png").apply {
        Surface.makeRasterN32Premul(PATTERN_WIDTH, PATTERN_HEIGHT).use { surface ->
            surface.canvas.clear(color.toArgb())
            Paint().use { paint ->
                paint.color = Color(0xFF343434).toArgb()
                for (i in 1..4) surface.canvas.drawRect(SkiaRect.makeXYWH(i * 40f + 5, 25f, 8f, 25f), paint)
                paint.color = Color.White.toArgb()
                surface.canvas.drawRect(SkiaRect.makeXYWH(100f, 125f, 40f, 15f), paint)
            }
            surface.makeImageSnapshot().use { image -> writeBytes(checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes) }
        }
    }

    private companion object {
        val Colors = listOf(Color(0xFFEF1165), Color(0xFF17DC53), Color(0xFF3921ED), Color(0xFFEF9A11), Color(0xFF11C4EF), Color(0xFFC611EF), Color(0xFF7A11EF))
        const val PATTERN_WIDTH = 240
        const val PATTERN_HEIGHT = 180
        const val TILELESS_ORIGIN_DP = 8f
        const val OPEN_FRAMES = 65
        const val CLOSE_FRAMES = 80
        const val FRAME_MS = 16L
        const val SETTLE_MS = 1200L
        const val CLOSE = "Close"
        const val PHOTO = "Photo"
        const val FAB_LABEL = "Photos and clips"
    }
}
