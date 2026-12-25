package app.fresence.platform.haptic

import app.fresence.ui.platform.AccelerometerSample
import kotlin.math.sqrt

private const val WINDOW_MS = 5L
private const val ONSET_FACTOR = 3.0
private const val STANDARD_GRAVITY = 9.80665
private const val MG_PER_G = 1000.0
private const val MS_PER_S = 1000.0

class Idle(val magnitude: Double, val rms: Double)

data class PlayMeasure(val durationMs: Long, val peakMg: Double, val tailMs: Long)

private val AccelerometerSample.magnitude: Double get() = sqrt(magnitudeSquared.toDouble())

private fun rms(values: List<Double>): Double = sqrt(values.sumOf { it * it } / values.size)

fun idleLevel(samples: List<AccelerometerSample>): Idle {
    val magnitude = samples.sumOf { it.magnitude } / samples.size
    return Idle(magnitude, rms(samples.map { it.magnitude - magnitude }))
}

fun sampleRateHz(samples: List<AccelerometerSample>): Double =
    if (samples.size < 2) 0.0 else (samples.size - 1) * MS_PER_S / (samples.last().atMs - samples.first().atMs)

// The sensor runs below the motor's resonance, so this measures the envelope of a play (length, strength, ringing), not its waveform.
fun measurePlay(samples: List<AccelerometerSample>, idle: Idle, fromMs: Long, toMs: Long): PlayMeasure? {
    val windows = samples.filter { it.atMs in fromMs until toMs }
        .groupBy { (it.atMs - fromMs) / WINDOW_MS }
        .toSortedMap()
        .map { (index, window) -> fromMs + index * WINDOW_MS to rms(window.map { it.magnitude - idle.magnitude }) }
    val threshold = ONSET_FACTOR * idle.rms
    val over = windows.filter { it.second > threshold }
    if (over.isEmpty()) return null
    val peak = over.maxOf { it.second }
    val offsetMs = over.last().first + WINDOW_MS
    val lastStrongMs = over.last { it.second >= peak / 2 }.first + WINDOW_MS
    return PlayMeasure(offsetMs - over.first().first, peak / STANDARD_GRAVITY * MG_PER_G, offsetMs - lastStrongMs)
}
