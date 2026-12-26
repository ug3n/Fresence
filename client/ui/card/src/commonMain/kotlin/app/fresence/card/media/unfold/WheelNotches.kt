package app.fresence.card.media.unfold

internal class WheelNotches {
    private var rest = 0f

    fun add(delta: Float): Int {
        if (rest * delta < 0f) rest = 0f
        rest += delta
        val whole = rest.toInt()
        rest -= whole
        return whole
    }
}
