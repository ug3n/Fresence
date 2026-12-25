package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.SceneClock
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.platform.Platform
import app.fresence.ui.settings.ProfilePage
import app.fresence.ui.settings.SettingsState
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.awt.GradientPaint
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import java.awt.Color as AwtColor

// TAKE names the files: "after" is the current code, "before" is the same scene run with the AvatarEdit.kt of master.
private const val TAKE = "after"
private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SCALE = 2f
private const val SLOWDOWN = 3
private const val START_NANOS = 2_000_000_000L
private const val DURATION_MS = 2400
private const val FIRST_MS = 400
private const val SECOND_MS = 1400
private const val SIDE = 200

private class ScenePlatform(base: Platform, override val photoSources: PhotoSources) : Platform by base

private class HeldPicker : PhotoSources {
    val release = CompletableDeferred<String?>()
    override val sources = listOf(PhotoSource.FILE)

    override suspend fun pick(source: PhotoSource): String? = release.await()
}

private fun gradientPhoto(top: AwtColor, bottom: AwtColor): ByteArray {
    val image = BufferedImage(SIDE, SIDE, BufferedImage.TYPE_INT_RGB)
    val canvas = image.createGraphics()
    canvas.paint = GradientPaint(0f, 0f, top, 0f, SIDE.toFloat(), bottom)
    canvas.fillRect(0, 0, SIDE, SIDE)
    canvas.paint = AwtColor(255, 255, 255, 200)
    canvas.fillOval(SIDE / 3, SIDE / 4, SIDE / 3, SIDE / 3)
    canvas.dispose()
    return ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray()
}

private val Sunset = gradientPhoto(AwtColor(255, 120, 40), AwtColor(120, 20, 90))
private val Lagoon = gradientPhoto(AwtColor(20, 190, 170), AwtColor(10, 40, 120))

// Avatar editor swaps (`avatar-edit/`): `chosen` loads from 400 ms and the photo arrives at 1400 ms; `removed` removes the photo at 400 ms
// (the screen closes after the write); `replaced` swaps one photo for another at 400 ms. Real speed and 3x, plus `<name>-strip.png` by hand.
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
class AvatarEditMotionMockups {
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private class Rig(val agent: SampleAgent, val picker: HeldPicker, val state: SettingsState)

    private fun rig(startWith: ByteArray?): Rig {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setAvatar(null, startWith?.toByteString() ?: ByteString.EMPTY) }
        val state = SettingsState(agent, "0.9.0")
        state.avatar.start()
        return Rig(agent, HeldPicker(), state)
    }

    private fun scene(rig: Rig, clock: SceneClock) =
        ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE), coroutineContext = clock) {
            val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = true)
            val platform = remember { ScenePlatform(DesktopPlatform(), rig.picker) }
            CompositionLocalProvider(
                LocalNow provides remember { mutableStateOf(DEMO_START) },
                LocalRunner provides rememberRunner(rememberCoroutineScope()),
                LocalContentColor provides scheme.onSurface,
            ) {
                MaterialTheme(colorScheme = scheme, typography = fresenceTypography(), motionScheme = MotionScheme.expressive()) {
                    Box(Modifier.fillMaxSize().background(scheme.surface)) { ProfilePage(rig.state, platform, onBack = {}) }
                }
            }
        }

    private fun record(name: String, startWith: ByteArray?, steps: Map<Int, (Rig) -> Unit>) {
        listOf(name to 1, "$name-slow" to SLOWDOWN).forEach { (file, slowdown) ->
            val rig = rig(startWith)
            val clock = SceneClock()
            scene(rig, clock).use { scene ->
                scene.settle(waitMs = 800).close()
                var lastMs = -1
                val video = "avatar-edit/${file.replaceFirst(name, "$name-$TAKE")}"
                saveVideo(video, scene, DURATION_MS, slowdown = slowdown, startNanos = START_NANOS, clock = clock) { ms ->
                    if (ms == lastMs) return@saveVideo
                    steps.forEach { (at, step) -> if (lastMs < at && ms >= at) step(rig) }
                    lastMs = ms
                }
            }
        }
    }

    private fun Rig.setPhoto(bytes: ByteArray) {
        scope.launch { agent.setAvatar(null, bytes.toByteString()) }
    }

    @Test
    fun chosen() = record(
        "chosen",
        null,
        mapOf(
            FIRST_MS to { rig -> rig.state.avatar.pick(rig.picker, PhotoSource.FILE) },
            SECOND_MS to { rig ->
                rig.setPhoto(Sunset)
                rig.picker.release.complete(null)
            },
        ),
    )

    @Test
    fun removed() = record("removed", Sunset, mapOf(FIRST_MS to { rig -> rig.state.avatar.remove() }))

    @Test
    fun replaced() = record("replaced", Sunset, mapOf(FIRST_MS to { rig -> rig.setPhoto(Lagoon) }))
}
