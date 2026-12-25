package app.fresence

import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.RequiresApi
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalHapticFeedback
import app.fresence.platform.haptic.PlayMeasure
import app.fresence.platform.haptic.accelerometerSamples
import app.fresence.platform.haptic.idleLevel
import app.fresence.platform.haptic.measurePlay
import app.fresence.platform.haptic.sampleRateHz
import app.fresence.ui.platform.AccelerometerSample
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticToken
import app.fresence.uikit.Haptics
import app.fresence.uikit.attempt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Collections
import java.util.Locale
import kotlin.time.Duration

private const val IDLE_MS = 1_000L
private const val GAP_MS = 600L
private const val DEFAULT_PLAYS = 5
private const val NANOS_PER_MS = 1_000_000L

// Started with `adb shell am start -n <package>/app.fresence.DevHapticProbeActivity` with the phone flat on a table.
// An activity, not a receiver: tokens a rich phone declines play through View.performHapticFeedback, which needs a window.
class DevHapticProbeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val plays = intent.getIntExtra("plays", DEFAULT_PLAYS)
        val dump = intent.getBooleanExtra("dump", false)
        setContent {
            val haptics = Haptics(app.haptics, LocalHapticFeedback.current)
            LaunchedEffect(Unit) {
                attempt { probe(cases(haptics), plays, dump) }
                    .onFailure { app.log.warn("haptic_probe_failed", cause = it) }
                finish()
            }
        }
    }

    private class Case(val label: String, val play: () -> Unit)

    private fun cases(haptics: Haptics): List<Case> {
        val waveform = intent.getStringExtra("waveform")
        if (waveform != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return listOf(waveformCase(waveform, intent.getStringExtra("label") ?: "waveform"))
        }
        val only = intent.getStringExtra("token")?.let { name -> HapticToken.entries.filter { it.name.equals(name, ignoreCase = true) } }
        return (only ?: HapticToken.entries).map { token ->
            val event = Haptic.entries.first { it.token == token && it.vendor == null && it.rich == null }
            Case(token.name.lowercase()) { haptics.play(event) }
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun waveformCase(spec: String, label: String): Case {
        val steps = spec.split(",").map { step -> step.split(":").let { it[0].trim().toLong() to it[1].trim().toInt() } }
        val effect = VibrationEffect.createWaveform(steps.map { it.first }.toLongArray(), steps.map { it.second }.toIntArray(), -1)
        val vibrator = getSystemService(VibratorManager::class.java).defaultVibrator
        val touch = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
        return Case(label) { vibrator.vibrate(effect, touch) }
    }

    private suspend fun probe(cases: List<Case>, plays: Int, dump: Boolean) {
        val samples = Collections.synchronizedList(mutableListOf<AccelerometerSample>())
        val starts = mutableListOf<Pair<String, Long>>()
        val idleEndMs = coroutineScope {
            val recording = launch { accelerometerSamples(this@DevHapticProbeActivity, Duration.ZERO).collect { samples += it } }
            delay(IDLE_MS)
            val idleEnd = nowMs()
            for (case in cases) {
                repeat(plays) {
                    starts += case.label to nowMs()
                    case.play()
                    delay(GAP_MS)
                }
            }
            recording.cancel()
            idleEnd
        }
        val recorded = samples.toList()
        if (dump) File(getExternalFilesDir(null), "haptic-probe.csv").writeText(recorded.joinToString("\n") { "${it.atMs},${it.x},${it.y},${it.z}" })
        val idle = idleLevel(recorded.filter { it.atMs < idleEndMs })
        val rate = sampleRateHz(recorded)
        starts.groupBy({ it.first }, { it.second }).forEach { (label, times) ->
            val measures = times.mapNotNull { measurePlay(recorded, idle, it, it + GAP_MS) }
            app.log.info(
                "haptic_probe_token",
                "token" to label,
                "class" to app.haptics.deviceClass.name.lowercase(),
                "rate_hz" to rate.fixed(),
                "plays" to times.size,
                "felt" to measures.size,
                "duration_ms" to measures.median { it.durationMs.toDouble() }?.fixed(),
                "peak_mg" to measures.median(PlayMeasure::peakMg)?.fixed(),
                "tail_ms" to measures.median { it.tailMs.toDouble() }?.fixed(),
            )
        }
    }

    private fun nowMs() = SystemClock.elapsedRealtimeNanos() / NANOS_PER_MS

    private fun List<PlayMeasure>.median(value: (PlayMeasure) -> Double): Double? = map(value).sorted().let { if (it.isEmpty()) null else it[it.size / 2] }

    private fun Double.fixed() = String.format(Locale.ROOT, "%.1f", this)
}
