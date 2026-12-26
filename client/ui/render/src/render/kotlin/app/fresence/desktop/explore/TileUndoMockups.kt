package app.fresence.desktop.explore

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.SceneClock
import app.fresence.desktop.boundsOfAll
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.touch
import app.fresence.desktop.useRenderImageLoader
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.status.StatusState
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Symbol
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlin.test.Test

private const val W = 390
private const val H = 844
private const val PX = 2f
private const val FRAME = 50_000_000L
private const val FIRST_TAP_MS = 500
private const val SECOND_TAP_MS = 1100
private const val UNDO_MS = 2700
private const val FILM_MS = 3700
private const val PRESSED_MS = 140

private enum class NoticeLook { BAR, TILE, FOOT }

/** Two taps on the coffee tile of the real room, then "Undo": the notice at the bottom, on the tile and in the card's foot. */
class TileUndoMockups {
    private val platform = DesktopPlatform()

    init {
        useRenderImageLoader()
    }

    private inner class Stage(val look: NoticeLook) {
        val clock = DemoClock()
        val agent = SampleAgent(clock).also { it.placeCoffee() }
        var taps by mutableIntStateOf(0)
        var finger by mutableStateOf<Offset?>(null)
        var tile by mutableStateOf(Rect.Zero)
        var foot by mutableStateOf(Rect.Zero)

        fun tap() = runBlocking { agent.customTiles.actOnTile("coffee", "cup", null) }
    }

    @Composable
    private fun Screen(stage: Stage) {
        val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = true)
        CompositionLocalProvider(LocalNow provides remember { mutableStateOf(DEMO_START) }) {
            MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                CompositionLocalProvider(LocalContentColor provides scheme.onSurface, LocalRunner provides rememberRunner(rememberCoroutineScope())) {
                    Surface(Modifier.fillMaxSize(), color = scheme.surface) {
                        val rooms = remember { RoomsState(stage.agent, stage.clock, awaitedJoin = AwaitedJoin()) }
                        val status = remember { StatusState(stage.agent, stage.clock, TimeZone.UTC) }
                        RoomsScreen(rooms, platform, {}, {}, status, {}, {})
                        Notice(stage)
                        Box(Modifier.fillMaxSize()) {
                            stage.finger?.let {
                                Box(
                                    Modifier.offset((it.x / PX).dp - 22.dp, (it.y / PX).dp - 22.dp).size(44.dp)
                                        .background(scheme.onSurface.copy(alpha = 0.35f), CircleShape),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Notice(stage: Stage) = Box(Modifier.fillMaxSize()) {
        val motion = MaterialTheme.motionScheme
        val place = when (stage.look) {
            NoticeLook.BAR -> Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp).padding(bottom = 96.dp)
            NoticeLook.TILE -> Modifier.offset((stage.tile.right / PX).dp - 136.dp, (stage.tile.bottom / PX).dp - 28.dp)
            NoticeLook.FOOT -> Modifier.offset((stage.foot.left / PX).dp - 128.dp, (stage.foot.center.y / PX).dp - 20.dp)
        }
        AnimatedVisibility(
            stage.taps > 0,
            place,
            enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec(), initialScale = 0.8f),
            exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastEffectsSpec(), targetScale = 0.9f),
        ) {
            if (stage.look == NoticeLook.BAR) Bar() else Pill(stage.look)
        }
    }

    @Composable
    private fun Bar() = Row(
        Modifier.fillMaxWidth().height(56.dp).background(MaterialTheme.colorScheme.inverseSurface, RoundedCornerShape(20.dp)).padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Coffee changed", color = MaterialTheme.colorScheme.inverseOnSurface, style = MaterialTheme.typography.bodyLarge)
        Text("Undo", color = MaterialTheme.colorScheme.inversePrimary, style = MaterialTheme.typography.labelLarge)
    }

    @Composable
    private fun Pill(look: NoticeLook) {
        val colors = MaterialTheme.colorScheme
        val (fill, ink) = if (look ==
            NoticeLook.TILE
        ) {
            colors.inverseSurface to colors.inverseOnSurface
        } else {
            colors.secondaryContainer to colors.onSecondaryContainer
        }
        Row(
            Modifier.size(116.dp, 40.dp).background(fill, CircleShape),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompositionLocalProvider(LocalContentColor provides ink) {
                Symbol("undo", size = 20.dp)
                Text("Undo", style = MaterialTheme.typography.labelLarge)
            }
        }
    }

    private fun ImageComposeScene.described(text: String) = boundsOfAll { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.contains(text, ignoreCase = true) } == true
    }

    private fun film(look: NoticeLook) {
        val name = "agent-factory/undo-${look.name.lowercase()}"
        val clock = SceneClock()
        val stage = Stage(look)
        ImageComposeScene((W * PX).toInt(), (H * PX).toInt(), Density(PX), coroutineContext = clock) { Screen(stage) }.use { scene ->
            var frame = 0
            fun run(count: Int) = repeat(count) { scene.render(frame++ * FRAME).close() }
            run(30)
            Thread.sleep(1500)
            run(10)
            val opener = scene.described("Details").minBy { it.top }.center
            scene.touch(PointerEventType.Press, opener, 0)
            run(1)
            scene.touch(PointerEventType.Release, opener, 50)
            stage.tap()
            run(40)
            stage.tile = scene.described("coffee").first()
            stage.foot = scene.described("Details").minByOrNull { it.top } ?: Rect(opener, 20f)
            var lastMs = -1
            var tapped = false
            saveVideo(name, scene, FILM_MS, startNanos = frame * FRAME, clock = clock) { ms ->
                for (at in listOf(FIRST_TAP_MS, SECOND_TAP_MS)) {
                    if (lastMs < at && ms >= at) {
                        stage.tap()
                        stage.taps++
                    }
                }
                if (lastMs < UNDO_MS && ms >= UNDO_MS) {
                    repeat(2) { stage.tap() }
                    stage.taps = 0
                }
                val spot = when (look) {
                    NoticeLook.BAR -> Offset((W - 54) * PX, (H - 124) * PX)
                    NoticeLook.TILE -> Offset(stage.tile.right - 78 * PX, stage.tile.bottom - 8 * PX)
                    NoticeLook.FOOT -> Offset(stage.foot.left - 70 * PX, stage.foot.center.y)
                }
                stage.finger = when (ms) {
                    in FIRST_TAP_MS - PRESSED_MS..FIRST_TAP_MS + PRESSED_MS, in SECOND_TAP_MS - PRESSED_MS..SECOND_TAP_MS + PRESSED_MS -> stage.tile.center
                    in UNDO_MS - PRESSED_MS..UNDO_MS + PRESSED_MS -> spot
                    else -> null
                }
                if (!tapped && ms >= SECOND_TAP_MS + 1000) {
                    tapped = true
                    saveMockup(name, scene.render(frame * FRAME + ms * 1_000_000L))
                }
                lastMs = ms
            }
        }
    }

    @Test
    fun bar() = film(NoticeLook.BAR)

    @Test
    fun tile() = film(NoticeLook.TILE)

    @Test
    fun foot() = film(NoticeLook.FOOT)
}
