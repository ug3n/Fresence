package app.fresence.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.fresence.card.tile.Access
import app.fresence.card.tile.AccessState
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.platform.DeviceAccess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val HINT_TITLE = "Can't turn it on?"
private const val APP_INFO = "App info"

@OptIn(ExperimentalTestApi::class)
class RestrictedHintTest : MainClockTest() {
    private class BlockedAccess(blocked: Boolean) : DeviceAccess {
        var blocked by mutableStateOf(blocked)
        var appInfoOpened = 0

        @Composable
        override fun remember() = AccessState(
            emptySet(),
            emptySet(),
            restrictedHint = blocked,
            openAppInfo = { appInfoOpened++ },
            dismissHint = { blocked = false },
        ) {}
    }

    private fun platformWith(access: DeviceAccess) = object : BarePlatform() {
        override val deviceAccess = access
    }

    @Test
    fun theRestrictedSettingsHintNeverShowsWhenAndroidBlocksAccess() = runEagerOnMainClock {
        val access = BlockedAccess(blocked = true)
        val clock = DemoClock()
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(SampleAgent(clock), "test", actions) {} }
            TestShell(state, platformWith(access), actions, computer = false, clock = clock)
        }

        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText(HINT_TITLE) }
        onNodeWithText(APP_INFO).performClick()

        assertEquals(1, access.appInfoOpened)
        waitUntil(timeoutMillis = UI_WAIT_MS) { !showsText(HINT_TITLE) }
    }

    @Test
    fun theOwnCardAsksForNotificationAccessThatTheDeviceLacks() = runEagerOnMainClock {
        val clock = DemoClock()
        val lacking = object : DeviceAccess {
            @Composable
            override fun remember() = AccessState(setOf(Access.NOTIFICATIONS), emptySet()) {}
        }
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(SampleAgent(clock), "test", actions) {} }
            TestShell(state, platformWith(lacking), actions, computer = false, clock = clock)
        }

        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText("No access") }
    }

    @Test
    fun theHintStaysHiddenWhileAccessIsNotBlocked() = runEagerOnMainClock {
        val clock = DemoClock()
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(SampleAgent(clock), "test", actions) {} }
            TestShell(state, platformWith(BlockedAccess(blocked = false)), actions, computer = false, clock = clock)
        }

        waitUntil(timeoutMillis = UI_WAIT_MS) { showsDescription("Settings") }

        assertFalse(showsText(HINT_TITLE))
        assertTrue(showsDescription("Settings"))
    }
}
