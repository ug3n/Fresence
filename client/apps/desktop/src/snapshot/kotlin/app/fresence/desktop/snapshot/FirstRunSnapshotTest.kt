package app.fresence.desktop.snapshot

import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.demo.DemoClock
import app.fresence.desktop.stageAgent
import app.fresence.model.GoneReason
import app.fresence.model.SessionState
import app.fresence.ui.app.AppState
import app.fresence.ui.app.Shell
import org.junit.Rule
import kotlin.test.Test

private const val PHONE_WIDTH = 360
private const val PHONE_HEIGHT = 760
private const val VERSION = "0.30.1"
private const val MIN_VERSION = "0.31"

@OptIn(ExperimentalTestApi::class)
class FirstRunSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    @Test
    @Snapshot("client-first-run#outdated-version-blocks-the-app/update-required")
    fun updateRequired() = stage(SessionState.UpgradeRequired(MIN_VERSION))

    @Test
    @Snapshot("client-first-run#signed-out-device-starts-over/device-removed")
    fun deviceRemoved() = stage(SessionState.Gone(GoneReason.DeviceRevoked))

    private fun stage(session: SessionState) = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark = true,
        make = { scope -> AppState(stageAgent(session), VERSION, scope) {} },
        check = TextsLaidOut,
    ) { state ->
        Shell(state, ShellPlatform(), rememberCoroutineScope(), computer = false, clock = DemoClock())
    }
}
