package app.fresence.model.canvas

import app.fresence.protocol.CARD_DETAIL_GRID_ROWS
import app.fresence.protocol.CARD_GRID_COLS
import fresence.content.v1.Scene as WireScene

const val SCENE_CELL = 72f
const val SCENE_GAP = 8f

fun sceneSpan(cells: Int): Float = cells * SCENE_CELL + (cells - 1) * SCENE_GAP

/** Null when the scene asks for a size over the grid. */
fun WireScene.drawnSize(): Pair<Float, Float>? {
    val drawnWidth = side(width, sceneSpan(2), sceneSpan(CARD_GRID_COLS)) ?: return null
    val drawnHeight = side(height, sceneSpan(1), sceneSpan(CARD_DETAIL_GRID_ROWS)) ?: return null
    return drawnWidth to drawnHeight
}

private fun side(sent: Float, default: Float, max: Float): Float? = when {
    !sent.isFinite() || sent <= 0f -> default
    sent > max -> null
    else -> sent.coerceAtLeast(SCENE_CELL)
}
