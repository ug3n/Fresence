package app.fresence.card.sky

import kotlin.math.roundToInt

const val SKY_LOOP_MS = 24_000L

internal fun loopMs(periodMs: Float): Float = SKY_LOOP_MS / (SKY_LOOP_MS / periodMs).roundToInt().coerceAtLeast(1).toFloat()

internal class ShowerCells(val first: Float, val second: Float, val halfWidth: Float, val strength: Float)
