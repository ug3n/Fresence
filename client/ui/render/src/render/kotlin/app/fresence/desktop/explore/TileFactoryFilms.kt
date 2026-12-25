package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.SceneClock
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.useRenderImageLoader
import app.fresence.model.scene.TileKnob
import app.fresence.model.scene.TilePreview
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileVersion
import app.fresence.ui.factory.FactoryButton
import app.fresence.ui.factory.FactoryEvents
import app.fresence.ui.factory.FactoryLine
import app.fresence.ui.factory.FactoryPage
import app.fresence.ui.factory.FactoryPages
import app.fresence.ui.factory.FactoryTool
import app.fresence.ui.factory.FirstWish
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import fresence.content.v1.Scene
import kotlinx.coroutines.runBlocking
import org.junit.Test

private const val WISH = "How much coffee I had today"
private const val LONG_WISH = "How much coffee I had today, a cup that fills up as the day goes, with a face that gets more awake with every cup"

private class Shown(val at: Int, val page: FactoryPage, val text: String = "")

/** The real Factory pages played by a script. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
class TileFactoryFilms {
    private val scenes: List<Scene> by lazy { runBlocking { SampleAgent(DemoClock()).customTiles.exampleTiles() } }

    init {
        useRenderImageLoader()
    }

    private fun wished(line: FactoryLine, text: String) = FactoryPage.FirstRequest(line == FactoryLine.Away, wish = FirstWish(text, line))

    private fun stage(tool: FactoryTool? = null, versions: Int = 1, line: FactoryLine = FactoryLine.Note("A tap adds a cup")) = FactoryPage.Stage(
        versions = List(versions) { TileVersion(it + 1, "A tap adds a cup", DEMO_START) },
        shown = versions,
        line = line,
        preview = TilePreview(scene = scenes[0]),
        scenes = List(versions) { it + 1 to scenes[0] }.toMap(),
        size = TileSize(2, 2),
        state = null,
        tone = null,
        living = null,
        knobs = listOf(TileKnob.Slider("limit", "Limit", 5.0, 1.0, 10.0, 1.0, ""), TileKnob.Slider("mug", "Mug", 80.0, 50.0, 150.0, 10.0, "%")),
        tools = listOf(FactoryTool.DETAILS, FactoryTool.TONE, FactoryTool.SIZE),
        tool = tool,
        working = line == FactoryLine.Working,
        button = if (line == FactoryLine.Working) FactoryButton.STOP else FactoryButton.PLACE,
        linked = true,
        approving = null,
    )

    private val typing = FactoryPage.FirstRequest(away = false)

    private fun request(text: String) = listOf(
        Shown(0, typing, text),
        Shown(800, wished(FactoryLine.Waiting, text)),
        Shown(2600, wished(FactoryLine.Working, text)),
        Shown(5000, stage()),
        Shown(6600, stage(FactoryTool.DETAILS)),
        Shown(7600, stage(FactoryTool.SIZE)),
        Shown(8400, stage()),
        Shown(9400, stage(line = FactoryLine.Working)),
        Shown(11_000, stage(versions = 2)),
    )

    private fun film(name: String, steps: List<Shown>, ms: Int, width: Int = 412, height: Int = 892, scale: Float = 2f) {
        val clock = SceneClock()
        var now by mutableIntStateOf(0)
        ImageComposeScene((width * scale).toInt(), (height * scale).toInt(), Density(scale), coroutineContext = clock) {
            MaterialExpressiveTheme(colorScheme = remember { fallbackColorScheme(true) }, typography = fresenceTypography()) {
                CompositionLocalProvider(
                    LocalNow provides remember { mutableStateOf(DEMO_START) },
                    LocalRunner provides rememberRunner(rememberCoroutineScope()),
                    LocalContentColor provides MaterialTheme.colorScheme.onSurface,
                ) {
                    val step = steps.last { it.at <= now }
                    FactoryPages(step.page, step.text, FactoryEvents(onConnection = {}), Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface))
                }
            }
        }.use { scene ->
            scene.settle(waitMs = 1200).close()
            saveVideo("agent-factory/$name", scene, durationMs = ms, clock = clock) { now = it }
        }
    }

    @Test
    fun phone() = film("request-phone", request(WISH), 12_500)

    @Test
    fun phoneLongWish() = film("request-phone-long", request(LONG_WISH), 6500)

    @Test
    fun large() = film("request-large", request(WISH), 12_500, 1600, 1000, 1f)

    @Test
    fun takenBackMidMove() = film(
        "request-taken-back",
        listOf(
            Shown(0, typing, WISH),
            Shown(500, wished(FactoryLine.Waiting, WISH)),
            Shown(700, typing, WISH),
            Shown(1500, wished(FactoryLine.Waiting, WISH)),
            Shown(2500, typing, WISH),
        ),
        3600,
    )

    private fun atWork(name: String) {
        val still = FactoryLine.Improving("Steam bends with the wind")
        film(name, listOf(Shown(0, stage(versions = 2)), Shown(700, stage(versions = 2, line = still)), Shown(6200, stage(versions = 2))), 7500)
    }

    @Test
    fun atWorkShape() = atWork("at-work-shape")
}
