package app.fresence.client

import kotlin.time.Duration.Companion.nanoseconds

private const val KEPT_FRAMES = 8

class FramePhase(val name: String, val ms: Long)

class FramePhases {
    private class Frame(val startNanos: Long, val endNanos: Long, val longest: FramePhase)

    private val recent = ArrayDeque<Frame>()

    fun add(startNanos: Long, totalNanos: Long, phaseNanos: Map<String, Long>) {
        val (name, nanos) = phaseNanos.maxByOrNull { it.value } ?: return
        if (recent.size == KEPT_FRAMES) recent.removeFirst()
        recent += Frame(startNanos, startNanos + totalNanos, FramePhase(name, nanos.nanoseconds.inWholeMilliseconds))
    }

    fun longestAt(nanos: Long): FramePhase? = recent.lastOrNull { nanos in it.startNanos..it.endNanos }?.longest
}
