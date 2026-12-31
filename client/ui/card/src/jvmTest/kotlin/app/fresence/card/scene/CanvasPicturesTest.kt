package app.fresence.card.scene

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import coil3.disk.DiskCache
import fresence.content.v1.CanvasFill
import fresence.content.v1.CanvasOp
import fresence.content.v1.CanvasPaint
import fresence.content.v1.Outline
import fresence.content.v1.SceneCanvas
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toOkioPath
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val SIDE = 20f
private const val SQUARE_BYTES = 20 * 20 * 4

class CanvasPicturesTest {
    private val directory = createTempDirectory("canvas-pictures").toFile()
    private val disk = DiskCache.Builder().directory(directory.toOkioPath()).build()
    private var replays = 0
    private val counting = CanvasReplayer { drawing, colors ->
        replays++
        SkiaCanvasReplayer.replay(drawing, colors)
    }
    private val outlines = listOf(Outline(verbs = "MLLLZ", steps = listOf(0, 0, 100, 0, 0, 100, -100, 0)))

    @AfterTest
    fun delete() {
        disk.shutdown()
        directory.deleteRecursively()
    }

    private fun square(color: String) = SceneCanvas(
        w = SIDE,
        h = SIDE,
        ops = listOf(CanvasOp(fill = CanvasFill(outline = 0, paint = CanvasPaint(color = color)))),
    )

    private fun key(color: String = "primary", scale: Float = 1f, dark: Boolean = false, build: String = "1") =
        CanvasKey(square(color), outlines, if (dark) darkColorScheme() else lightColorScheme(), scale, build)

    private fun CanvasPictures.drawn(key: CanvasKey): ImageBitmap = runBlocking { assertIs<CanvasPicture.Drawn>(picture(key)).image }

    private fun ImageBitmap.corner() = toPixelMap()[1, 1]

    @Test
    fun aSecondRequestReplaysNothing() {
        val pictures = CanvasPictures(counting, disk)
        val first = pictures.drawn(key())
        pictures.drawn(key())
        assertEquals(1, replays)

        val later = CanvasPictures(counting, disk).drawn(key())
        assertEquals(1, replays)
        assertEquals(first.corner(), later.corner())
    }

    @Test
    fun otherContentSizeThemeOrBuildIsReplayed() {
        val pictures = CanvasPictures(counting, disk)
        listOf(key(), key(color = "error"), key(scale = 2f), key(dark = true), key(build = "2")).forEach { pictures.drawn(it) }
        assertEquals(5, replays)
    }

    @Test
    fun overTheBoundThePictureAskedForLongestAgoLeaves() {
        val pictures = CanvasPictures(counting, disk = null, limit = 2 * SQUARE_BYTES)
        val (first, second, third) = listOf("#f00", "#0f0", "#00f").map { key(color = it) }
        pictures.drawn(first)
        pictures.drawn(second)
        pictures.drawn(first)
        pictures.drawn(third)
        assertEquals(3, replays)

        pictures.drawn(first)
        pictures.drawn(third)
        assertEquals(3, replays)
        pictures.drawn(second)
        assertEquals(4, replays)
    }

    @Test
    fun aPictureLookedUpForAPainterIsHeldAtOnce() {
        val pictures = CanvasPictures(counting, disk = null, limit = 2 * SQUARE_BYTES)
        val shown = key(color = "#f00")
        pictures.drawn(shown)
        pictures.join(painter = this, shown.canvas)
        assertNotNull(pictures.kept(shown, painter = this))
        listOf("#0f0", "#00f").forEach { pictures.drawn(key(color = it)) }
        assertNotNull(pictures.kept(shown))
        assertEquals(3, replays)
    }

    @Test
    fun theLargestScaleGoesDownInCoarseStepsWithinTheBound() {
        val limit = 4 * SQUARE_BYTES
        val pictures = CanvasPictures(counting, disk = null, limit = limit)
        val scales = (1..40).map { count ->
            pictures.join(painter = count, square("primary"))
            val key = key(scale = pictures.largestScale)
            assertTrue(count * 2 * key.width * key.height * 4 <= limit, "$count canvases at ${key.scale}")
            key.scale
        }
        assertTrue(scales.distinct().zipWithNext().all { (larger, smaller) -> larger / smaller > 1.18f }, "$scales")
    }

    @Test
    fun aMissingOrCorruptFileIsReplayedAndKeptAgain() {
        val first = CanvasPictures(counting, disk).drawn(key())
        val damages = listOf<(File) -> Unit>(
            { it.delete() },
            { it.writeText("not a picture") },
            { it.writeBytes(it.readBytes().copyOf(it.length().toInt() / 2)) },
        )
        damages.forEachIndexed { round, damage ->
            damage(directory.listFiles().orEmpty().single { it.name.endsWith(".1") })
            val again = CanvasPictures(counting, disk).drawn(key())
            assertEquals(round + 2, replays)
            assertEquals(first.corner(), again.corner())
            CanvasPictures(counting, disk).drawn(key())
            assertEquals(round + 2, replays)
        }
    }

    @Test
    fun aRefusedCanvasIsNotKept() {
        val refused = CanvasKey(SceneCanvas(w = SIDE, h = SIDE, ops = List(1501) { square("primary").ops.single() }), outlines, lightColorScheme(), 1f, "1")
        val pictures = CanvasPictures(counting, disk)
        repeat(2) { runBlocking { assertIs<CanvasPicture.Refused>(pictures.picture(refused)) } }
        assertEquals(emptyList(), directory.listFiles().orEmpty().filter { it.name.endsWith(".1") })
    }
}
