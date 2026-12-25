package app.fresence.desktop.linux

import app.fresence.client.RecordingLogger
import app.fresence.client.runtime.Backoff
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.awt.Point
import java.awt.Rectangle
import java.io.BufferedReader
import java.io.IOException
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

private val Clients = Json.parseToJsonElement(
    """[
      {"address": "0x1", "pid": 11, "title": "Fresence", "workspace": {"id": 2, "name": "2"}, "pinned": false},
      {"address": "0x2", "pid": 42, "title": "Fresence flyout", "workspace": {"id": 2, "name": "2"}, "pinned": false},
      {"address": "0x3", "pid": 42, "title": "Fresence", "workspace": {"id": 7, "name": "7"}, "pinned": true}
    ]""",
).jsonArray

private val TwoMonitors = Json.parseToJsonElement(
    """[
      {"name": "DP-1", "activeWorkspace": {"id": 1, "name": "1"}, "specialWorkspace": {"id": -98, "name": "special:term"}},
      {"name": "HDMI-A-1", "activeWorkspace": {"id": 5, "name": "5"}, "specialWorkspace": {"id": 0, "name": ""}}
    ]""",
).jsonArray

private val Laptop = Json.parseToJsonElement(
    """{"x": 0, "y": 0, "width": 2880, "height": 1800, "scale": 1.6, "reserved": [0, 40, 0, 0], "focused": true}""",
).jsonObject

class HyprlandTest {
    @Test
    fun theWorkspaceNamesOfEveryMonitorAreShown() {
        assertEquals(setOf("1", "special:term", "5"), Hyprland.shownWorkspaceNames(TwoMonitors))
    }

    @Test
    fun hyprlandLockReplies() {
        assertEquals(true, Hyprland.lockedReply("""{"locked": true}"""))
        assertEquals(false, Hyprland.lockedReply("""{"locked": false}"""))
        assertNull(Hyprland.lockedReply("unknown request"))
    }

    @Test
    fun readsTheZeroScalingOption() {
        assertTrue(Hyprland.zeroScaling("""{"option": "xwayland:force_zero_scaling", "bool": true, "set": true}"""))
        assertTrue(Hyprland.zeroScaling("""{"option": "xwayland:force_zero_scaling", "int": 1, "set": true}"""))
        assertFalse(Hyprland.zeroScaling("""{"option": "xwayland:force_zero_scaling", "bool": false, "set": false}"""))
        assertFalse(Hyprland.zeroScaling(null))
    }

    @Test
    fun anUnscaledXwaylandWorkAreaIsInPhysicalPixels() {
        assertEquals(Rectangle(0, 64, 2880, 1736), Hyprland.usableArea(Laptop, unscaled = true))
        assertEquals(Rectangle(0, 40, 1800, 1085), Hyprland.usableArea(Laptop, unscaled = false))
    }

    @Test
    fun theCompositorCursorMapsToUnscaledXwaylandPixels() {
        assertEquals(Point(1600, 800), Hyprland.xwaylandPoint(Point(1000, 500), listOf(Laptop)))
    }

    @Test
    fun hyprlandWithoutUwsmNeedsTheSignatureAndNoAutostartTarget() {
        val hyprland = mapOf("HYPRLAND_INSTANCE_SIGNATURE" to "abc")::get
        assertTrue(hyprlandWithoutUwsm(hyprland) { false })
        assertFalse(hyprlandWithoutUwsm(hyprland) { true })
        assertFalse(hyprlandWithoutUwsm({ null }) { false })
    }

    @Test
    fun workspaceAndMonitorEventsTriggerARecheck() {
        listOf("workspacev2>>2,2", "activespecial>>special:term,DP-1", "movewindowv2>>55aa,2,2", "focusedmon>>DP-1,1").forEach {
            assertTrue(Hyprland.movesWorkspaces(it), it)
        }
        listOf("activewindow>>kitty,~", "windowtitlev2>>55aa,nvim").forEach { assertFalse(Hyprland.movesWorkspaces(it), it) }
    }

    @Test
    fun theOwnWindowIsTheClientOfThisPidWithItsTitleAndItsPin() {
        assertEquals(Spot("0x3", "7", pinned = true), Hyprland.ownSpot(Clients, "Fresence", pid = 42))
        assertNull(Hyprland.ownSpot(Clients, "Fresence", pid = 43))
    }

    @Test
    fun aDroppedEventSocketIsAnnouncedLoggedAndOpenedAgain() = runTest {
        val log = RecordingLogger()
        val readers = ArrayDeque<() -> BufferedReader>(
            listOf(
                { throw IOException("refused") },
                { BufferedReader(StringReader("workspacev2>>2,2\nopenwindow>>55aa,3,fresence,Fresence\n")) },
                { BufferedReader(StringReader("workspacev2>>3,3\n")) },
            ),
        )
        val opens = reconnecting({ readers.removeFirst()() }, Backoff(1.milliseconds, 1.milliseconds, jitter = false), log).take(6).toList()
        assertEquals(
            listOf(EVENTS_ENDED, "workspacev2>>2,2", "openwindow>>55aa,3,fresence,Fresence", EVENTS_ENDED, "workspacev2>>3,3", EVENTS_ENDED),
            opens,
        )
        assertEquals(
            listOf("warn:desktop_hyprland_events_failed", "warn:desktop_hyprland_events_ended"),
            log.events.take(2),
        )
    }
}
