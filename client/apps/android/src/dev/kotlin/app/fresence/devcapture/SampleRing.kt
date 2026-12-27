package app.fresence.devcapture

import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.seconds

private val REPLAY_WINDOW_US = 20.seconds.inWholeMicroseconds
private const val NS_PER_US = 1000L

internal class VideoSample(val ptsUs: Long, val keyframe: Boolean, val data: ByteArray)

internal class VideoClip(val samples: List<VideoSample>) {
    val startNs: Long = samples.first().ptsUs * NS_PER_US
    val duration: Duration = (samples.last().ptsUs - samples.first().ptsUs).microseconds
}

internal class SampleRing(private val windowUs: Long = REPLAY_WINDOW_US) {
    private val samples = ArrayDeque<VideoSample>()
    private val keyframes = ArrayDeque<Long>()

    fun add(sample: VideoSample) = synchronized(this) {
        if (samples.isEmpty() && !sample.keyframe) return@synchronized
        samples.addLast(sample)
        if (sample.keyframe) keyframes.addLast(sample.ptsUs)
        while (keyframes.size >= 2 && sample.ptsUs - keyframes[1] >= windowUs) dropFirstGop()
    }

    fun clip(): VideoClip? = synchronized(this) { samples.takeIf { it.isNotEmpty() }?.let { VideoClip(it.toList()) } }

    private fun dropFirstGop() {
        keyframes.removeFirst()
        do samples.removeFirst() while (!samples.first().keyframe)
    }
}
