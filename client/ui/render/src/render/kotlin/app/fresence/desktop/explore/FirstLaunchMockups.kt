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
import app.fresence.demo.OnboardingAgent
import app.fresence.demo.SampleAgent
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.useRenderImageLoader
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.ui.app.AppState
import app.fresence.ui.app.Shell
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleConfig
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.Platform
import app.fresence.uikit.DynamicColors
import app.fresence.uikit.theme.fallbackColorScheme
import fresence.local.v1.Config
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.test.Test

private const val SCALE = 2f
private const val DURATION_MS = 3000
private const val SLOWDOWN = 3
private const val START_NANOS = 2_000_000_000L
private const val GENERATED_NAME = "Quiet Otter"
private const val FRIENDS_AT_MS = 300
private const val SAMPLES_SCROLLS = 20
private const val SAMPLES_SCROLL_PX = 400f

// The real Shell on a fresh demo agent from its first frame: home with the preview card, the account made in the background and the launch entry.
// `<size>.mp4` at real speed and `<size>-slow.mp4` 3x slowed, for `tools/test/sheet motion`.
class FirstLaunchMockups {
    init {
        useRenderImageLoader()
    }

    private class ShellPlatform : Platform by DesktopPlatform() {
        override val dynamicColors = object : DynamicColors {
            @Composable
            override fun scheme(dark: Boolean) = fallbackColorScheme(dark = true)
        }
    }

    private fun scene(widthDp: Int, heightDp: Int, computer: Boolean) = ImageComposeScene(
        (widthDp * SCALE).toInt(),
        (heightDp * SCALE).toInt(),
        Density(SCALE),
    ) {
        val scope = rememberCoroutineScope()
        val clock = remember { DemoClock() }
        val state = remember { AppState(OnboardingAgent(clock, Config(generated_name = GENERATED_NAME)), "render", scope) {} }
        Shell(state, ShellPlatform(), scope, computer = computer, clock = clock)
    }

    private fun record(name: String, widthDp: Int, heightDp: Int, computer: Boolean) {
        listOf(1, SLOWDOWN).forEach { slowdown ->
            scene(widthDp, heightDp, computer).use { scene ->
                val path = if (slowdown == 1) "first-launch/$name" else "first-launch/$name-slow"
                saveVideo(path, scene, DURATION_MS, slowdown = slowdown, startNanos = START_NANOS)
            }
        }
    }

    @Test
    fun launch() {
        record("phone", 390, 844, computer = false)
        record("desktop", 1100, 720, computer = true)
    }

    // A room with only the own card and the samples under it; Theo's card arrives at FRIENDS_AT_MS and the samples leave.
    private class ArrivingFriend(private val full: AppModel) : Agent by SampleAgent(DemoClock(), full) {
        override val model = MutableStateFlow(only(full, setOf(Sample.me)))

        fun arrive() = model.update { only(full, setOf(Sample.me, Sample.nora)).copy(config = it.config) }

        override suspend fun editConfig(edit: (Config) -> Config) = model.update { it.copy(config = edit(it.config)) }

        private companion object {
            fun only(model: AppModel, keep: Set<AccountId>): AppModel = model.copy(
                rooms = model.rooms.map { room -> room.copy(members = room.members.filter { it.account in keep }) },
                cards = model.cards.mapValues { (_, cards) -> cards.filterKeys { it in keep } },
            )
        }
    }

    @Test
    fun samplesLeave() {
        listOf(1, SLOWDOWN).forEach { slowdown ->
            val agent = ArrivingFriend(DemoClock().let { sampleModel(it.now(), sampleConfig().copy(samples_gone = false)) })
            ImageComposeScene((390 * SCALE).toInt(), (844 * SCALE).toInt(), Density(SCALE)) {
                val scope = rememberCoroutineScope()
                val state = remember { AppState(agent, "render", scope) {} }
                Shell(state, ShellPlatform(), scope, computer = false, clock = DemoClock())
            }.use { scene ->
                scene.settle(waitMs = 1000).close()
                repeat(SAMPLES_SCROLLS) {
                    scene.sendPointerEvent(PointerEventType.Scroll, Offset(390 * SCALE / 2, 844 * SCALE / 2), scrollDelta = Offset(0f, SAMPLES_SCROLL_PX))
                }
                scene.settle(waitMs = 500).close()
                var arrived = false
                val path = if (slowdown == 1) "first-launch/samples-leave" else "first-launch/samples-leave-slow"
                saveVideo(path, scene, DURATION_MS, slowdown = slowdown, startNanos = START_NANOS) { ms ->
                    if (ms >= FRIENDS_AT_MS && !arrived) {
                        agent.arrive()
                        arrived = true
                    }
                }
            }
        }
    }
}
