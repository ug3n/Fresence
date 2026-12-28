package app.fresence.ui.layer

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PageRecordingTest {
    private val shown = mutableStateOf(true)
    private val resting = mutableStateOf(false)
    private val page = PageRecording(shown::value)

    @Test
    fun aPageJustHiddenStaysAttachedUntilTheScreenRests() = runTest {
        follow()
        change { shown.value = false }
        assertTrue(page.attached)
        change { resting.value = true }
        assertFalse(page.attached)
    }

    @Test
    fun aPageThatLeftTheFrameIsRecordedAnewAfterTheFrameWithoutIt() = runTest {
        follow()
        change { shown.value = false }
        change { resting.value = true }
        assertEquals(0, page.renewals, "the frame that drops the recordings has not been drawn yet")
        frameWithoutThePage()
        assertEquals(1, page.renewals)
    }

    @Test
    fun aPageShownAgainBeforeTheRestKeepsItsRecordings() = runTest {
        follow()
        change { shown.value = false }
        change { shown.value = true }
        change { resting.value = true }
        frameWithoutThePage()
        assertTrue(page.attached)
        assertEquals(0, page.renewals)
    }

    @Test
    fun aPageNeverShownIsNotAttached() = runTest {
        shown.value = false
        follow()
        change { resting.value = true }
        frameWithoutThePage()
        assertFalse(page.attached)
        assertEquals(0, page.renewals)
    }

    private fun TestScope.follow() {
        backgroundScope.launch { page.follow { snapshotFlow { resting.value }.first { it } } }
        runCurrent()
    }

    private fun TestScope.change(edit: () -> Unit) {
        edit()
        Snapshot.sendApplyNotifications()
        runCurrent()
    }

    private fun TestScope.frameWithoutThePage() {
        page.leftOutOfFrame()
        runCurrent()
    }
}
