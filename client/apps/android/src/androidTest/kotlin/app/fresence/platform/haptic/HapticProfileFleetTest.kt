package app.fresence.platform.haptic

import android.os.VibratorManager
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fresence.platform.log.TAG
import app.fresence.ui.feedback.logBody
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HapticProfileFleetTest {
    @Test
    fun logsTheHapticProfileOfThisPhone() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val vibrator = context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        val profile = readHapticProfile(vibrator, VendorHaptics(context).available)
        Log.i(TAG, logBody("haptic_profile", profile.logFields(), dev = true))
    }
}
