package app.fresence.desktop.explore

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.card.tile.Access
import app.fresence.card.tile.AccessState
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.saveMockup
import app.fresence.desktop.settle
import app.fresence.desktop.useRenderImageLoader
import app.fresence.ui.app.AppState
import app.fresence.ui.app.Shell
import app.fresence.ui.platform.DeviceAccess
import app.fresence.ui.platform.Platform
import app.fresence.uikit.DynamicColors
import app.fresence.uikit.theme.fallbackColorScheme
import kotlin.test.Test

private const val SCALE = 2f
private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SETTLE_MS = 1500L

// The real Shell on the sample room with Android blocking notification access: the restricted-settings dialog over home, `restricted-hint/phone.png`.
class RestrictedHintMockups {
    init {
        useRenderImageLoader()
    }

    private class BlockedPlatform : Platform by DesktopPlatform() {
        override val dynamicColors = object : DynamicColors {
            @Composable
            override fun scheme(dark: Boolean) = fallbackColorScheme(dark = true)
        }

        override val deviceAccess = object : DeviceAccess {
            @Composable
            override fun remember() = AccessState(setOf(Access.NOTIFICATIONS), emptySet(), restrictedHint = true) {}
        }
    }

    @Test
    fun hintOverHome() {
        ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
            val scope = rememberCoroutineScope()
            val clock = remember { DemoClock() }
            val state = remember { AppState(SampleAgent(clock), "render", scope) {} }
            Shell(state, BlockedPlatform(), scope, computer = false, clock = clock)
        }.use { saveMockup("restricted-hint/phone", it.settle(waitMs = SETTLE_MS)) }
    }
}
