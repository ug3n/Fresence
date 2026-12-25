@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.tile

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaScreenLayout
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.ColdCache
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.rooms.FRESH_PILL_TAG
import app.fresence.ui.rooms.MediaFiles
import app.fresence.ui.rooms.RoomCards
import app.fresence.ui.rooms.roomUi
import app.fresence.uikit.FrameTrace
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.traceFrames
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail
import org.jetbrains.skia.Rect as SkiaRect

@OptIn(ExperimentalTestApi::class)
class ColdCacheTest {
    private val cold = ColdCache()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val dir = File("../../../unsynced/check/cold-cache")

    private class Rig(val files: MediaFiles, val posts: Map<String, File>, val scroll: ScrollState, val screen: () -> MediaScreen?) {
        fun arrive() = posts.forEach { (post, file) -> files.lend(post, file.absolutePath) }
    }

    @BeforeTest
    fun emptyCache() = cold.install()

    @AfterTest
    fun release() {
        scope.cancel()
        cold.release()
    }

    @Test
    fun aRoomListOpeningWithNoCachedPhotosKeepsItsCardsStillWhenTheImagesArrive() = coldTest {
        val rig = mount(onlyOwn = false, arrived = false)
        val pills = { onAllNodesWithTag(FRESH_PILL_TAG, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false) }
        check(pills().size >= 2) { "the sample room has ${pills().size} cards with a fresh pill" }
        val last = FloatArray(PROBED_PILLS)
        val probes = (0 until PROBED_PILLS).associate { i ->
            "pill $i top" to {
                pills().getOrNull(i)?.let { last[i] = it.boundsInRoot.top / density.density }
                last[i]
            }
        } + ("scroll length" to { rig.scroll.maxValue / density.density })
        val trace = traceFrames(ARRIVE_FRAMES + SETTLE_FRAMES, probes = probes) { frame -> step(rig, frame) }
        probes.keys.forEach { trace.assertContinuousValue(it) }
    }

    @Test
    fun aPhotoTileOpeningColdDrawsNoBlackFrameAndNoBlink() = coldTest {
        val rig = mount(onlyOwn = true, arrived = false)
        repeat(MOUNT_FRAMES) { mainClock.advanceTimeByFrame() }
        val trace = traceFrames(ARRIVE_FRAMES + SETTLE_FRAMES, pixels = true) { frame -> step(rig, frame) }
        val tile = onAllNodesWithContentDescription("Photo").fetchSemanticsNodes().first().boundsInRoot
        trace.save("photo-tile")
        trace.assertNoBlackFrame("photo tile", tile)
        trace.assertNoBlink("photo tile", tile)
        trace.assertNoPop("photo tile", tile)
    }

    @Test
    fun aViewerOpenedFromAColdTileShowsNoEmptyFrameBeforeItsPhoto() = coldTest {
        val rig = mount(onlyOwn = true, arrived = true)
        repeat(OPEN_AT) {
            mainClock.advanceTimeByFrame()
            step(rig, it)
        }
        val tile = onAllNodesWithContentDescription("Photo").fetchSemanticsNodes().first().boundsInRoot
        onRoot().performTouchInput { click(tile.center) }
        val trace = traceFrames(
            OPEN_FRAMES,
            pixels = true,
            probes = mapOf(
                "up" to {
                    if (rig.screen()?.opened?.isNotEmpty() ==
                        true
                    ) {
                        1f
                    } else {
                        0f
                    }
                },
            ),
        ) { frame -> step(rig, OPEN_AT + frame) }
        trace.save("viewer-open")
        val up = trace.series.getValue("up").indexOfFirst { it > 0f }
        assertTrue(up >= 0, "the viewer never opened")
        val centre = Rect(
            trace.size.first / 2f - CENTRE_PX,
            trace.size.second / 2f - CENTRE_PX,
            trace.size.first / 2f + CENTRE_PX,
            trace.size.second / 2f + CENTRE_PX,
        )
        trace.assertNoBlackFrame("viewer centre", centre, from = up)
        trace.assertNoBlink("viewer centre", centre, window = up until trace.images.size)
    }

    private fun coldTest(block: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest(PhoneWindow) { block() }

    private fun ComposeUiTest.step(rig: Rig, frame: Int) {
        if (frame == ARRIVE_FRAMES) rig.arrive()
        cold.frames.value += 1
    }

    private fun ComposeUiTest.mount(onlyOwn: Boolean, arrived: Boolean): Rig {
        val clock = DemoClock()
        val source = sampleModel(DEMO_START)
        val agent = SampleAgent(clock, source.copy(media = source.media.copy(items = emptyMap())))
        val everyone = checkNotNull(roomUi(agent.model.value, Sample.friends, DEMO_START))
        val room = if (onlyOwn) everyone.copy(cards = everyone.cards.filter { it is PersonUi && it.me }) else everyone
        val photos = room.cards.filterIsInstance<PersonUi>().flatMap { it.card.posts }.filter { it.element.photo != null }
        val files = photos.mapIndexed { i, post -> post.postId to pattern(File(dir, "${post.postId}.jpg"), Palette[i % Palette.size]) }.toMap()
        val media = MediaFiles(agent, scope)
        val scroll = ScrollState(0)
        var screen: MediaScreen? = null
        val rig = Rig(media, files, scroll) { screen }
        if (arrived) rig.arrive()
        val seen = MemorySeenMedia()
        mainClock.autoAdvance = false
        setContent {
            val runner = rememberRunner(rememberCoroutineScope())
            TileTime(DEMO_START, LocalRunner provides runner, LocalSeenMedia provides seen) {
                MaterialTheme(lightColorScheme()) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                        MediaScreenLayout {
                            screen = LocalMediaScreen.current
                            RoomCards(room, onUpdate = {}, onLeave = {}, scroll = scroll, media = media)
                        }
                    }
                }
            }
        }
        return rig
    }

    private fun pattern(file: File, color: Color): File {
        file.parentFile.mkdirs()
        Surface.makeRasterN32Premul(PHOTO_WIDTH, PHOTO_HEIGHT).use { surface ->
            surface.canvas.clear(color.toArgb())
            Paint().use { paint ->
                paint.color = Color(0xFF343434).toArgb()
                for (i in 0..5) surface.canvas.drawRect(SkiaRect.makeXYWH(i * 40f + 5, 25f, 8f, 25f), paint)
            }
            surface.makeImageSnapshot().use { image -> file.writeBytes(checkNotNull(image.encodeToData(EncodedImageFormat.JPEG)).bytes) }
        }
        return file
    }

    private fun FrameTrace.save(name: String) {
        val width = size.first
        val height = size.second
        val shown = images.filterIndexed { i, _ -> i % STRIP_EVERY == 0 }.take(STRIP_MAX)
        Surface.makeRasterN32Premul(width * shown.size, height).use { surface ->
            shown.forEachIndexed { i, pixels -> surface.canvas.drawImage(pixels.toSkia(), (i * width).toFloat(), 0f) }
            File(dir, "$name.png").writeBytes(checkNotNull(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)).bytes)
        }
    }

    private fun PixelMap.toSkia(): org.jetbrains.skia.Image {
        val bytes = ByteArray(width * height * 4)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val argb = this[x, y].toArgb()
                val at = (y * width + x) * 4
                bytes[at] = argb.toByte()
                bytes[at + 1] = (argb shr 8).toByte()
                bytes[at + 2] = (argb shr 16).toByte()
                bytes[at + 3] = (argb shr 24).toByte()
            }
        }
        return org.jetbrains.skia.Image.makeRaster(org.jetbrains.skia.ImageInfo.makeN32Premul(width, height), bytes, width * 4)
    }

    private fun FrameTrace.assertNoBlackFrame(name: String, region: Rect, from: Int = 0) {
        val black = (from until images.size).filter { images[it].meanLuminance(region) < BLACK_LUMINANCE }
        if (black.isNotEmpty()) fail("$name drew a black frame at frames $black; luminance per frame ${images.map { "%.2f".format(it.meanLuminance(region)) }}")
    }

    private fun PixelMap.meanLuminance(region: Rect): Float {
        var sum = 0f
        var count = 0
        for (y in region.top.toInt().coerceAtLeast(0) until region.bottom.toInt().coerceAtMost(height)) {
            for (x in region.left.toInt().coerceAtLeast(0) until region.right.toInt().coerceAtMost(width)) {
                sum += this[x, y].luminance()
                count++
            }
        }
        return if (count == 0) 1f else sum / count
    }

    private companion object {
        val Palette = listOf(Color(0xFFE8731A), Color(0xFF1AA3B8), Color(0xFF8E3FD1), Color(0xFF3FA34D))
        const val PHOTO_WIDTH = 240
        const val PHOTO_HEIGHT = 180
        const val ARRIVE_FRAMES = 10
        const val SETTLE_FRAMES = 50
        const val PROBED_PILLS = 3
        const val OPEN_AT = 3
        const val MOUNT_FRAMES = 3
        const val OPEN_FRAMES = 60
        const val CENTRE_PX = 20
        const val BLACK_LUMINANCE = 0.08f
        const val STRIP_EVERY = 4
        const val STRIP_MAX = 12
    }
}
