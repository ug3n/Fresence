package app.fresence.desktop.snapshot

import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DEMO_START
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.InlineCloudSprites
import app.fresence.desktop.RenderNow
import app.fresence.desktop.useRenderImageLoader
import app.fresence.ui.builtinSources
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.SeenMedia
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.uikit.DynamicColors
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.assertTextsLaidOut
import app.fresence.uikit.captureWindow
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import app.fresence.uikit.withoutPixels
import fresence.content.v1.DeviceKind
import io.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.random.Random
import kotlin.test.fail
import kotlin.time.Instant

const val SnapshotSeed = 20260930
const val ScreenScale = 2f
private const val SWIPE_FROM = 0.75f
private val SnapshotsDir = checkNotNull(System.getProperty("fresence.snapshots")) { "snapshots_dir_unset" }
private val FormSwapMillis = Motion.swapIn.vectorize(Float.VectorConverter)
    .getDurationNanos(AnimationVector1D(0f), AnimationVector1D(1f), AnimationVector1D(0f)) / 1_000_000

class SnapshotPlatform : Platform by DesktopPlatform() {
    override val builtinSources = DeviceKind.DEVICE_KIND_DESKTOP.builtinSources()
    override val deviceName: String? = "Snapshot PC"
    override val deviceKind = DeviceKind.DEVICE_KIND_UNSPECIFIED
    override val osName = "Linux"
    override val seenMedia: SeenMedia = MemorySeenMedia()
}

class ShellPlatform : Platform by SnapshotPlatform() {
    override val dynamicColors = object : DynamicColors {
        @Composable
        override fun scheme(dark: Boolean): ColorScheme = fallbackColorScheme(dark = true)
    }
}

class SnapshotRule(private val directory: String? = null) : TestRule {
    val now = RenderNow
    val platform: Platform = SnapshotPlatform()
    val random = Random(SnapshotSeed)
    private var name = ""
    private var tileMotion = true

    fun still(): SnapshotRule = apply { tileMotion = false }

    override fun apply(base: Statement, description: Description) = object : Statement() {
        override fun evaluate() {
            name = "${directory ?: description.testClass.simpleName}/${description.methodName}"
            val previous = Locale.getDefault()
            Locale.setDefault(Locale.forLanguageTag("en-US"))
            useRenderImageLoader()
            try {
                base.evaluate()
            } finally {
                Locale.setDefault(previous)
                Dispatchers.resetMain()
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    fun scene(widthDp: Int, heightDp: Int, scale: Float, fontScale: Float = 1f, block: DesktopComposeUiTest.() -> Unit) {
        val scheduler = TestCoroutineScheduler()
        Dispatchers.setMain(StandardTestDispatcher(scheduler))
        val test = DesktopComposeUiTest(
            width = (widthDp * scale).toInt(),
            height = (heightDp * scale).toInt(),
            density = Density(scale, fontScale),
            effectContext = scheduler,
            useStandardTestDispatcherForComposition = true,
        )
        test.runTest { withoutPixels { test.block() } }
    }

    @OptIn(ExperimentalTestApi::class)
    fun <T> screen(
        widthDp: Int,
        heightDp: Int,
        dark: Boolean,
        make: (CoroutineScope) -> T,
        act: DesktopComposeUiTest.(T) -> Unit = {},
        pointerHeld: Boolean = false,
        scheme: ColorScheme? = null,
        fontScale: Float = 1f,
        capture: Boolean = true,
        input: Input = Input.Touch,
        check: DesktopComposeUiTest.() -> Unit = {},
        content: @Composable (T) -> Unit,
    ) = scene(widthDp, heightDp, ScreenScale, fontScale) {
        val made = mutableListOf<T>()
        val owner = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                Screen(dark, scheme = scheme) {
                    val scope = rememberCoroutineScope()
                    val holder = remember { make(scope).also(made::add) }
                    content(holder)
                }
            }
        }
        try {
            waitForIdle()
            act(made.single())
            when {
                input == Input.Pointer -> onAllNodes(isRoot()).onFirst().performMouseInput { moveTo(center) }
                !pointerHeld -> onAllNodes(isRoot()).onFirst().performMouseInput { moveTo(Offset(-1f, -1f)) }
            }
            waitForIdle()
            check()
            if (capture) snapshot(if (input == Input.Pointer) "-pointer" else "")
        } finally {
            owner.viewModelStore.clear()
            made.forEach {
                if (it is UiViewModel) {
                    it.close()
                } else if (it is AutoCloseable) {
                    it.close()
                }
            }
        }
    }

    enum class Input { Touch, Pointer }

    @Composable
    fun Frame(scheme: ColorScheme, at: Instant = now, content: @Composable () -> Unit) =
        CompositionLocalProvider(LocalNow provides remember { mutableStateOf(at) }, LocalTileMotion provides tileMotion, InlineCloudSprites) {
            MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                CompositionLocalProvider(LocalContentColor provides scheme.onSurface, content = content)
            }
        }

    @Composable
    fun Screen(dark: Boolean, modifier: Modifier = Modifier, scheme: ColorScheme? = null, content: @Composable () -> Unit) {
        val colors = scheme ?: fallbackColorScheme(dark)
        Frame(colors, DEMO_START) {
            CompositionLocalProvider(LocalRunner provides rememberRunner(rememberCoroutineScope())) {
                Surface(modifier.fillMaxSize(), color = colors.surface, content = content)
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    fun DesktopComposeUiTest.snapshot(suffix: String = "") {
        val image = captureWindow()
        val path = "$name$suffix"
        if (bytesOnly) captured[path] = image.png() else image.captureRoboImage(File(SnapshotsDir, "$path.png").path)
    }

    @OptIn(ExperimentalTestApi::class)
    fun DesktopComposeUiTest.swipeScroll(reach: Float) {
        onRoot().performTouchInput { swipeUp(startY = height * SWIPE_FROM, endY = height * (SWIPE_FROM - reach)) }
        waitForIdle()
    }

    companion object {
        @Volatile
        var bytesOnly = false
        val captured = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
    }
}

@OptIn(ExperimentalTestApi::class)
internal fun SemanticsNodeInteraction.holdWithMouse() {
    performMouseInput {
        moveTo(center, delayMillis = 0)
        press()
    }
}

@OptIn(ExperimentalTestApi::class)
val TextsLaidOut: DesktopComposeUiTest.() -> Unit = { assertTextsLaidOut() }

@OptIn(ExperimentalTestApi::class)
val DialogTextsLaidOut: DesktopComposeUiTest.() -> Unit = { assertTextsLaidOut(scope = SemanticsMatcher.keyIsDefined(SemanticsProperties.IsDialog)) }

@OptIn(ExperimentalTestApi::class)
val SheetTextsLaidOut: DesktopComposeUiTest.() -> Unit = { assertTextsLaidOut(scope = SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)) }

private val ZoomControlsFadedOut = setOf("\"Hold to zoom or switch\"", "\"1x\"", "\"2\"")

@OptIn(ExperimentalTestApi::class)
val SendStepTextsLaidOut: DesktopComposeUiTest.() -> Unit = { assertTextsLaidOut(ignore = { it in ZoomControlsFadedOut }) }

class KnownTextBug(val found: String, val reason: String, val problem: Regex)

@OptIn(ExperimentalTestApi::class)
fun textsLaidOutExcept(vararg known: KnownTextBug): DesktopComposeUiTest.() -> Unit = {
    val problems = try {
        assertTextsLaidOut()
        emptyList()
    } catch (e: AssertionError) {
        e.message.orEmpty().lines().drop(1).filter { it.isNotBlank() }
    }
    val unexplained = problems.filter { problem -> known.none { it.problem.containsMatchIn(problem) } }
    val gone = known.filter { bug -> problems.none { bug.problem.containsMatchIn(it) } }
        .map { "known text bug no longer reproduces, remove it: ${it.found} ${it.reason}" }
    if (unexplained.isNotEmpty() || gone.isNotEmpty()) fail((unexplained + gone).joinToString("\n"))
}

@OptIn(ExperimentalTestApi::class)
fun DesktopComposeUiTest.pastFormSwap() {
    mainClock.advanceTimeBy(FormSwapMillis)
    waitForIdle()
}

private fun ImageBitmap.png(): ByteArray = ByteArrayOutputStream().also { ImageIO.write(toAwtImage(), "png", it) }.toByteArray()
