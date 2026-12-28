package app.fresence.ui.room

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LeftRoomAttachedTest {
    private val drawn = mutableStateOf(true)
    private val resting = mutableStateOf(true)
    private val page = PagerSlot(drawn, mounted = 0)

    @Test
    fun aRoomJustLeftStaysAttachedUntilTheRoomsRest() = runTest {
        follow()
        change { resting.value = false }
        change { drawn.value = false }
        assertTrue(page.attached.value)
        change { resting.value = true }
        assertFalse(page.attached.value)
    }

    @Test
    fun aTouchThatDoesNotReachTheNextRoomDoesNotAttachIt() = runTest {
        drawn.value = false
        follow()
        change { resting.value = false }
        assertFalse(page.attached.value)
    }

    private fun TestScope.follow() {
        backgroundScope.launch { page.attachUntilRest(drawn) { resting.value } }
        runCurrent()
    }

    private fun TestScope.change(edit: () -> Unit) {
        edit()
        Snapshot.sendApplyNotifications()
        runCurrent()
    }
}
