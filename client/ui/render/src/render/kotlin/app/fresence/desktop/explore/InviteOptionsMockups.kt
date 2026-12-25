package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.boundsOf
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.model.Agent
import app.fresence.model.RoomId
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.rooms.InviteLinkSheet
import app.fresence.ui.rooms.InviteShelf
import app.fresence.ui.rooms.InviteState
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import kotlin.test.Test
import kotlin.time.Duration

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 760
private const val SCALE = 2f
private const val SLOWDOWN = 3
private const val DURATION_MS = 4200
private const val OPEN_MS = 500
private const val OTHER_MS = 1500
private const val PRESET_MS = 2500
private const val CLOSE_MS = 3300
private const val INVITE_WAIT_MS = 700
private const val WAITING_MS = 8500

// Invite sheet options (`invite-options/`): the panel opens at 500 ms, Other for people eases its stepper in at 1500 ms and
// the 10 preset out at 2500 ms, the panel closes at 3300 ms. Real speed and 3x.
class InviteOptionsMockups {
    private fun ImageComposeScene.tap(match: (SemanticsNode) -> Boolean) {
        val at = checkNotNull(boundsOf(match)).center
        sendPointerEvent(PointerEventType.Press, at, type = PointerType.Touch)
        sendPointerEvent(PointerEventType.Release, at, type = PointerType.Touch)
    }

    private fun ImageComposeScene.tapLabel(label: String) = tap { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }

    private fun ImageComposeScene.tapText(text: String) = tap { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }

    // Invites take INVITE_WAIT_MS as on a phone: the sheet opens at 300 ms, 10 people at 2000 ms, back to 3 at 3600 ms and
    // to 10 at 4300 ms (both from the shelf, at once), 1 at 5000 ms, a reopen at 6800 ms. Real speed and 3x.
    @Test
    fun waiting() {
        var open by mutableStateOf(false)
        val steps = mapOf<Int, (ImageComposeScene) -> Unit>(
            300 to { open = true },
            1200 to { it.tapLabel("Invite options") },
            2000 to { it.tapText("10") },
            3600 to { it.tapText("3") },
            4300 to { it.tapText("10") },
            5000 to { it.tapText("1") },
            6400 to { open = false },
            6800 to { open = true },
        )
        listOf("waiting" to 1, "waiting-slow" to SLOWDOWN).forEach { (file, slowdown) ->
            open = false
            val clock = DemoClock()
            val sample = SampleAgent(clock)
            val slow = object : Agent by sample {
                override suspend fun invite(room: RoomId, maxUses: Int, ttl: Duration): String {
                    val start = withFrameMillis { it }
                    do {
                        val now = withFrameMillis { it }
                    } while (now - start < INVITE_WAIT_MS)
                    return sample.invite(room, maxUses, ttl)
                }
            }
            val shelf = InviteShelf(clock)
            ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
                val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = true)
                CompositionLocalProvider(
                    LocalNow provides remember { mutableStateOf(DEMO_START) },
                    LocalRunner provides rememberRunner(rememberCoroutineScope()),
                    LocalContentColor provides scheme.onSurface,
                ) {
                    MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                        Box(Modifier.fillMaxSize().background(scheme.surface)) {
                            if (open) {
                                val state = remember { InviteState(slow, Sample.friends, shelf) }
                                InviteLinkSheet(state, DesktopPlatform(), onDismiss = {})
                            }
                        }
                    }
                }
            }.use { scene ->
                scene.settle(waitMs = 300).close()
                var lastMs = -1
                saveVideo("invite-options/$file", scene, WAITING_MS, slowdown = slowdown, startNanos = 1_000_000_000L) { ms ->
                    if (ms == lastMs) return@saveVideo
                    steps.forEach { (at, step) -> if (lastMs < at && ms >= at) step(scene) }
                    lastMs = ms
                }
            }
        }
    }

    @Test
    fun options() {
        val steps = mapOf<Int, (ImageComposeScene) -> Unit>(
            OPEN_MS to { it.tapLabel("Invite options") },
            OTHER_MS to { it.tapText("Other") },
            PRESET_MS to { it.tapText("10") },
            CLOSE_MS to { it.tapLabel("Invite options") },
        )
        listOf("options" to 1, "options-slow" to SLOWDOWN).forEach { (file, slowdown) ->
            ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
                val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = true)
                CompositionLocalProvider(
                    LocalNow provides remember { mutableStateOf(DEMO_START) },
                    LocalRunner provides rememberRunner(rememberCoroutineScope()),
                    LocalContentColor provides scheme.onSurface,
                ) {
                    MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                        Box(Modifier.fillMaxSize().background(scheme.surface)) {
                            val state = remember { DemoClock().let { InviteState(SampleAgent(it), Sample.friends, InviteShelf(it)) } }
                            InviteLinkSheet(state, DesktopPlatform(), onDismiss = {})
                        }
                    }
                }
            }.use { scene ->
                scene.settle(waitMs = 1500).close()
                var lastMs = -1
                saveVideo("invite-options/$file", scene, DURATION_MS, slowdown = slowdown, startNanos = 1_000_000_000L) { ms ->
                    if (ms == lastMs) return@saveVideo
                    steps.forEach { (at, step) -> if (lastMs < at && ms >= at) step(scene) }
                    lastMs = ms
                }
            }
        }
    }
}
