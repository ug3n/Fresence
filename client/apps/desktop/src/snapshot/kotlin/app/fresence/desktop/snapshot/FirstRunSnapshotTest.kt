package app.fresence.desktop.snapshot

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.stageAgent
import app.fresence.model.AppModel
import app.fresence.model.GoneReason
import app.fresence.model.SessionState
import app.fresence.ui.app.AppState
import app.fresence.ui.app.Shell
import app.fresence.ui.onboarding.LinkDeviceContent
import app.fresence.ui.onboarding.LinkDeviceUi
import app.fresence.ui.onboarding.LinkProblem
import app.fresence.ui.onboarding.LinkRole
import fresence.local.v1.Config
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import kotlin.test.Test

private const val PHONE_WIDTH = 360
private const val PHONE_HEIGHT = 760
private const val LINK_WIDTH = 800
private const val LINK_HEIGHT = 760
private const val VERSION = "0.30.1"
private const val MIN_VERSION = "0.31"

internal fun sampleDeviceCode(): String = runBlocking { SampleAgent(DemoClock(), AppModel.initial(Config())).newDeviceCode().first() }

@OptIn(ExperimentalTestApi::class)
class FirstRunSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    private val platform = SnapshotPlatform()

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/link-waiting")
    fun linkWaiting() = rule.screen(
        LINK_WIDTH,
        LINK_HEIGHT,
        dark = true,
        make = { LinkDeviceUi(LinkRole.NewDevice, code = sampleDeviceCode()) },
        check = TextsLaidOut,
    ) { ui -> linkDevice(ui) }

    @Test
    @Snapshot("client-rooms-home#home-without-rooms-leads-to-an-invite/code-not-made")
    fun linkOffline() = rule.screen(
        LINK_WIDTH,
        LINK_HEIGHT,
        dark = true,
        make = { LinkDeviceUi(LinkRole.NewDevice, problem = LinkProblem.Offline) },
        check = TextsLaidOut,
    ) { ui -> linkDevice(ui) }

    @Test
    @Snapshot("client-first-run#outdated-version-blocks-the-app/update-required")
    fun updateRequired() = stage(SessionState.UpgradeRequired(MIN_VERSION))

    @Test
    @Snapshot("client-first-run#signed-out-device-starts-over/device-removed")
    fun deviceRemoved() = stage(SessionState.Gone(GoneReason.DeviceRevoked))

    @Composable
    private fun linkDevice(ui: LinkDeviceUi) = LinkDeviceContent(ui, platform, onBack = {}, onDone = {}, onRetry = {}, onType = {}, onAdd = {}, onScan = {})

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
