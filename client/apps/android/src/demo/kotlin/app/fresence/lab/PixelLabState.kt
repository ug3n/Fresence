package app.fresence.lab

import android.content.Context
import android.os.Build
import android.os.VibratorManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.BuildConfig
import app.fresence.platform.haptic.HapticProfile
import app.fresence.platform.haptic.readHapticProfile

private const val NOTE = "note"

internal fun pixelProfile(context: Context): HapticProfile =
    readHapticProfile(context.getSystemService(VibratorManager::class.java).defaultVibrator, vendor = false)

internal class PixelAnswers(context: Context, private val profile: HapticProfile) {
    private val prefs = context.getSharedPreferences("haptic_lab_pixel", Context.MODE_PRIVATE)
    private val picked = mutableStateMapOf<PixelEvent, PixelSound>()

    var note by mutableStateOf(prefs.getString(NOTE, null).orEmpty())
        private set

    init {
        PixelEvent.entries.forEach { event ->
            prefs.getString(event.name, null)?.let(PixelSound::parse)?.let { picked[event] = it }
        }
    }

    fun picked(event: PixelEvent): PixelSound? = picked[event]

    fun pick(event: PixelEvent, sound: PixelSound) {
        picked[event] = sound
        prefs.edit().putString(event.name, sound.code).apply()
    }

    fun write(text: String) {
        note = text
        prefs.edit().putString(NOTE, text).apply()
    }

    fun report(): String = buildString {
        appendLine("haptic lab pixel: ${Build.MANUFACTURER} ${Build.MODEL}, API ${Build.VERSION.SDK_INT}, ${BuildConfig.VERSION_NAME}")
        appendLine(profile.logFields().joinToString { (name, value) -> "$name=$value" })
        PixelEvent.entries.forEach { appendLine("${it.name.lowercase()}: ${picked[it]?.code ?: "-"}") }
        if (note.isNotBlank()) appendLine("note: $note")
    }
}
