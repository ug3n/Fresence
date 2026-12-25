package app.fresence.platform.clip

import android.annotation.SuppressLint
import android.graphics.Matrix
import android.util.Size
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.DynamicRange
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceProcessor
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.processing.DefaultSurfaceProcessor
import androidx.camera.core.processing.SurfaceProcessorInternal
import androidx.core.util.Consumer
import app.fresence.client.runtime.Logger
import java.util.concurrent.Executor

// VideoCapture 1.7.0 moves the new camera's crop to 0,0 when a persistent recording is rebound to it; the preview's stays centered.
internal class CenteredRecording private constructor(private val processor: CenteringProcessor, executor: Executor, log: Logger) :
    CameraEffect(VIDEO_CAPTURE, executor, processor, Consumer { log.warn("clip_effect_failed", cause = it) }) {
    constructor(executor: Executor, log: Logger) : this(CenteringProcessor(), executor, log)

    // CameraX never releases an effect's processor, and every rebind of the session goes through the same one.
    fun open() = processor.open()

    fun release() = processor.release()
}

@SuppressLint("RestrictedApi")
private class CenteringProcessor : SurfaceProcessor {
    private var delegate: SurfaceProcessorInternal? = null

    fun open() {
        if (delegate == null) delegate = DefaultSurfaceProcessor.Factory.newInstance(DynamicRange.SDR)
    }

    fun release() {
        delegate?.release()
        delegate = null
    }

    override fun onInputSurface(request: SurfaceRequest) {
        val processor = delegate
        if (processor == null) request.willNotProvideSurface() else processor.onInputSurface(request)
    }

    override fun onOutputSurface(surfaceOutput: SurfaceOutput) {
        val processor = delegate
        if (processor == null) surfaceOutput.close() else processor.onOutputSurface(CenteredOutput(surfaceOutput))
    }
}

// Every method is spelled out: `by` delegation would leave the Java defaults to the interface.
@SuppressLint("RestrictedApi")
private class CenteredOutput(private val output: SurfaceOutput) : SurfaceOutput {
    override fun getSurface(executor: Executor, listener: Consumer<SurfaceOutput.Event>): Surface = output.getSurface(executor, listener)

    override fun getTargets(): Int = output.targets

    override fun getFormat(): Int = output.format

    override fun getSize(): Size = output.size

    override fun getSensorToBufferTransform(): Matrix = output.sensorToBufferTransform

    override fun updateTransformMatrix(updated: FloatArray, original: FloatArray) {
        output.updateTransformMatrix(updated, original)
        centerCrop(updated, original)
    }

    override fun updateTransformMatrix(updated: FloatArray, original: FloatArray, applyCameraTransform: Boolean) {
        output.updateTransformMatrix(updated, original, applyCameraTransform)
        centerCrop(updated, original)
    }

    override fun close() = output.close()
}

internal fun centerCrop(crop: FloatArray, frame: FloatArray) {
    for (axis in 0..1) crop[TRANSLATION + axis] += frame.middle(axis) - crop.middle(axis)
}

private const val TRANSLATION = 12

private fun FloatArray.middle(axis: Int): Float = (this[axis] + this[axis + 4]) / 2 + this[TRANSLATION + axis]
