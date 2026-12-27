package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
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
import kotlin.test.Test
import kotlin.time.Instant

private const val W_DP = 390
private const val H_DP = 844
private const val K = 2f
private const val PRESS = 1200
private val PULL_KEYS = listOf(0 to 0f, 500 to 170f, 800 to 50f, 1200 to 230f, 1500 to 60f, 2100 to 300f)
private val PULL = PULL_KEYS.last().first
private const val RELEASE_AFTER = 40
private const val TOTAL = 5200
private const val GRAB_DP = 24f
private const val DIAG = 0.70710677f

// The front note of a three-note pile tugged twice and then torn by its corner: `tear-real.mp4` and a 3x slowed `tear-slow.mp4`.
class StickerTearMockups {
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

    private fun scene() = ImageComposeScene((W_DP * K).toInt(), (H_DP * K).toInt(), Density(K)) {
        val scheme = fallbackColorScheme(true)
        CompositionLocalProvider(
            LocalNow provides remember { mutableStateOf(DEMO_START) },
            *LocalCardAmbient providesWithMedia remember { CardAmbient() },
        ) {
            MaterialTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), typography = fresenceTypography()) {
                Box(Modifier.fillMaxSize().background(scheme.surface)) {
                    val card = Rect(32f, 600f, 748f, 1200f)
                    with(LocalDensity.current) {
                        Box(
                            Modifier.offset(card.left.toDp(), card.top.toDp()).size(card.width.toDp(), card.height.toDp())
                                .background(scheme.surfaceContainerHigh),
                        )
                    }
                    StickerViewer(
                        listOf(
                            sticker(3, Paper.PAPER_BLUE, "lunch?"),
                            sticker(5, Paper.PAPER_PINK, "miss you"),
                            sticker(7, Paper.PAPER_YELLOW, "see you at 8"),
                        ),
                        start = 2,
                        rowBounds = Rect(560f, 1072f, 688f, 1200f),
                        canTear = { true },
                        onTear = { true },
                        onClose = {},
                    )
                }
            }
        }
    }

    private fun finger(into: Int): Offset {
        val at = into.coerceIn(0, PULL)
        val (from, to) = PULL_KEYS.zipWithNext().first { (_, b) -> at <= b.first }
        val t = (at - from.first).toFloat() / (to.first - from.first)
        val eased = t * t * (3f - 2f * t)
        return Offset(-DIAG, -DIAG) * ((from.second + (to.second - from.second) * eased) * K)
    }

    private fun record(slowdown: Int) = scene().use { scene ->
        scene.settle(waitMs = 300).close()
        var grab = Offset.Zero
        var lastMs = -1
        val end = PULL + RELEASE_AFTER
        saveVideo("sticker-tear/tear-${if (slowdown == 1) "real" else "slow"}", scene, TOTAL, slowdown = slowdown, startNanos = 1_000_000_000L) { ms ->
            if (ms == lastMs) return@saveVideo
            if (ms < PRESS) {
                scene.boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == "pile-top" }?.let {
                    grab = Offset(it.right - GRAB_DP * K, it.bottom - GRAB_DP * K)
                }
            }
            val into = ms - PRESS
            when {
                ms >= PRESS && lastMs < PRESS -> scene.touch(PointerEventType.Press, grab, ms)
                into in 1 until end -> scene.touch(PointerEventType.Move, grab + finger(into), ms)
                into >= end && lastMs - PRESS < end -> scene.touch(PointerEventType.Release, grab + finger(end), ms)
            }
            lastMs = ms
        }
    }

    @Test
    fun tear() {
        record(1)
        record(3)
    }
}
