package app.fresence.platform.collect

import android.app.NotificationManager
import fresence.content.v1.Dnd
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DndTrackerTest {
    @Test
    fun `every filter except all and unknown means dnd`() {
        assertNull(dndOf(NotificationManager.INTERRUPTION_FILTER_ALL))
        assertNull(dndOf(NotificationManager.INTERRUPTION_FILTER_UNKNOWN))
        listOf(
            NotificationManager.INTERRUPTION_FILTER_PRIORITY,
            NotificationManager.INTERRUPTION_FILTER_NONE,
            NotificationManager.INTERRUPTION_FILTER_ALARMS,
        ).forEach { assertEquals(Dnd(), dndOf(it)) }
    }
}
