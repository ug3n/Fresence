package app.fresence.platform.settings

import android.app.Application
import android.app.NotificationManager
import android.content.ComponentName
import app.fresence.platform.collect.MediaNotificationListenerService
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.robolectric.annotation.Config as RobolectricConfig

@RunWith(RobolectricTestRunner::class)
@RobolectricConfig(application = Application::class, sdk = [35])
class NotificationAccessTest {
    private val context: Application = RuntimeEnvironment.getApplication()

    @Test
    fun musicIsReadFromTheMomentTheSystemGrantsNotificationAccess() {
        assertFalse(hasNotificationAccess(context))
        val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))

        notifications.setNotificationListenerAccessGranted(ComponentName(context, MediaNotificationListenerService::class.java), true)

        assertTrue(hasNotificationAccess(context))
    }
}
