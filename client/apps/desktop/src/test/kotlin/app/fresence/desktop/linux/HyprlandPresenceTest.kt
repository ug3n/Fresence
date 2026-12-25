package app.fresence.desktop.linux

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.window.WindowState
import app.fresence.client.RecordingLogger
import app.fresence.desktop.AppWindowState
import app.fresence.desktop.OwnWindow
import app.fresence.desktop.WindowPresence
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val Own = OwnWindow(wmClass = "fresence", title = "Fresence")

private const val UNMATCHED = "warn:desktop_window_presence_unmatched"

private class Rig(scope: TestScope, var shown: Set<String>, located: Spot? = null) {
    private val scheduler = scope.testScheduler
    val events = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val log = RecordingLogger()
    val queries = AtomicInteger()
    val locates = AtomicInteger()
    var gate: CompletableDeferred<Unit>? = null
    val window = AppWindowState(opensWindow = false, WindowState(), zoom = 1f)
    val presence = WindowPresence(window, scope.backgroundScope) { onScreen ->
        workspaceShown(
            events = events,
            onScreen = onScreen,
            own = Own,
            visible = {
                queries.incrementAndGet()
                gate?.await()
                shown
            },
            locate = {
                locates.incrementAndGet()
                located
            },
            log = log,
        )
    }

    val seen get() = presence.seen.value

    fun settle() {
        Snapshot.sendApplyNotifications()
        scheduler.runCurrent()
    }

    fun emit(vararg lines: String) {
        settle()
        lines.forEach { events.tryEmit(it) }
        settle()
    }

    fun open() {
        window.open()
        settle()
    }

    fun hide() {
        window.hide()
        settle()
    }
}

class HyprlandPresenceTest {
    @Test
    fun aWindowMappedOntoABackgroundWorkspaceReadsAsNotSeen() = runTest {
        val r = Rig(this, shown = setOf("1", "5"))
        r.emit("openwindow>>55aa,3,fresence,Fresence")
        r.open()
        assertFalse(r.seen)
        assertEquals(1, r.queries.get())
        assertEquals(0, r.locates.get())
    }

    @Test
    fun aWindowMappedOntoAShownWorkspaceReadsAsSeen() = runTest {
        val r = Rig(this, shown = setOf("1", "5"))
        r.emit("openwindow>>55aa,5,fresence,Fresence")
        r.open()
        assertTrue(r.seen)
        assertEquals(1, r.queries.get())
    }

    @Test
    fun switchingTheWorkspaceOrMovingTheWindowFollowsTheEventsWithoutListingTheWindows() = runTest {
        val r = Rig(this, shown = setOf("1"))
        r.emit("openwindow>>55aa,3,fresence,Fresence")
        r.open()
        assertFalse(r.seen)
        r.shown = setOf("3")
        r.emit("workspacev2>>3,3")
        assertTrue(r.seen)
        r.emit("movewindowv2>>55aa,2,2")
        assertFalse(r.seen)
        assertEquals(0, r.locates.get())
    }

    @Test
    fun aPinnedWindowIsSeenOnEveryWorkspace() = runTest {
        val r = Rig(this, shown = setOf("1"))
        r.emit("openwindow>>55aa,3,fresence,Fresence")
        r.open()
        assertFalse(r.seen)
        r.emit("pin>>55aa,1")
        assertTrue(r.seen)
        r.emit("pin>>55aa,0")
        assertFalse(r.seen)
    }

    @Test
    fun aWindowOfAnotherClassOrTitleIsNotTheWindow() = runTest {
        val r = Rig(this, shown = setOf("1"))
        r.emit("openwindow>>55bb,3,brave-browser,Fresence", "openwindow>>55cc,3,fresence,Fresence flyout")
        r.open()
        assertTrue(r.seen)
        assertEquals(0, r.queries.get())
    }

    @Test
    fun aHiddenWindowAsksTheCompositorNothing() = runTest {
        val r = Rig(this, shown = setOf("1"))
        r.emit("openwindow>>55aa,3,fresence,Fresence", "workspacev2>>2,2")
        assertFalse(r.seen)
        assertEquals(0, r.queries.get())
        assertEquals(0, r.locates.get())
    }

    @Test
    fun aWindowShownAgainFollowsTheAddressItOpenedWith() = runTest {
        val r = Rig(this, shown = setOf("1"))
        r.emit("openwindow>>55aa,1,fresence,Fresence")
        r.open()
        assertTrue(r.seen)
        r.hide()
        assertFalse(r.seen)
        r.emit("openwindow>>66bb,3,fresence,Fresence")
        r.open()
        assertFalse(r.seen)
        r.emit("movewindowv2>>55aa,1,1")
        assertFalse(r.seen)
        r.emit("movewindowv2>>66bb,1,1")
        assertTrue(r.seen)
    }

    @Test
    fun aSlowCompositorAnswerDoesNotHoldTheNextOneBack() = runTest {
        val r = Rig(this, shown = setOf("1"))
        r.gate = CompletableDeferred()
        r.emit("openwindow>>55aa,3,fresence,Fresence")
        r.open()
        assertEquals(1, r.queries.get())
        r.gate = null
        r.shown = setOf("3")
        r.emit("workspacev2>>3,3")
        assertTrue(r.seen)
        assertEquals(2, r.queries.get())
    }

    @Test
    fun theClosingOfAnotherWindowChangesNothing() = runTest {
        val r = Rig(this, shown = setOf("1"))
        r.emit("openwindow>>55aa,3,fresence,Fresence")
        r.open()
        val before = r.queries.get()
        r.emit("closewindow>>99ff")
        assertFalse(r.seen)
        assertEquals(before, r.queries.get())
    }

    @Test
    fun aShortOrEmptyOpenwindowPayloadIsIgnored() = runTest {
        val r = Rig(this, shown = setOf("1"))
        r.emit("openwindow>>55aa,3", "openwindow>>", "openwindow>>55aa,3,fresence", "openwindow")
        r.open()
        assertTrue(r.seen)
        assertEquals(0, r.queries.get())
    }

    @Test
    fun theEndOfTheEventsReadsAsSeenUntilTheWindowIsOpenedAgain() = runTest {
        val r = Rig(this, shown = setOf("1"))
        r.emit("openwindow>>55aa,3,fresence,Fresence")
        r.open()
        assertFalse(r.seen)
        r.emit(EVENTS_ENDED)
        assertTrue(r.seen)
        r.emit("openwindow>>66bb,3,fresence,Fresence")
        assertFalse(r.seen)
    }

    @Test
    fun aWindowWhoseOpenEventWasMissedIsFoundOnceThroughTheCompositor() = runTest {
        val r = Rig(this, shown = setOf("1"), located = Spot("55aa", "3"))
        r.open()
        assertFalse(r.seen)
        assertEquals(1, r.locates.get())
        assertEquals(1, r.queries.get())
        r.emit("movewindowv2>>55aa,1,1")
        assertTrue(r.seen)
        assertEquals(1, r.locates.get())
        assertFalse(UNMATCHED in r.log.events)
    }

    @Test
    fun aWindowFoundThroughTheCompositorKeepsItsPin() = runTest {
        val r = Rig(this, shown = setOf("1"), located = Spot("55aa", "3", pinned = true))
        r.open()
        assertTrue(r.seen)
        assertEquals(0, r.queries.get())
    }

    @Test
    fun aWindowNobodyFindsIsLoggedOnceAndReadsAsSeen() = runTest {
        val r = Rig(this, shown = setOf("1"), located = null)
        r.open()
        assertTrue(r.seen)
        r.emit("workspacev2>>2,2", "workspacev2>>3,3")
        assertTrue(r.seen)
        assertEquals(1, r.locates.get())
        assertEquals(1, r.log.events.count { it == UNMATCHED })
    }
}
