package app.fresence.ui.app

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.demo.demoPackCode
import app.fresence.model.Agent
import app.fresence.ui.editor.PACK_LINK_PREFIX
import app.fresence.ui.onboarding.sample.sampleModel
import fresence.content.v1.Pack
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class PackLinkLaunchTest : MainClockTest() {
    @Test
    fun launchingFromAPackLinkRevealsThePackOnceItLoads() = runOnMainClock {
        val clock = DemoClock()
        val night = Pack(id = "night", name = "Night shift", layout = sampleModel(clock.now()).me!!.content.main_card!!.layout)
        val served = CompletableDeferred<Pack>()
        val agent = object : Agent by SampleAgent(clock) {
            override suspend fun openPack(code: String): Pack = served.await()
        }
        val links = flowOf(IncomingLink.Pack(PACK_LINK_PREFIX + demoPackCode(night)))
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, BarePlatform(), actions, computer = false, clock = clock, links = links)
        }
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText("Shared set") }
        onNodeWithText("Night shift").assertDoesNotExist()
        served.complete(night)
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText("Night shift") }
    }
}
