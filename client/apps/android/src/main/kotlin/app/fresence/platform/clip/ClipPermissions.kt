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
import app.fresence.platform.settings.requestOrOpenAppDetails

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
        ask(*CLIP_PERMISSIONS)
        return allGranted
    }

    suspend fun requestCamera(): Boolean {
        ask(Manifest.permission.CAMERA)
        return cameraGranted
    }

    private suspend fun ask(vararg permissions: String) {
        val asked = asker ?: return
        context.requestOrOpenAppDetails(asked.activity, *permissions) { asked.launcher.launch(arrayOf(*permissions)) }
    }
}
