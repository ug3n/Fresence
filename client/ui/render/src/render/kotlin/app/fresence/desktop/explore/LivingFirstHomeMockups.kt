package app.fresence.desktop.explore

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.SceneClock
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.useRenderImageLoader
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.ui.app.AppState
import app.fresence.ui.app.Shell
import app.fresence.ui.builtinSources
import app.fresence.ui.onboarding.firstHomeOwn
import app.fresence.ui.onboarding.firstStarterLayout
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleConfig
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.Platform
import app.fresence.uikit.DynamicColors
import app.fresence.uikit.theme.fallbackColorScheme
import fresence.content.v1.DeviceKind
import fresence.local.v1.Config
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.time.Duration.Companion.milliseconds

private const val SCALE = 2f
private const val START_NANOS = 2_000_000_000L
private const val SLOWDOWN = 3
private const val FILL_MS = 3600
private const val CARD_LANDS_MS = 500
private const val LIVING_MS = 26_000
private const val LIVING_SPEEDUP = 16
private const val TALL_DP = 1500
private const val SCROLL_STEPS = 8
private const val SCROLL_AT_MS = 1500
private const val SCROLL_MS = 600
private const val FRAME_MS = 1000f / 60
private const val SCROLL_TOTAL_PX = 380f

private val ARRIVALS = listOf("weather" to 300, "time_zone" to 700, "battery" to 1200)
private val ALL_READINGS = ARRIVALS.map { it.first }.toSet()

class LivingFirstHomeMockups {
    init {
        useRenderImageLoader()
    }

    private class ShellPlatform : Platform by DesktopPlatform() {
        override val builtinSources = DeviceKind.DEVICE_KIND_PHONE.builtinSources()

        override val dynamicColors = object : DynamicColors {
            @Composable
            override fun scheme(dark: Boolean) = fallbackColorScheme(dark = true)
        }
    }

    private class HomeAgent(private val clock: DemoClock, private val full: AppModel) : Agent by SampleAgent(clock, full) {
        override val model = MutableStateFlow(readings(emptySet()))

        fun show(ids: Set<String>) = model.update { readings(ids).copy(config = it.config) }

        override suspend fun editConfig(edit: (Config) -> Config) = model.update { it.copy(config = edit(it.config)) }

        private fun readings(ids: Set<String>): AppModel {
            val mine = full.cards.getValue(Sample.friends).getValue(Sample.me)
            val shown = mine.elements
                .mapValues { (_, byId) -> byId.filterKeys { it.value in ids } }
                .filterValues { it.isNotEmpty() }
            return full.copy(cards = full.cards + (Sample.friends to (full.cards.getValue(Sample.friends) + (Sample.me to mine.copy(elements = shown)))))
        }
    }

    private fun home(clock: DemoClock): AppModel {
        val layout = checkNotNull(runBlocking { firstStarterLayout(DeviceKind.DEVICE_KIND_PHONE.builtinSources(), Sample.phone) })
        val base = sampleModel(clock.now(), sampleConfig().copy(samples_gone = false, launch_shown = false))
        val own = base.cards.getValue(Sample.friends).getValue(Sample.me)
        val alone = base.copy(
            rooms = emptyList(),
            cards = mapOf(Sample.friends to mapOf(Sample.me to own)),
            people = emptyMap(),
        )
        return firstHomeOwn(alone, layout, clock.now())
    }

    private fun scene(widthDp: Int, heightDp: Int, agent: Agent, clock: DemoClock, scene: SceneClock) =
        ImageComposeScene((widthDp * SCALE).toInt(), (heightDp * SCALE).toInt(), Density(SCALE), coroutineContext = scene) {
            val scope = rememberCoroutineScope()
            val state = remember { AppState(agent, "render", scope) {} }
            Shell(state, ShellPlatform(), scope, computer = false, clock = clock)
        }

    private fun arrivingAt(ms: Int) = ARRIVALS.filter { (_, at) -> ms >= CARD_LANDS_MS + at }.mapTo(HashSet()) { it.first }

    @Test
    fun fill() {
        listOf(1, SLOWDOWN).forEach { slowdown ->
            val demo = DemoClock()
            val agent = HomeAgent(demo, home(demo))
            val sceneClock = SceneClock()
            scene(390, 844, agent, demo, sceneClock).use { scene ->
                var shown = emptySet<String>()
                val path = "living-first-home/fill" + if (slowdown == 1) "" else "-slow"
                saveVideo(path, scene, FILL_MS, slowdown = slowdown, startNanos = START_NANOS, clock = sceneClock) { ms ->
                    val now = arrivingAt(ms)
                    if (now != shown) {
                        shown = now
                        agent.show(now)
                    }
                }
            }
        }
    }

    private fun scroll(scene: ImageComposeScene, widthDp: Int, heightDp: Int, dy: Float) {
        repeat(SCROLL_STEPS) {
            scene.sendPointerEvent(PointerEventType.Scroll, Offset(widthDp * SCALE / 2, heightDp * SCALE / 2), scrollDelta = Offset(0f, dy / SCROLL_STEPS))
        }
    }

    private fun living(name: String, heightDp: Int, scrollPx: Float) {
        val demo = DemoClock()
        val agent = HomeAgent(demo, home(demo))
        val sceneClock = SceneClock()
        scene(390, heightDp, agent, demo, sceneClock).use { scene ->
            agent.show(ALL_READINGS)
            scene.settle(waitMs = 1500).close()
            var last = 0
            saveVideo("living-first-home/$name", scene, LIVING_MS, startNanos = START_NANOS, clock = sceneClock) { ms ->
                demo.advance(((ms - last) * LIVING_SPEEDUP).milliseconds)
                last = ms
                if (ms in SCROLL_AT_MS until SCROLL_AT_MS + SCROLL_MS) scroll(scene, 390, heightDp, scrollPx * FRAME_MS / SCROLL_MS)
            }
        }
    }

    @Test
    fun livingCompressed() = living("living-compressed", 844, SCROLL_TOTAL_PX)

    @Test
    fun livingCompressedTall() = living("living-compressed-tall", TALL_DP, 0f)
}
