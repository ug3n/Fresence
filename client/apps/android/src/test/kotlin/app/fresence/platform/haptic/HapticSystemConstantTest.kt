package app.fresence.platform.haptic

import android.app.Application
import android.content.Context
import android.os.VibrationEffect.Composition
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.ui.hapticfeedback.HapticFeedback
import app.fresence.client.RecordingLogger
import app.fresence.uikit.HapticToken
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.Executor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Compose keeps its View-backed HapticFeedback internal; this is the instance LocalHapticFeedback gives on Android.
private fun platformHapticFeedback(view: View): HapticFeedback =
    Class.forName("androidx.compose.ui.hapticfeedback.PlatformHapticFeedback").getConstructor(View::class.java).newInstance(view) as HapticFeedback

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HapticSystemConstantTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val vibrator: Vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
    private val queue = ArrayDeque<Runnable>()

    private fun richEngine(): RichHaptics {
        shadowOf(vibrator).setHasAmplitudeControl(true)
        shadowOf(vibrator).setSupportedPrimitives(listOf(Composition.PRIMITIVE_CLICK, Composition.PRIMITIVE_TICK))
        return RichHaptics(context, RecordingLogger(), Executor { queue.addLast(it) }).also {
            while (queue.isNotEmpty()) queue.removeFirst().run()
        }
    }

    @Test
    @Config(sdk = [34])
    fun richTokensPlayTheirPlatformConstantOnApi34() {
        val engine = richEngine()
        val view = View(context)
        val compose = platformHapticFeedback(view)
        val played = HapticToken.entries.associateWith { token ->
            if (engine.play(token)) {
                null
            } else {
                compose.performHapticFeedback(token.compose!!)
                shadowOf(view).lastHapticFeedbackPerformed()
            }
        }
        assertEquals(
            mapOf(
                HapticToken.TICK to HapticFeedbackConstants.SEGMENT_TICK,
                HapticToken.FREQUENT_TICK to HapticFeedbackConstants.SEGMENT_FREQUENT_TICK,
                HapticToken.CLICK to null,
                HapticToken.HEAVY to null,
                HapticToken.CONFIRM to null,
                HapticToken.REJECT to null,
                HapticToken.THRESHOLD_ON to HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE,
                HapticToken.THRESHOLD_OFF to HapticFeedbackConstants.SEGMENT_FREQUENT_TICK,
                HapticToken.TOGGLE_ON to null,
                HapticToken.TOGGLE_OFF to null,
                HapticToken.LAND to null,
                HapticToken.RISE to null,
            ),
            played,
        )
    }

    @Test
    @Config(sdk = [33])
    fun everyTokenPlaysThroughTheEngineOnApi33() {
        val engine = richEngine()
        assertTrue(HapticToken.entries.all(engine::play))
    }
}
