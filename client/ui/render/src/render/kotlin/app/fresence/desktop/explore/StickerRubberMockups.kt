package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import androidx.compose.ui.zIndex
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DEMO_START
import app.fresence.desktop.boundsOf
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.touch
import app.fresence.desktop.useRenderImageLoader
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.toWire
import app.fresence.ui.model.StickerUi
import app.fresence.ui.room.sticker.StickerViewer
import app.fresence.uikit.LocalNow
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import okio.ByteString.Companion.toByteString
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.time.Instant

private const val W = 900
private const val H = 700
private const val K = 1.6f
private const val DOWN_AT = 700
private const val END = 6900
private const val GRAB = 24f

private class Key(val ms: Int, val x: Float, val y: Float)

private val Path = listOf(
    Key(0, 0f, 0f), Key(500, -150f, 110f), Key(900, -290f, 170f), Key(1300, -300f, 230f), Key(1800, 40f, 330f), Key(2300, 260f, 230f),
    Key(2600, 200f, 300f), Key(2900, -60f, 340f), Key(3300, -300f, 260f), Key(3700, -330f, 250f), Key(4300, -40f, 40f), Key(4700, -35f, 35f),
    Key(5200, -260f, 200f), Key(5500, -330f, 250f), Key(5640, -400f, 240f),
)

class StickerRubberMockups {
    private var dot by mutableStateOf(Offset(-100f, -100f))
    private var pressed by mutableStateOf(false)

    init {
        useRenderImageLoader()
    }

    private fun sticker(seed: Byte, paper: Paper, text: String) = StickerUi(
        Sticker(
            id = ByteArray(STICKER_ID_BYTES) { seed }.toByteString(),
            made_at = Instant.fromEpochSeconds(1_800_000_000L + seed).toWire(),
            paper = paper,
            items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText(text, 60, 260, 150, 0))),
        ),
        "Maya",
    )

    private fun scene() = ImageComposeScene((W * K).toInt(), (H * K).toInt(), Density(K)) {
        val scheme = fallbackColorScheme(true)
        CompositionLocalProvider(
            LocalNow provides remember { mutableStateOf(DEMO_START) },
            *LocalCardAmbient providesWithMedia remember { CardAmbient() },
        ) {
            MaterialTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), typography = fresenceTypography()) {
                Box(Modifier.fillMaxSize().background(scheme.surface)) {
                    StickerViewer(
                        listOf(
                            sticker(3, Paper.PAPER_BLUE, "lunch?"),
                            sticker(5, Paper.PAPER_PINK, "miss you"),
                            sticker(7, Paper.PAPER_YELLOW, "see you at 8"),
                        ),
                        start = 2,
                        rowBounds = Rect(560f, 900f, 688f, 1028f),
                        canTear = { true },
                        onTear = { true },
                        onClose = {},
                        underThumb = false,
                    )
                    Box(
                        Modifier.zIndex(9f).offset { IntOffset((dot.x - 9 * K).roundToInt(), (dot.y - 9 * K).roundToInt()) }.size(18.dp)
                            .alpha(if (pressed) 0.75f else 0.35f).background(Color.White, CircleShape),
                    )
                }
            }
        }
    }

    private fun finger(into: Int): Offset {
        val at = into.coerceIn(0, Path.last().ms)
        val (from, to) = Path.zipWithNext().first { (_, b) -> at <= b.ms }
        val t = (at - from.ms).toFloat() / (to.ms - from.ms)
        val e = if (to === Path.last()) t else t * t * (3f - 2f * t)
        return Offset(from.x + (to.x - from.x) * e, from.y + (to.y - from.y) * e) * K
    }

    private fun record(name: String) {
        dot = Offset(-100f, -100f)
        pressed = false
        scene().use { scene ->
            scene.settle(waitMs = 300).close()
            var grab = Offset.Zero
            var last = -1
            val up = Path.last().ms
            saveVideo("sticker-rubber/$name", scene, END + 600, startNanos = 1_000_000_000L) { ms ->
                if (ms == last) return@saveVideo
                if (ms < DOWN_AT) {
                    scene.boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == "pile-top" }?.let {
                        grab = Offset(it.right - GRAB * K, it.top + GRAB * K)
                        dot = grab
                    }
                }
                val into = ms - DOWN_AT
                when {
                    into >= 0 && last < DOWN_AT -> {
                        pressed = true
                        scene.touch(PointerEventType.Press, grab, ms)
                    }
                    into in 1 until up -> {
                        dot = grab + finger(into)
                        scene.touch(PointerEventType.Move, dot, ms)
                    }
                    into >= up && last - DOWN_AT < up -> {
                        pressed = false
                        scene.touch(PointerEventType.Release, grab + finger(up), ms)
                    }
                }
                last = ms
            }
        }
    }

    @Test
    fun pull() = record("pull")
}
