package app.fresence.platform.photo

import android.Manifest
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultCaller
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import app.fresence.client.runtime.Logger
import app.fresence.model.ClientError
import app.fresence.platform.fileProviderAuthority
import app.fresence.platform.newOutgoingFile
import app.fresence.platform.settings.hasCameraPermission
import app.fresence.platform.settings.requestOrOpenAppDetails
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.flyout_drop_not_photo
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume

private const val PHOTO_PREFIX = "photo"
private const val PHOTO_SUFFIX = ""
private const val SAVED_STATE_KEY = "photo_picker"
private const val SAVED_SHOT = "shot"
private const val VIDEO_MIME_PREFIX = "video/"

private fun outgoingPhoto(context: Context): File = newOutgoingFile(context, PHOTO_PREFIX, PHOTO_SUFFIX)

private suspend fun <T> copyToOutgoing(context: Context, uri: Uri, then: (File) -> T): T = withContext(Dispatchers.IO) {
    val target = outgoingPhoto(context)
    try {
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("photo $uri is unreadable")
        input.use { source -> target.outputStream().use { source.copyTo(it) } }
    } catch (e: Exception) {
        target.delete()
        throw e
    }
    then(target)
}

suspend fun takenPhoto(context: Context, uri: Uri, log: Logger): TakenMedia = copyToOutgoing(context, uri) { file ->
    if (hasPictureBounds(file)) {
        TakenMedia.Photo(file.path)
    } else {
        log.warn("media_pick_not_a_photo", "mime" to context.contentResolver.getType(uri), "bytes" to file.length())
        file.delete()
        TakenMedia.Rejected(Res.string.flyout_drop_not_photo)
    }
}

// The same gate decodeUpright opens with: what fails here could only fail at Send.
private fun hasPictureBounds(file: File): Boolean {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    return bounds.outWidth > 0 && bounds.outHeight > 0
}

// The request a launcher waits on. Shared by the launchers of successive activities, it is answered after a recreation.
class Waiting<O> {
    private var waiting: CancellableContinuation<O>? = null

    suspend fun await(ask: () -> Unit): O = suspendCancellableCoroutine { continuation ->
        waiting?.cancel()
        waiting = continuation
        continuation.invokeOnCancellation { if (waiting === continuation) waiting = null }
        ask()
    }

    fun answer(result: O): Boolean {
        val continuation = waiting ?: return false
        waiting = null
        continuation.resume(result)
        return true
    }
}

class ResultLauncher<I, O>(
    caller: ActivityResultCaller,
    contract: ActivityResultContract<I, O>,
    private val waiting: Waiting<O> = Waiting(),
    unclaimed: (O) -> Unit = {},
) {
    @Suppress("InvalidFragmentVersionForActivityResult")
    private val launcher = caller.registerForActivityResult(contract) { result -> if (!waiting.answer(result)) unclaimed(result) }

    suspend fun launch(input: I): O = waiting.await { launcher.launch(input) }
}

class PhotoPicker(private val activity: ComponentActivity, private val log: Logger) {
    private val recovered = Channel<TakenMedia>(Channel.UNLIMITED)
    val recoveredMedia: Flow<TakenMedia> = recovered.receiveAsFlow()

    private var shot: File? = activity.savedStateRegistry.consumeRestoredStateForKey(SAVED_STATE_KEY)?.getString(SAVED_SHOT)?.let(::File)
    private val cameraPermission = ResultLauncher(activity, RequestPermission())
    private val camera = ResultLauncher(activity, TakePicture()) { taken -> finishShot(taken)?.let { recovered.trySend(TakenMedia.Photo(it.path)) } }
    private val gallery = ResultLauncher(activity, PickVisualMedia()) { uri -> uri?.let(::recoverPick) }

    init {
        activity.savedStateRegistry.registerSavedStateProvider(SAVED_STATE_KEY) { Bundle().apply { putString(SAVED_SHOT, shot?.path) } }
    }

    suspend fun takePhoto(): File? {
        if (!hasCameraPermission(activity)) {
            activity.requestOrOpenAppDetails(activity, Manifest.permission.CAMERA) { cameraPermission.launch(Manifest.permission.CAMERA) }
            if (!hasCameraPermission(activity)) throw ClientError.NotAllowed("camera_denied")
        }
        val target = outgoingPhoto(activity)
        shot = target
        return finishShot(camera.launch(FileProvider.getUriForFile(activity, fileProviderAuthority(activity), target)))
    }

    suspend fun pickFromGallery(): File? =
        gallery.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))?.let { uri -> copyToOutgoing(activity, uri) { it } }

    suspend fun pickPhotoOrVideo(): TakenMedia? = gallery.launch(PickVisualMediaRequest(PickVisualMedia.ImageAndVideo))?.let { picked(it) }

    private suspend fun picked(uri: Uri): TakenMedia = if (isVideo(uri)) TakenMedia.Video(uri.toString()) else takenPhoto(activity, uri, log)

    private fun isVideo(uri: Uri) = activity.contentResolver.getType(uri)?.startsWith(VIDEO_MIME_PREFIX) == true

    private fun finishShot(taken: Boolean): File? {
        val target = shot ?: return null
        shot = null
        if (taken) return target
        target.delete()
        return null
    }

    private fun recoverPick(uri: Uri) {
        activity.lifecycleScope.launch {
            try {
                recovered.send(picked(uri))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("media_pick_recover_failed", cause = e)
            }
        }
    }
}
