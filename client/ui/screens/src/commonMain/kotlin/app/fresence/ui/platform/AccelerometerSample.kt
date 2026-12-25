package app.fresence.ui.platform

class AccelerometerSample(val atMs: Long, val x: Float, val y: Float, val z: Float) {
    val magnitudeSquared: Float get() = x * x + y * y + z * z
}
