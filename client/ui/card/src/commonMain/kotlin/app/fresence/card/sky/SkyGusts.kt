package app.fresence.card.sky

private const val MIN_GUST_KMPH = 50f
private const val MIN_GUST_FACTOR = 1.5f
private const val MIN_GUST_WIND_KMPH = 20f
private const val MAX_GUST_RATIO = 2f
internal const val MAX_SURGE_TILT_DEG = 40f
internal const val SNOW_SWIRL_WIDTHS = 6f
internal const val SNOW_SWIRL_HALF_PERIOD_MS = 400f
private const val SURGES_PER_LOOP = 4
private const val SURGE_RISE_MS = 700f
private const val SURGE_FALL_MS = 1700f
private const val SURGE_SPREAD_MS = 2000f
private const val MIN_STRENGTH = 0.6f
private const val SURGE_SLOT_MS = SKY_LOOP_MS / SURGES_PER_LOOP

// Four surges per loop, one per slot at a seeded offset, so starts are 4 to 8 s apart. pulse is the eased
// envelope 0..1, factor scales wind-driven motion up to the gust ratio, warp is the time clouds and leaves
// move on. Its extra travel is zero over a whole loop: warp(t + loop) = warp(t) + loop.
internal class GustSurges private constructor(val ratio: Float) {
    private val starts = List(SURGES_PER_LOOP) { i -> i * SURGE_SLOT_MS + hash(i + 110) * SURGE_SPREAD_MS }
    private val strengths = List(SURGES_PER_LOOP) { i -> MIN_STRENGTH + (1 - MIN_STRENGTH) * hash(i + 120) }
    private val areas = strengths.map { it * (SURGE_RISE_MS + SURGE_FALL_MS) / 2 }
    private val loopArea = areas.sum()

    fun startMs(surge: Int): Float = starts[surge]

    fun surgeAt(t: Long): Int = ((t % SKY_LOOP_MS).toFloat() / SURGE_SLOT_MS).toInt()

    fun age(t: Long): Float = ((t % SKY_LOOP_MS).toFloat() - starts[surgeAt(t)]) / (SURGE_RISE_MS + SURGE_FALL_MS)

    fun strength(surge: Int): Float = strengths[surge]

    fun pulse(t: Long): Float {
        val at = (t % SKY_LOOP_MS).toFloat()
        val surge = (at / SURGE_SLOT_MS).toInt()
        return strengths[surge] * envelope(at - starts[surge])
    }

    fun factor(t: Long): Float = 1 + (ratio - 1) * pulse(t)

    fun warp(t: Long): Long {
        val at = (t % SKY_LOOP_MS).toFloat()
        val surge = (at / SURGE_SLOT_MS).toInt()
        val pushed = areas.take(surge).sum() + strengths[surge] * envelopeArea(at - starts[surge])
        return t + ((ratio - 1) * (pushed - loopArea * at / SKY_LOOP_MS)).toLong()
    }

    companion object {
        fun of(windKmph: Float, gustKmph: Float): GustSurges? =
            if (gustKmph >= MIN_GUST_KMPH && windKmph >= MIN_GUST_WIND_KMPH && gustKmph >= MIN_GUST_FACTOR * windKmph) {
                GustSurges((gustKmph / windKmph).coerceAtMost(MAX_GUST_RATIO))
            } else {
                null
            }
    }
}

internal fun gustTilt(tilt: Float, factor: Float): Float = (tilt * factor).coerceIn(-MAX_SURGE_TILT_DEG, MAX_SURGE_TILT_DEG)

private fun envelope(x: Float): Float = when {
    x <= 0f || x >= SURGE_RISE_MS + SURGE_FALL_MS -> 0f
    x < SURGE_RISE_MS -> ease(x / SURGE_RISE_MS)
    else -> 1 - ease((x - SURGE_RISE_MS) / SURGE_FALL_MS)
}

private fun envelopeArea(x: Float): Float = when {
    x <= 0f -> 0f
    x < SURGE_RISE_MS -> SURGE_RISE_MS * easeArea(x / SURGE_RISE_MS)
    x < SURGE_RISE_MS + SURGE_FALL_MS -> {
        val p = (x - SURGE_RISE_MS) / SURGE_FALL_MS
        SURGE_RISE_MS / 2 + SURGE_FALL_MS * (p - easeArea(p))
    }
    else -> (SURGE_RISE_MS + SURGE_FALL_MS) / 2
}

private fun ease(p: Float): Float = if (p < 0.5f) 2 * p * p else 1 - 2 * (1 - p) * (1 - p)

private fun easeArea(p: Float): Float = if (p < 0.5f) 2 * p * p * p / 3 else (p - 0.5f) + 2 * (1 - p) * (1 - p) * (1 - p) / 3
