package app.fresence.desktop.snapshot

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.tile.AnimatedDecoder
import app.fresence.demo.DEMO_START
import app.fresence.desktop.renderImageLoader
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.SampleImages
import app.fresence.ui.onboarding.sample.sampleModel
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import fresence.content.v1.ImageTile
import fresence.content.v1.Place
import org.junit.Rule
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.stream.FileImageOutputStream
import kotlin.test.Test

private const val SCENE_WIDTH = 360
private const val SCENE_HEIGHT = 300
private const val GIF_SIDE = 96
private val GifFrames = listOf(Color(0xE91E63), Color(0x3F51B5), Color(0x4CAF50))

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class PictureSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    private val maya = sampleModel(DEMO_START).cards.getValue(Sample.friends).getValue(Sample.maya).let {
        resolveCard(it.card, setOf(Sample.mayaLaptop, Sample.mayaPhone), it.elements, DEMO_START)
    }

    private fun view(match: (WidgetView) -> Boolean, col: Int, url: String? = null): WidgetView {
        val found = maya.detail.first(match)
        val placed = found.widget.copy(place = Place(col = col, row = 0, cols = 2, rows = 2))
        return found.copy(widget = if (url == null) placed else placed.copy(image = ImageTile(url = url)))
    }

    private fun WidgetView.withoutClips(): WidgetView {
        val shown = state as? WidgetState.Shown ?: return this
        return copy(state = shown.copy(elements = shown.elements.filterValues { it.element.clip == null }))
    }

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-with-members")
    fun photoAndImageTiles() = grid(
        listOf(view({ it.widget.photos != null }, 0).withoutClips(), view({ it.widget.image != null }, 2)),
        photoFile = SampleImages.cat.uri,
    )

    @Test
    @Snapshot("client-rooms-home#home-shows-the-current-room/room-with-members")
    fun gifTile() {
        SingletonImageLoader.setUnsafe { renderImageLoader(it) { add(AnimatedDecoder.Factory()) } }
        val gif = File.createTempFile("snapshot", ".gif").apply { deleteOnExit() }.also(::writeGif)
        val image = view({ it.widget.image != null }, 1, url = gif.toURI().toString())
        grid(listOf(image), photoFile = null, motion = false)
    }

    private fun grid(views: List<WidgetView>, photoFile: String?, motion: Boolean = true) =
        rule.screen(SCENE_WIDTH, SCENE_HEIGHT, dark = true, make = {}, check = TextsLaidOut) {
            CompositionLocalProvider(LocalTileMotion provides motion) {
                CardGrid(views, GridKind.DETAIL, photoFile, null, Modifier.padding(12.dp))
            }
        }

    private fun writeGif(file: File) {
        val writer = ImageIO.getImageWritersByFormatName("gif").next()
        FileImageOutputStream(file).use { out ->
            writer.output = out
            writer.prepareWriteSequence(null)
            GifFrames.forEach { color ->
                val frame = BufferedImage(GIF_SIDE, GIF_SIDE, BufferedImage.TYPE_INT_RGB)
                frame.createGraphics().apply {
                    this.color = color
                    fillRect(0, 0, GIF_SIDE, GIF_SIDE)
                    this.color = Color.WHITE
                    fillOval(GIF_SIDE / 4, GIF_SIDE / 4, GIF_SIDE / 2, GIF_SIDE / 2)
                    dispose()
                }
                writer.writeToSequence(IIOImage(frame, null, null), null)
            }
            writer.endWriteSequence()
        }
    }
}
