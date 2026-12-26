package app.fresence.lab

import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import app.fresence.BuildConfig
import app.fresence.platform.haptic.HapticProfile

private const val PREFS = "haptic_lab_3"
private const val PAGE = "page"

internal class LabAnswers(context: Context, private val profile: HapticProfile, private val motor: LabMotor) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val picked = mutableStateMapOf<LabEvent, LabSound>()
    private val notes = mutableStateMapOf<LabPage, String>()
    private var savedPage by mutableIntStateOf(prefs.getInt(PAGE, 0))

    /** 0 is the glossary, then [LabPage] in order, then the summary. */
    var page: Int
        get() = savedPage.coerceIn(0, LabPage.entries.size + 1)
        set(value) {
            savedPage = value
            prefs.edit().putInt(PAGE, value).apply()
        }

    init {
        LabEvent.entries.forEach { event ->
            prefs.getString(event.name, null)?.let(LabSound::parse)?.let { picked[event] = it }
        }
        LabPage.entries.forEach { page -> prefs.getString(page.noteKey, null)?.let { notes[page] = it } }
    }

    private val LabPage.noteKey get() = "note_$name"

    fun picked(event: LabEvent): LabSound? = picked[event]

    fun pick(event: LabEvent, sound: LabSound) {
        picked[event] = sound
        prefs.edit().putString(event.name, sound.code).apply()
    }

    fun note(page: LabPage): String = notes[page].orEmpty()

    fun write(page: LabPage, text: String) {
        notes[page] = text
        prefs.edit().putString(page.noteKey, text).apply()
    }

    fun describe(event: LabEvent): String {
        val sound = picked[event]
        val preset = event.variants(motor).firstOrNull { it.sound == sound }
        return when {
            preset != null -> preset.title
            sound == null -> "не выбрано"
            sound == LabSound.App -> "как сейчас"
            sound == LabSound.None -> "без вибрации"
            sound is LabSound.Vendor -> "${catalogTitle(sound.id)}, ${sound.strength.title}"
            else -> "своя"
        }
    }

    fun report(): String = buildString {
        appendLine("haptic lab 3 ${motor.name.lowercase()}: ${Build.MANUFACTURER} ${Build.MODEL}, API ${Build.VERSION.SDK_INT}, ${BuildConfig.VERSION_NAME}")
        appendLine(profile.logFields().joinToString { (name, value) -> "$name=$value" })
        LabPage.entries.forEach { page ->
            page.events.forEach { appendLine("${it.name.lowercase()}: ${picked[it]?.code ?: "-"} (${describe(it)})") }
            if (note(page).isNotBlank()) appendLine("  заметка: ${note(page)}")
        }
    }
}
