package app.fresence.platform.clip

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.ui.clip.ClipHints
import app.fresence.ui.platform.ClipCamera

internal const val CLIP_PREFS = "clip"
private const val LAST_CAMERA = "last_camera"
private const val CLIPS_TRIED = "clips_tried"

class ClipPrefs(context: Context) {
    private val prefs = context.getSharedPreferences(CLIP_PREFS, Context.MODE_PRIVATE)

    var camera: ClipCamera
        get() = prefs.getString(LAST_CAMERA, null)?.let { name -> ClipCamera.entries.firstOrNull { it.name == name } } ?: ClipCamera.FRONT
        set(value) = prefs.edit().putString(LAST_CAMERA, value.name).apply()

    private var savedHints by mutableStateOf(ClipHints(prefs.getInt(CLIPS_TRIED, 0)))

    var hints: ClipHints
        get() = savedHints
        set(value) {
            savedHints = value
            prefs.edit().putInt(CLIPS_TRIED, value.tried).apply()
        }
}
