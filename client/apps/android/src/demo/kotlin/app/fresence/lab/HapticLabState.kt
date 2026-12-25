package app.fresence.lab

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibratorManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.BuildConfig
import app.fresence.platform.haptic.VendorHaptics
import app.fresence.platform.haptic.effect
import app.fresence.uikit.Haptics
import java.util.concurrent.Executors

internal class LabPlayer(context: Context, private val app: Haptics) {
    private val executor = Executors.newSingleThreadExecutor()
    private val vendor = VendorHaptics(context)
    private val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator

    fun play(sound: LabSound, strength: Strength) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        when (sound) {
            is LabSound.App -> app.play(sound.haptic)
            is LabSound.Oplus -> executor.execute { vendor.play(sound.id, strength.level) }
            is LabSound.Android -> executor.execute {
                sound.rendering.effect()?.let { vibrator.vibrate(it, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)) }
            }
        }
    }

    fun stop() = app.stop()

    fun close() = executor.shutdown()
}

internal class LabAnswers(context: Context) {
    private val prefs = context.getSharedPreferences("haptic_lab_2", Context.MODE_PRIVATE)
    private val picked = mutableStateMapOf<LabEvent, LabPick>()
    private val tried = mutableStateMapOf<LabEvent, Set<String>>()

    var note by mutableStateOf(prefs.getString(NOTE, null).orEmpty())
        private set

    init {
        LabEvent.entries.forEach { event ->
            val strength = prefs.getString(event.strengthKey, null)?.let(Strength::valueOf) ?: Strength.MEDIUM
            prefs.getString(event.name, null)?.let { picked[event] = LabPick(it, strength) }
            tried[event] = prefs.getStringSet(event.triedKey, null).orEmpty().toSet()
        }
    }

    private val LabEvent.triedKey get() = "${name}_tried"
    private val LabEvent.strengthKey get() = "${name}_strength"

    fun picked(event: LabEvent): LabPick? = picked[event]

    fun pick(event: LabEvent, pick: LabPick) {
        picked[event] = pick
        val all = tried[event].orEmpty() + pick.label
        tried[event] = all
        prefs.edit()
            .putString(event.name, pick.variant)
            .putString(event.strengthKey, pick.strength.name)
            .putStringSet(event.triedKey, all)
            .apply()
    }

    fun write(text: String) {
        note = text
        prefs.edit().putString(NOTE, text).apply()
    }

    fun report(): String = buildString {
        appendLine("haptic lab 2: ${Build.MANUFACTURER} ${Build.MODEL}, API ${Build.VERSION.SDK_INT}, ${BuildConfig.VERSION_NAME}")
        LabEvent.entries.forEach { event ->
            appendLine("${event.name.lowercase()}: ${picked[event]?.label ?: "-"} (tried ${tried[event].orEmpty().sorted().joinToString().ifEmpty { "-" }})")
        }
        if (note.isNotBlank()) appendLine("note: $note")
    }

    private companion object {
        const val NOTE = "note"
    }
}
