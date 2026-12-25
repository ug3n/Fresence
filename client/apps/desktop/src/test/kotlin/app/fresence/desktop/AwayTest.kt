package app.fresence.desktop

import app.fresence.desktop.linux.lockedHintIn
import app.fresence.desktop.windows.WTS_SESSION_LOCK
import app.fresence.desktop.windows.WTS_SESSION_UNLOCK
import app.fresence.desktop.windows.WindowsSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.freedesktop.dbus.types.Variant
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private const val SESSION = "org.freedesktop.login1.Session"
private const val DISPLAY_DIMMED: Byte = 2
private const val WTS_SESSION_LOGON = 5

@OptIn(ExperimentalCoroutinesApi::class)
class AwayTest {
    @Test
    fun theUserIsAwayWhileAnySourceSaysSo() = runTest {
        val logind = MutableStateFlow(false)
        val hyprland = MutableStateFlow(false)
        val seen = mutableListOf<Boolean>()
        val watch = launch { anyAway(logind, hyprland).collect { seen += it } }
        runCurrent()
        hyprland.value = true
        runCurrent()
        logind.value = true
        runCurrent()
        hyprland.value = false
        runCurrent()
        logind.value = false
        runCurrent()
        assertEquals(listOf(false, true, false), seen)
        watch.cancel()
    }

    @Test
    fun aMissingDetectorLeavesTheUserPresent() = runBlocking {
        assertEquals(listOf(false), anyAway(emptyFlow(), emptyFlow()).toList())
    }

    @Test
    fun aCompositorWithoutTheLockRequestIsNotPolled() = runBlocking {
        var reads = 0
        assertEquals(
            emptyList(),
            polledLock(1.seconds) {
                reads++
                null
            }.toList(),
        )
        assertEquals(1, reads)
    }

    @Test
    fun aSocketErrorOnTheFirstLockReadDoesNotEndTheWatch() = runBlocking {
        val replies = ArrayDeque(listOf({ throw IOException("refused") }, { throw IOException("refused") }, { true }))
        assertEquals(listOf(true), polledLock(0.seconds) { replies.removeFirst()() }.take(1).toList())
    }

    @Test
    fun aFailedLockReadAfterAnAnswerCountsAsUnlocked() = runBlocking {
        val replies = ArrayDeque(listOf(true, null, false))
        assertEquals(listOf(true, false, false), polledLock(0.seconds) { replies.removeFirstOrNull() ?: false }.take(3).toList())
    }

    @Test
    fun logindLockedHintIsReadFromTheSessionInterfaceOnly() {
        assertEquals(true, lockedHintIn(SESSION, mapOf("LockedHint" to Variant(true))))
        assertEquals(false, lockedHintIn(SESSION, mapOf("LockedHint" to Variant(false), "IdleHint" to Variant(true))))
        assertNull(lockedHintIn(SESSION, mapOf("IdleHint" to Variant(true))))
        assertNull(lockedHintIn("org.freedesktop.login1.User", mapOf("LockedHint" to Variant(true))))
    }

    @Test
    fun windowsLockAndDisplayOffMakeTheUserAway() {
        val locked = WindowsSession().afterSessionChange(WTS_SESSION_LOCK)
        assertTrue(locked.away)
        assertFalse(locked.afterSessionChange(WTS_SESSION_UNLOCK).away)
        assertEquals(locked, locked.afterSessionChange(WTS_SESSION_LOGON))
        val dark = WindowsSession().afterDisplayState(0)
        assertTrue(dark.away)
        assertFalse(dark.afterDisplayState(DISPLAY_DIMMED).away)
        assertTrue(locked.afterDisplayState(1).away)
    }
}
