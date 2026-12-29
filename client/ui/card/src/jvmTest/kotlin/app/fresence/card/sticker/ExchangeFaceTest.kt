package app.fresence.card.sticker

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.model.STICKER_MAX_BYTES
import fresence.content.v1.Paper
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SIDE = 250
private const val STEPS = 20

class ExchangeFaceTest {
    private val sender = solid(Color.Red)
    private val friend = solid(Color.Blue)

    @Test
    fun anUnansweredExchangeShowsNoPhotoToOthers() {
        assertEquals(listOf(false, false), shown(ExchangeFace()))
    }

    @Test
    fun theSenderSeesTheirOwnPhotoAndNotYetTheFriends() {
        assertEquals(listOf(true, false), shown(ExchangeFace(sender = sender)))
    }

    @Test
    fun anOpenedExchangeShowsBothPhotos() {
        assertEquals(listOf(true, true), shown(ExchangeFace(sender, friend)))
    }

    @Test
    fun noEmptyFrameShowsBetweenTheCoverAndThePhoto() {
        var open by mutableFloatStateOf(0f)
        val art = StickerArt(Paper.PAPER_YELLOW, emptyList(), exchange = ExchangeFace(sender, friend))
        val scene = ImageComposeScene(SIDE, SIDE, Density(1f)) {
            MaterialTheme { StickerPaper(art, Modifier.size(SIDE.dp), shadowed = false, drawn = { open }) }
        }
        try {
            fun frame() = scene.render().toComposeImageBitmap().toPixelMap()
            val closed = frame()
            val paper = closed[(SIDE * 0.09f).toInt(), SIDE / 2]
            val panes = listOf(ExchangeSenderPane, ExchangeFriendPane).flatMap { pane ->
                (0 until SIDE).flatMap { x -> (0 until SIDE).map { y -> x to y } }
                    .filter { (x, y) -> pane.deflate(pane.width * 0.25f).contains(Offset(x / SIDE.toFloat(), y / SIDE.toFloat())) }
            }
            var shown = 0
            for (step in 1..STEPS) {
                open = step / STEPS.toFloat()
                val pixels = frame()
                assertEquals(0, panes.count { (x, y) -> pixels[x, y] == paper }, "paper shows through a pane at $open")
                val photo = panes.count { (x, y) -> pixels[x, y] == Color.Red || pixels[x, y] == Color.Blue }
                assertTrue(photo >= shown, "the photo went back under its cover at $open")
                shown = photo
            }
            assertEquals(panes.size, shown)
        } finally {
            scene.close()
        }
    }

    @Test
    fun theSendersOwnPhotoIsNeverCovered() {
        val art = StickerArt(Paper.PAPER_YELLOW, emptyList(), exchange = ExchangeFace(sender, friend, mine = true))
        assertEquals(listOf(true, false), shown(art, open = 0f))
    }

    @Test
    fun theAskedViewersOwnPhotoIsNeverCovered() {
        fun covered(face: ExchangeFace) = shown(StickerArt(Paper.PAPER_YELLOW, emptyList(), exchange = face), open = 0f)
        assertEquals(listOf(false, true), covered(ExchangeFace(friend = friend, asked = true)))
        assertEquals(listOf(false, true), covered(ExchangeFace(sender, friend, asked = true)))
    }

    @Test
    fun theLongestQuestionStaysInItsLobe() {
        val longest = listOf("Что сейчас видно у тебя за окном? ", "What can you see outside your window right now? ")
            .map { it.repeat(STICKER_MAX_BYTES / it.encodeToByteArray().size) }
        val laid = mutableListOf<TextLayoutResult>()
        val scene = ImageComposeScene(SIDE, SIDE, Density(1f, fontScale = 2f)) {
            val measurer = rememberTextMeasurer()
            laid.clear()
            longest.forEach { laid += exchangeQuestion(measurer, FontFamily.Default, it) }
        }
        try {
            scene.render()
        } finally {
            scene.close()
        }
        assertEquals(longest.size, laid.size)
        laid.forEach { layout ->
            assertTrue(layout.size.height <= EXCHANGE_QUESTION_HEIGHT * 1000, "the question is ${layout.size.height} high")
            assertTrue(layout.size.width <= EXCHANGE_QUESTION_WIDTH * 1000, "the question is ${layout.size.width} wide")
        }
    }

    @Test
    fun aQuestionStopsTakingLettersOnceItsLobeIsFull() {
        var lobe: QuestionLobe? = null
        val scene = ImageComposeScene(SIDE, SIDE, Density(1f, fontScale = 2f)) { lobe = rememberQuestionLobe() }
        try {
            scene.render()
            val holds = checkNotNull(lobe)
            for (sentence in listOf("что сейчас видно у тебя за окном? ", "what is outside the window right now? ")) {
                assertTrue(holds.holds(sentence), "the lobe refuses \"$sentence\"")
                val typed = sentence.repeat(STICKER_MAX_BYTES / sentence.encodeToByteArray().size)
                val full = (1..typed.length).first { !holds.holds(typed.take(it)) }
                assertTrue((full..typed.length step 50).none { holds.holds(typed.take(it)) }, "the lobe takes letters again past $full")
            }
        } finally {
            scene.close()
        }
    }

    // The pane centres carry the cover glyphs, so the sample sits to their side.
    private fun shown(face: ExchangeFace): List<Boolean> = shown(StickerArt(Paper.PAPER_YELLOW, emptyList(), exchange = face), open = 1f)

    private fun shown(art: StickerArt, open: Float): List<Boolean> {
        val scene = ImageComposeScene(SIDE, SIDE, Density(1f)) {
            MaterialTheme { StickerPaper(art, Modifier.size(SIDE.dp), shadowed = false, drawn = { open }) }
        }
        val pixels = try {
            scene.render().toComposeImageBitmap().toPixelMap()
        } finally {
            scene.close()
        }
        return listOf(ExchangeSenderPane to Color.Red, ExchangeFriendPane to Color.Blue).map { (pane, photo) ->
            pixels[((pane.center.x + pane.width * 0.3f) * SIDE).toInt(), (pane.center.y * SIDE).toInt()] == photo
        }
    }

    private fun solid(color: Color): ImageBitmap {
        val image = ImageBitmap(64, 48)
        Canvas(image).drawRect(Rect(Offset.Zero, Size(64f, 48f)), Paint().apply { this.color = color })
        return image
    }
}
