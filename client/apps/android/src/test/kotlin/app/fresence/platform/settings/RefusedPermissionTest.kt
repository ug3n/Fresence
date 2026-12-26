package app.fresence.platform.settings

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager.PERMISSION_DENIED
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.health.connect.client.HealthConnectClient
import app.fresence.client.RecordingLogger
import app.fresence.model.ClientError
import app.fresence.platform.clip.ClipPermissions
import app.fresence.platform.collect.SleepPermission
import app.fresence.platform.photo.PhotoPicker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.robolectric.annotation.Config as RobolectricConfig

private const val SYSTEM_DIALOG = "android.content.pm.action.REQUEST_PERMISSIONS"

@RunWith(RobolectricTestRunner::class)
@RobolectricConfig(application = Application::class, sdk = [35])
class RefusedPermissionTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java)
    private val activity = controller.get()
    private val clips = ClipPermissions(context)
    private lateinit var photos: PhotoPicker

    @BeforeTest
    fun start() {
        controller.create()
        clips.attach(activity)
        photos = PhotoPicker(activity, RecordingLogger())
        controller.start().resume()
    }

    @AfterTest
    fun stop() {
        scope.cancel()
        controller.pause().stop().destroy()
    }

    @Test
    fun `the first refusal of a clip does not leave the app`() {
        assertFalse(recordClip(rationaleAfter = true))

        assertNull(opened())
    }

    @Test
    fun `a dismissed first dialog of a clip does not leave the app`() {
        assertFalse(recordClip(rationaleAfter = false))

        assertNull(opened())
    }

    @Test
    fun `a clip refused for good is not a dead end`() {
        recordClip(rationaleAfter = true)
        recordClip(rationaleAfter = false)
        assertNull(opened())

        recordClip(rationaleAfter = false)

        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened())
        assertNull(opened())
    }

    @Test
    fun `a clip blocked before anything was remembered is not a dead end`() {
        recordClip(rationaleAfter = false)

        recordClip(rationaleAfter = false)

        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened())
    }

    @Test
    fun `a clip with a refused microphone alone is not a dead end`() {
        shadowOf(context).grantPermissions(Manifest.permission.CAMERA)
        recordClip(rationaleAfter = true)
        recordClip(rationaleAfter = false)

        recordClip(rationaleAfter = false)

        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened())
    }

    @Test
    fun `allowing a clip does not leave the app`() {
        recordClip(rationaleAfter = true)

        assertTrue(recordClip(rationaleAfter = false, allow = true))

        assertNull(opened())
    }

    @Test
    fun `the first refusal of a photo does not leave the app`() {
        refusePhoto(rationaleAfter = true)

        assertNull(opened())
    }

    @Test
    fun `a photo refused for good is not a dead end`() {
        refusePhoto(rationaleAfter = true)
        refusePhoto(rationaleAfter = false)
        assertNull(opened())

        refusePhoto(rationaleAfter = false)

        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened())
    }

    @Test
    fun `a dismissed first dialog of the step counter does not leave the app`() {
        context.openAppDetailsIfBlocked(activity, Manifest.permission.ACTIVITY_RECOGNITION, rationaleBefore = false)

        assertNull(opened())
    }

    @Test
    fun `a sleep tile refused for good is not a dead end`() {
        refuseSleep(rationaleBefore = false, rationaleAfter = true)
        refuseSleep(rationaleBefore = true, rationaleAfter = false)
        assertNull(opened())

        refuseSleep(rationaleBefore = false, rationaleAfter = false)

        assertEquals(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS, opened())
    }

    @Test
    @RobolectricConfig(sdk = [33])
    fun `a sleep tile before Android 14 does not guess a final refusal`() {
        repeat(3) { refuseSleep(rationaleBefore = false, rationaleAfter = false) }

        assertNull(opened())
    }

    private fun refuseSleep(rationaleBefore: Boolean, rationaleAfter: Boolean) {
        shadowOf(context.packageManager).setShouldShowRequestPermissionRationale(SleepPermission, rationaleAfter)
        activity.openHealthConnectIfBlocked(activity, rationaleBefore)
    }

    private fun recordClip(rationaleAfter: Boolean, allow: Boolean = false): Boolean {
        val result = scope.async { clips.request() }
        answer(rationaleAfter, allow)
        return runBlocking { result.await() }
    }

    private fun refusePhoto(rationaleAfter: Boolean) {
        val shot = scope.async { photos.takePhoto() }
        answer(rationaleAfter, allow = false)
        assertFailsWith<ClientError.NotAllowed> { runBlocking { shot.await() } }
    }

    private fun answer(rationaleAfter: Boolean, allow: Boolean) {
        val asked = shadowOf(activity).lastRequestedPermission
        val permissions = asked.requestedPermissions
        permissions.forEach { shadowOf(context.packageManager).setShouldShowRequestPermissionRationale(it, rationaleAfter) }
        if (allow) shadowOf(context).grantPermissions(*permissions)
        val results = IntArray(permissions.size) { if (granted(context, permissions[it])) PERMISSION_GRANTED else PERMISSION_DENIED }
        // Answering past the framework's own dispatch leaves the activity thinking a dialog is still up, and it rejects the next one.
        ReflectionHelpers.setField(activity, "mHasCurrentPermissionsRequest", false)
        activity.onRequestPermissionsResult(asked.requestCode, permissions, results)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun opened(): String? = generateSequence { shadowOf(context).nextStartedActivity }
        .map { it.action }
        .firstOrNull { it != SYSTEM_DIALOG }
}
