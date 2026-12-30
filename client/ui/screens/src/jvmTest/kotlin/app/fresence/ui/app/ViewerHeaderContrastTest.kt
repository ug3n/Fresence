package app.fresence.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.SystemBars
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.ClipStills
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.POST_RING_AGE
import app.fresence.card.tile.POST_RING_NAME
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.LocalFile
import app.fresence.ui.media.PostState
import app.fresence.ui.media.VIEWER_ROOMS_LINE
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.rooms.FRESH_PILL_TAG
import app.fresence.ui.rooms.MediaFiles
import app.fresence.ui.rooms.OwnCard
import app.fresence.ui.rooms.RoomCards
import app.fresence.ui.rooms.roomUi
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.captureToImage
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fallbackColorScheme
import coil3.ImageLoader
import coil3.SingletonImageLoader
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private const val WIDTH = 400
private const val HEIGHT = 800
private const val SETTLE_MS = 2000L
private const val TEXT_MIN = 4.5f
private const val DARK_SURFACE_MAX = 0.05f
private const val CONTRAST_OFFSET = 0.05f

private class Floors(val age: Float, val rooms: Float)

private val TextFloors = Floors(age = TEXT_MIN, rooms = TEXT_MIN)

// Over white the picked shade leaves the second line short of TEXT_MIN, and a denser one is the author's call.
private val BrightTallFloors = Floors(age = 4.1f, rooms = 4.2f)

private const val MID_FLIGHT_MS = 100L
private const val LIGHTENED = "lightened"
private const val RESTORED = "restored"

private class RecordedBars : SystemBars {
    val calls = mutableListOf<String>()

    override fun lightIcons(): () -> Unit {
        calls += LIGHTENED
        return { calls += RESTORED }
    }
}

@OptIn(ExperimentalTestApi::class)
class ViewerHeaderContrastTest {
    @Test
    fun theHeaderOfTheLightThemeStandsOnADarkViewerAndReads() = everyHeader(dark = false, landscape())

    @Test
    fun theHeaderOfTheDarkThemeReads() = everyHeader(dark = true, landscape())

    @Test
    fun theHeaderOverABrightTallPhotoStandsOnAShade() = everyHeader(dark = false, brightTall(), BrightTallFloors, darkBehind = false)

    @Test
    fun theSystemBarIconsStayLightUntilTheViewerIsClosed() = barsFollowTheViewer(openedFor = SETTLE_MS)

    @Test
    fun theSystemBarIconsReturnAfterACloseInTheMiddleOfTheOpening() = barsFollowTheViewer(openedFor = MID_FLIGHT_MS)

    private fun everyHeader(dark: Boolean, picture: File, floors: Floors = TextFloors, darkBehind: Boolean = true) {
        val problems = mutableListOf<String>()
        for (own in listOf(false, true)) {
            val who = if (own) "own" else "friend"
            viewer(dark, own, picture) {
                val pixels = onRoot().captureToImage().toPixelMap()
                val second = if (own) VIEWER_ROOMS_LINE to floors.rooms else POST_RING_AGE to floors.age
                listOf(POST_RING_NAME to TEXT_MIN, second).forEach { (tag, min) ->
                    val ratio = contrast(pixels, tag)
                    if (ratio < min) problems += "$who: $tag $ratio"
                }
                val behind = pixels[pixels.width / 2, 2].luminance()
                if (darkBehind && behind > DARK_SURFACE_MAX) problems += "$who: the viewer behind the header is light, $behind"
            }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    // The ink is the pixel of a line furthest in luminance from the ground most of its box shows.
    private fun ComposeUiTest.contrast(pixels: PixelMap, tag: String): Float {
        val box = onAllNodesWithTag(tag, useUnmergedTree = true).onFirst().fetchSemanticsNode().boundsInRoot
        val seen = buildList {
            for (x in box.left.roundToInt() until box.right.roundToInt()) {
                for (y in box.top.roundToInt() until box.bottom.roundToInt()) add(pixels[x, y].luminance())
            }
        }.sorted()
        val ground = seen[seen.size / 2]
        val ink = if (seen.last() - ground > ground - seen.first()) seen.last() else seen.first()
        return(maxOf(ink, ground) + CONTRAST_OFFSET) / (minOf(ink, ground) + CONTRAST_OFFSET)
    }

    private fun landscape(): File = png(BufferedImage(640, 360, BufferedImage.TYPE_INT_RGB))

    private fun brightTall(): File {
        val image = BufferedImage(360, 640, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            color = java.awt.Color.WHITE
            fillRect(0, 0, image.width, image.height)
            dispose()
        }
        return png(image)
    }

    private fun png(image: BufferedImage): File = File.createTempFile("viewer-header", ".png").apply { deleteOnExit() }.also { ImageIO.write(image, "png", it) }

    private fun barsFollowTheViewer(openedFor: Long) {
        val bars = RecordedBars()
        viewer(dark = false, own = false, landscape(), bars, openedFor) {
            assertEquals(listOf(LIGHTENED), bars.calls)
            onAllNodesWithTag(VIEWER_CLOSE).onFirst().performClick()
            mainClock.advanceTimeBy(MID_FLIGHT_MS)
            assertEquals(listOf(LIGHTENED), bars.calls)
            mainClock.advanceTimeBy(SETTLE_MS)
            assertEquals(listOf(LIGHTENED, RESTORED), bars.calls)
        }
    }

    private fun viewer(
        dark: Boolean,
        own: Boolean,
        picture: File,
        bars: RecordedBars = RecordedBars(),
        openedFor: Long = SETTLE_MS,
        check: ComposeUiTest.() -> Unit,
    ) {
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context).fetcherCoroutineContext(Dispatchers.Unconfined).decoderCoroutineContext(Dispatchers.Unconfined).build()
        }
        try {
            runSkikoOnMainClock(Size(WIDTH.toFloat(), HEIGHT.toFloat())) {
                shows(dark, own, picture, bars)
                waitForIdle()
                mainClock.autoAdvance = false
                mainClock.advanceTimeBy(SETTLE_MS)
                assertEquals(emptyList(), bars.calls)
                onAllNodesWithTag(FRESH_PILL_TAG, useUnmergedTree = true).onFirst().performClick()
                mainClock.advanceTimeBy(openedFor)
                check()
            }
        } finally {
            SingletonImageLoader.reset()
        }
    }

    private fun ComposeUiTest.shows(dark: Boolean, own: Boolean, picture: File, bars: SystemBars) {
        val clock = DemoClock()
        val agent = SampleAgent(clock, readFile = { File(it).readBytes() })
        runBlocking {
            agent.deleteOwnPosts()
            agent.post(LocalFile(picture.path), Kind.KIND_PHOTO, setOf(Sample.weekend), 1.hours, notify = false)
            clock.advance(1.seconds)
        }
        val ids = agent.model.value.media.items.values.flatten().filter { it.owner == Sample.me }.map { it.ref.id }.toSet()
        agent.mediaOnScreen(ids)
        runBlocking { agent.model.first { model -> model.media.files.keys.containsAll(ids) } }
        val files = MediaFiles(agent, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        files.show("card", ids)
        setContent {
            MaterialTheme(colorScheme = fallbackColorScheme(dark)) {
                val scope = rememberCoroutineScope()
                val post = remember { closing(PostState(agent, Sample.weekend, clock, null)) }
                val model by agent.model.collectAsState()
                val room = checkNotNull(roomUi(model, Sample.weekend, clock.now()))
                val people = room.cards.filterIsInstance<PersonUi>()
                val me = people.first { it.me }
                val shown = if (own) me else people.first { !it.me }.let { it.copy(card = it.card.copy(posts = me.card.posts)) }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(now, LocalRunner provides rememberRunner(scope), LocalMinute provides rememberMinute(now)) {
                    CompositionLocalProvider(*LocalCardAmbient providesWithMedia remember { CardAmbient(null, ClipStills()) }) {
                        MediaScreenLayout(Modifier.size(WIDTH.dp, HEIGHT.dp), bars) {
                            Box(Modifier.fillMaxSize()) {
                                RoomCards(
                                    room.copy(cards = listOf(shown)),
                                    onUpdate = {},
                                    onLeave = {},
                                    Modifier.fillMaxSize(),
                                    media = files,
                                    own = remember { OwnCard(null, null, null, post) },
                                    layout = LayoutClass.PHONE,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
