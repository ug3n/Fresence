package app.fresence.desktop.restart

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.window.WindowState
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import app.fresence.desktop.AppWindowState
import app.fresence.desktop.ProcessLog
import app.fresence.desktop.TrayPresence
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class MemoryRestartTest {
    private val shown = MutableStateFlow(UiShown(window = false, flyout = false))
    private var blocked: String? = null
    private var starts = true
    private var restarts = 0

    private fun TestScope.watch() {
        val restart = MemoryRestart(ProcessLog, { blocked }, {
            restarts++
            starts
        }, after = 10.minutes, recheck = 1.minutes)
        backgroundScope.launch { restart.run(shown) }
        runCurrent()
    }

    private fun TestScope.show(window: Boolean, flyout: Boolean = false) {
        shown.value = UiShown(window, flyout)
        runCurrent()
    }

    private fun TestScope.pass(minutes: Int) {
        advanceTimeBy(minutes.minutes + 1.seconds)
    }

    @Test
    fun aWindowHiddenForTenMinutesRestartsOnce() = runTest {
        watch()
        show(window = true)
        show(window = false)
        pass(9)
        assertEquals(0, restarts)
        pass(1)
        pass(60)
        assertEquals(1, restarts)
    }

    @Test
    fun openingTheWindowOrTheFlyoutStartsTheWaitOver() = runTest {
        watch()
        show(window = true)
        show(window = false)
        pass(9)
        show(window = true)
        pass(30)
        show(window = false)
        pass(9)
        show(window = false, flyout = true)
        pass(30)
        assertEquals(0, restarts)
        show(window = false)
        pass(10)
        assertEquals(1, restarts)
    }

    @Test
    fun aProcessThatNeverShowedItsWindowStaysAsItIs() = runTest {
        watch()
        pass(60)
        show(window = false, flyout = true)
        show(window = false)
        pass(60)
        assertEquals(0, restarts)
    }

    // A scene starts the global snapshot manager the application uses, application{} itself needs a display.
    @Test
    fun aHiddenWindowIsSeenWithNothingComposingIt() {
        val app = AppWindowState(opensWindow = true, WindowState(), zoom = 1f)
        val restarted = CompletableDeferred<Unit>()
        val restart = MemoryRestart(ProcessLog, { null }, {
            restarted.complete(Unit)
            true
        }, after = 50.milliseconds)
        val scene = ImageComposeScene(1, 1, coroutineContext = Dispatchers.Swing) {}
        try {
            runBlocking(Dispatchers.Swing) {
                val watch = launch { restart.run(snapshotFlow { UiShown(app.visible, app.flyoutOpen) }) }
                delay(200.milliseconds)
                app.hide()
                withTimeout(20.seconds) { restarted.await() }
                watch.cancel()
            }
        } finally {
            scene.close()
        }
    }

    @Test
    fun aBlockedRestartWaitsAndARefusedStartIsTriedAgain() = runTest {
        blocked = "sending"
        starts = false
        watch()
        show(window = true)
        show(window = false)
        pass(20)
        assertEquals(0, restarts)
        blocked = null
        pass(2)
        assertTrue(restarts >= 2)
        starts = true
        pass(2)
        val done = restarts
        pass(30)
        assertEquals(done, restarts)
    }

    @Test
    fun everyReasonBlocksOnItsOwn() {
        val rest = RestartFacts(
            TrayPresence.SHOWN,
            account = true,
            sending = false,
            keyringNotice = false,
            layerOpen = false,
            consentAsked = false,
            updating = false,
            encoding = false,
        )
        assertNull(rest.blocker())
        val reasons = listOf(
            rest.copy(tray = TrayPresence.MISSING),
            rest.copy(tray = TrayPresence.LOADING),
            rest.copy(account = false),
            rest.copy(sending = true),
            rest.copy(keyringNotice = true),
            rest.copy(layerOpen = true),
            rest.copy(consentAsked = true),
            rest.copy(updating = true),
            rest.copy(encoding = true),
        ).map { it.blocker() }
        assertEquals(listOf("no_tray", "no_tray", "no_account", "sending", "keyring", "layer_open", "api_consent", "update", "encoding"), reasons)
    }

    @Test
    fun aPageOrSheetAboveHomeIsSeenAsOpen() {
        val dispatcher = NavigationEventDispatcher()
        val layers = OpenLayersInput()
        dispatcher.addInput(layers)
        val sheet = object : NavigationEventHandler<NavigationEventInfo>(NavigationEventInfo.None, isBackEnabled = false) {}
        dispatcher.addHandler(sheet)
        assertFalse(layers.open)
        sheet.isBackEnabled = true
        assertTrue(layers.open)
        sheet.remove()
        assertFalse(layers.open)
    }
}
