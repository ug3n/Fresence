package app.fresence

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import app.fresence.platform.clip.SilentLog
import app.fresence.platform.qr.QrScanActivity
import app.fresence.ui.platform.AppIcon
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAppTask

class IconActivity : ComponentActivity() {
    internal lateinit var icons: AndroidAppIcons

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        icons = AndroidAppIcons(this, SilentLog)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class AppIconsTest {
    private val context = RuntimeEnvironment.getApplication()

    private fun setting(alias: String) = context.packageManager.getComponentEnabledSetting(ComponentName(context, "app.fresence.$alias"))

    @Test
    fun aPendingIconSwitchWaitsOutAFontSizeChangeAndAppliesWhenTheAppIsHidden() {
        val controller = Robolectric.buildActivity(IconActivity::class.java).setup()
        controller.get().icons.select(AppIcon.GHOST)

        RuntimeEnvironment.setFontScale(1.3f)
        controller.configurationChange()

        assertEquals("the alias the task started from", PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, setting("MainActivity"))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, setting("GhostIcon"))
        assertEquals(AppIcon.GHOST, controller.get().icons.current.value)

        controller.pause().stop()

        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, setting("MainActivity"))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, setting("GhostIcon"))
    }

    @Test
    fun aPendingIconSwitchDoesNotCloseTheAppUnderTheQrScanner() {
        val controller = Robolectric.buildActivity(IconActivity::class.java).setup()
        val activity = controller.get()
        activity.icons.select(AppIcon.WREATH)

        putOnTop(activity, QrScanActivity::class.java)
        controller.pause().stop()

        assertEquals("the alias the task started from", PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, setting("MainActivity"))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, setting("WreathIcon"))

        controller.restart().start().resume()
        putOnTop(activity, IconActivity::class.java)
        controller.pause().stop()

        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, setting("MainActivity"))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, setting("WreathIcon"))
    }

    private fun putOnTop(activity: Activity, top: Class<out Activity>) {
        val info = ActivityManager.RecentTaskInfo().apply {
            taskId = activity.taskId
            topActivity = ComponentName(activity, top)
        }
        val task = ShadowAppTask.newInstance()
        shadowOf(task).setTaskInfo(info)
        shadowOf(activity.getSystemService(ActivityManager::class.java)).setAppTasks(listOf(task))
    }
}
