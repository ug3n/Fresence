package app.fresence.platform.collect

import android.content.Intent
import android.os.BatteryManager
import app.fresence.service.shouldPublishBattery
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class BatteryTrackerTest {
    private fun intent(status: Int, plugged: Int) = Intent(Intent.ACTION_BATTERY_CHANGED)
        .putExtra(BatteryManager.EXTRA_LEVEL, 76)
        .putExtra(BatteryManager.EXTRA_SCALE, 100)
        .putExtra(BatteryManager.EXTRA_STATUS, status)
        .putExtra(BatteryManager.EXTRA_PLUGGED, plugged)

    @Test
    fun `plugged in with charging on hold reads as charging and unplug flips it`() {
        val held = assertNotNull(
            readBatteryIntent(intent(BatteryManager.BATTERY_STATUS_NOT_CHARGING, BatteryManager.BATTERY_PLUGGED_USB)),
        )
        val unplugged = assertNotNull(
            readBatteryIntent(intent(BatteryManager.BATTERY_STATUS_NOT_CHARGING, 0)),
        )
        assertTrue(held.charging)
        assertFalse(unplugged.charging)
        assertTrue(shouldPublishBattery(held, unplugged, interactive = false))
    }
}
