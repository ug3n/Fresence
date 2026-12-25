package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DEMO_START
import app.fresence.desktop.SizeClass
import app.fresence.desktop.boundsOf
import app.fresence.desktop.boundsOfAll
import app.fresence.desktop.checkMove
import app.fresence.desktop.saveVideo
import app.fresence.desktop.touch
import app.fresence.desktop.useRenderImageLoader
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.room.sticker.StickerDraft
import app.fresence.ui.room.sticker.StickerDraftLayers
import app.fresence.ui.room.sticker.StickerStage
import app.fresence.ui.room.sticker.padSheetTag
import app.fresence.uikit.LocalNow
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import kotlinx.coroutines.awaitCancellation
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.test.Test

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SCALE = 2f
private const val SLOWDOWN = 3
private const val START_NANOS = 1_000_000_000L
private const val LAND_STICK_MS = 900
private const val LAND_TOTAL_MS = 2600
private const val LAND_TEXT = "see you at 8?"
private const val SCALE_REST = 0.002f
private const val REST_DP = 0.5f
private const val TRAY_PRESS_MS = 1200
private const val TRAY_EARLY_MS = 350
private const val TRAY_EARLY_DP = 34f
private const val TRAY_PULL_AT_MS = 2600
private const val TRAY_PULL_MS = 520
private const val TRAY_PULL_DP = 130f
private const val TRAY_PULL_X = 26f
private const val TRAY_TOTAL_MS = 4400
private const val TRAY_PAD = 1

private class Shot(val ms: Int, val centre: Offset, val width: Float)

// Stick on the editor flies the note to the card and presses it from the lift to rest (`land-real.mp4`, `land-slow.mp4`); the pad sheet is
// pulled a little and let go, then pulled past the tear (`tray-real.mp4`, `tray-slow.mp4`); `summary.txt` holds the numbers of both.
class StickerLandingMockups {
    init {
        useRenderImageLoader()
    }

    private fun stage(content: @Composable BoxScope.() -> Unit) = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
        val scheme = fallbackColorScheme(true)
        CompositionLocalProvider(
            LocalNow provides remember { mutableStateOf(DEMO_START) },
            *LocalCardAmbient providesWithMedia remember { CardAmbient() },
        ) {
            MaterialTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), typography = fresenceTypography()) {
                Box(Modifier.fillMaxSize().background(scheme.surface)) { content() }
            }
        }
    }

    private fun ImageComposeScene.text(text: String) = boundsOf { it.config.getOrNull(SemanticsProperties.Text)?.any { t -> t.text == text } == true }

    private fun ImageComposeScene.note(): Rect? =
        boundsOfAll { it.config.getOrNull(SemanticsProperties.ContentDescription)?.any { d -> d.startsWith(LAND_TEXT) } == true }.lastOrNull()
            ?.let { Rect(it.left / SCALE, it.top / SCALE, it.right / SCALE, it.bottom / SCALE) }

    private fun land(slowdown: Int): List<Shot> {
        val shots = mutableListOf<Shot>()
        var card: LayoutCoordinates? = null
        var draft by mutableStateOf<StickerDraft?>(null)
        stage {
            val colors = MaterialTheme.colorScheme
            Box(
                Modifier.offset(16.dp, 500.dp).size(358.dp, 220.dp).background(colors.surfaceContainer, RoundedCornerShape(28.dp))
                    .onGloballyPositioned { card = it },
            )
            draft?.let { StickerDraftLayers(it, onStick = { _, _ -> awaitCancellation() }, onClose = {}) }
        }.use { scene ->
            scene.render(START_NANOS)
            draft = StickerDraft(Sample.friends, Sample.theo, "Theo", card).also {
                it.paper = Paper.PAPER_BLUE
                it.items += StickerItem(ink = Ink.INK_BLACK, text = StickerText(LAND_TEXT, 150, 420, 150, 0))
            }
            var lastMs = -1
            val name = if (slowdown == 1) "land-real" else "land-slow"
            saveVideo("sticker-landing/$name", scene, LAND_TOTAL_MS, slowdown = slowdown, startNanos = START_NANOS) { ms ->
                if (ms == lastMs) return@saveVideo
                if (ms >= LAND_STICK_MS && lastMs < LAND_STICK_MS) {
                    val at = (scene.text("Stick") ?: error("no Stick button")).center
                    scene.touch(PointerEventType.Press, at, ms)
                    scene.touch(PointerEventType.Release, at, ms)
                }
                if (slowdown == 1 && ms > LAND_STICK_MS) scene.note()?.let { shots += Shot(ms, it.center, it.width) }
                lastMs = ms
            }
        }
        return shots
    }

    private fun tray(slowdown: Int): List<Shot> {
        val shots = mutableListOf<Shot>()
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo", stage = StickerStage.PAD)
        stage { StickerDraftLayers(draft, onStick = { _, _ -> true }, onClose = {}) }.use { scene ->
            var lastMs = -1
            var from = Offset.Zero
            val name = if (slowdown == 1) "tray-real" else "tray-slow"
            fun sheet() = scene.boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == padSheetTag(TRAY_PAD) }
            saveVideo("sticker-landing/$name", scene, TRAY_TOTAL_MS, slowdown = slowdown, startNanos = START_NANOS) { ms ->
                if (ms == lastMs) return@saveVideo
                val early = ms - TRAY_PRESS_MS
                val pull = ms - TRAY_PULL_AT_MS
                when {
                    ms >= TRAY_PRESS_MS && lastMs < TRAY_PRESS_MS || ms >= TRAY_PULL_AT_MS && lastMs < TRAY_PULL_AT_MS -> {
                        from = (sheet() ?: error("no pad sheet")).center
                        scene.touch(PointerEventType.Press, from, ms)
                    }
                    early in 1..TRAY_EARLY_MS -> scene.touch(PointerEventType.Move, from + Offset(0f, -TRAY_EARLY_DP * SCALE * early / TRAY_EARLY_MS), ms)
                    early > TRAY_EARLY_MS && lastMs - TRAY_PRESS_MS <= TRAY_EARLY_MS ->
                        scene.touch(PointerEventType.Release, from + Offset(0f, -TRAY_EARLY_DP * SCALE), ms)
                    pull in 1..TRAY_PULL_MS -> {
                        val t = pull / TRAY_PULL_MS.toFloat()
                        scene.touch(PointerEventType.Move, from + Offset(TRAY_PULL_X * t, -TRAY_PULL_DP * t) * SCALE, ms)
                    }
                    pull > TRAY_PULL_MS && lastMs - TRAY_PULL_AT_MS <= TRAY_PULL_MS ->
                        scene.touch(PointerEventType.Release, from + Offset(TRAY_PULL_X, -TRAY_PULL_DP) * SCALE, ms)
                }
                if (slowdown == 1) sheet()?.let { shots += Shot(ms, it.center / SCALE, it.width / SCALE) }
                lastMs = ms
            }
        }
        return shots
    }

    private fun dp(value: Float) = "%.2f".format(Locale.ROOT, value)

    @Test
    fun landing() {
        val shots = land(1)
        land(SLOWDOWN)
        tray(SLOWDOWN)
        val rest = shots.last()
        val contact = shots.indexOfFirst { abs(it.centre.x - rest.centre.x) + abs(it.centre.y - rest.centre.y) <= 2 * REST_DP && it.width / rest.width > 1.03f }
        check(contact >= 0) { "no contact frame" }
        val after = shots.drop(contact)
        val scales = after.map { it.width / rest.width }
        val lift = scales.first()
        val dip = 1f - scales.min()
        val drift = after.maxOf { (it.centre - rest.centre).getDistance() }
        val settled = after.indices.first { i -> after.drop(i).all { abs(it.width / rest.width - 1f) <= SCALE_REST } }
        val restMs = after[settled].ms - after.first().ms
        val pressDp = (lift - 1f) * rest.width
        val dipDp = dip * rest.width

        val trayShots = tray(1)
        val home = trayShots.last { it.ms < TRAY_PRESS_MS }.centre
        val back = trayShots.filter { it.ms in (TRAY_PRESS_MS + TRAY_EARLY_MS) until TRAY_PULL_AT_MS }
        val earlyLift = trayShots.filter { it.ms in TRAY_PRESS_MS..(TRAY_PRESS_MS + TRAY_EARLY_MS) }.maxOf { home.y - it.centre.y }
        val backOvershoot = back.maxOf { it.centre.y - home.y }.coerceAtLeast(0f)
        val backRest = back.firstOrNull { s -> back.filter { it.ms >= s.ms }.all { (it.centre - home).getDistance() <= REST_DP } }
            ?.ms?.minus(TRAY_PRESS_MS + TRAY_EARLY_MS)
        val out = File(System.getProperty("render.dir"), "sticker-landing").also { it.mkdirs() }
        File(out, "land.txt").writeText(shots.joinToString("\n") { "${it.ms} ${dp(it.centre.x)} ${dp(it.centre.y)} ${dp(it.width)}" })
        File(out, "tray.txt").writeText(trayShots.joinToString("\n") { "${it.ms} ${dp(it.centre.x)} ${dp(it.centre.y)} ${dp(it.width)}" })
        File(out, "summary.txt").writeText(
            "land contact=${after.first().ms}ms lift=${"%.3f".format(Locale.ROOT, lift)} dip=${"%.3f".format(Locale.ROOT, 1f - dip)} " +
                "dipDp=${dp(dipDp)} press=${dp(pressDp)}dp rest=${restMs}ms drift=${dp(drift)}dp\n" +
                "tray early pull=${dp(TRAY_EARLY_DP)}dp sheetLift=${dp(earlyLift)}dp back overshoot=${dp(backOvershoot)}dp rest=${backRest}ms\n",
        )
        check(drift < 1f) { "the note drifts ${dp(drift)} dp after contact" }
        checkMove("sticker pad sheet back", SizeClass.Small, backOvershoot, backRest)
    }
}
