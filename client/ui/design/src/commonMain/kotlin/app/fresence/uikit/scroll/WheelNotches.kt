package app.fresence.uikit.scroll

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
