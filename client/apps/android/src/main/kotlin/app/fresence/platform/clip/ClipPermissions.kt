package app.fresence.platform.clip

import android.Manifest
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.fresence.platform.photo.ResultLauncher
import app.fresence.platform.photo.Waiting
import app.fresence.platform.settings.granted
import app.fresence.platform.settings.hasCameraPermission
import app.fresence.platform.settings.openAppDetailsIfBlocked
import app.fresence.platform.settings.rationaleShown

private val CLIP_PERMISSIONS = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

private class Asker(val activity: ComponentActivity, val launcher: ResultLauncher<Array<String>, Map<String, Boolean>>)

class ClipPermissions(private val context: Context) {
    private val answers = Waiting<Map<String, Boolean>>()
    private var asker: Asker? = null

    fun attach(activity: ComponentActivity) {
        val attached = Asker(activity, ResultLauncher(activity, RequestMultiplePermissions(), answers))
        asker = attached
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                if (asker === attached) asker = null
            }
        })
    }

    val allGranted: Boolean get() = CLIP_PERMISSIONS.all { granted(context, it) }

    val cameraGranted: Boolean get() = hasCameraPermission(context)

    suspend fun request(): Boolean {
        asker?.launcher?.launch(CLIP_PERMISSIONS)
        return allGranted
    }

    suspend fun requestCamera(): Boolean {
        val camera = Manifest.permission.CAMERA
        val rationaleBefore = asker?.activity.rationaleShown(camera)
        asker?.launcher?.launch(arrayOf(camera))
        context.openAppDetailsIfBlocked(asker?.activity, camera, rationaleBefore)
        return cameraGranted
    }
}
