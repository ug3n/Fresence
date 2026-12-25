package app.fresence.ui.room.clip

import app.fresence.ui.clip.ClipCut
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

val ClipMinCut = 1.seconds
val ClipLoupeSpan = 3.seconds
val ClipLoupeDwell = 400.milliseconds

data class ClipEdits(
    val length: Duration,
    val marks: List<Duration> = emptyList(),
    val longest: Duration = ClipMaxLength,
    private val history: List<ClipCut> = listOf(ClipCut(Duration.ZERO, minOf(length, longest))),
) {
    val cut: ClipCut get() = history.last()

    val changed: Boolean get() = cut != history.first()

    val canUndo: Boolean get() = history.size > 1

    fun commit(next: ClipCut): ClipEdits = if (next == cut) this else copy(history = history + next)

    fun undo(): ClipEdits = if (canUndo) copy(history = history.dropLast(1)) else this

    fun reset(): ClipEdits = commit(history.first())

    fun toggleSound(): ClipEdits = commit(cut.copy(muted = !cut.muted))

    fun startAt(at: Duration, snap: Duration = Duration.ZERO): ClipCut {
        val start = snapped(at, snap).coerceIn(Duration.ZERO, (length - ClipMinCut).coerceAtLeast(Duration.ZERO))
        return cut.copy(start = start, end = cut.end.coerceIn(minOf(start + ClipMinCut, length), minOf(start + longest, length)))
    }

    fun endAt(at: Duration, snap: Duration = Duration.ZERO): ClipCut {
        val end = snapped(at, snap).coerceIn(minOf(ClipMinCut, length), length)
        return cut.copy(start = cut.start.coerceIn((end - longest).coerceAtLeast(Duration.ZERO), (end - ClipMinCut).coerceAtLeast(Duration.ZERO)), end = end)
    }

    private fun snapped(at: Duration, snap: Duration): Duration =
        (marks + Duration.ZERO + length).minBy { (it - at).absoluteValue }.takeIf { (it - at).absoluteValue <= snap } ?: at
}

fun loupeAround(at: Duration, length: Duration): ClosedRange<Duration> {
    if (length <= ClipLoupeSpan) return Duration.ZERO..length
    val from = (at - ClipLoupeSpan / 2).coerceIn(Duration.ZERO, length - ClipLoupeSpan)
    return from..from + ClipLoupeSpan
}
