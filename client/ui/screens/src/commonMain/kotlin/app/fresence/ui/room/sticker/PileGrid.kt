package app.fresence.ui.room.sticker

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.min

private const val PILE_SPAN_DP = 420f
private const val PILE_EDGE_DP = 10f
private const val PILE_GAP_DP = 8f
private const val PILE_ROW_GAP_DP = 42f
private const val PILE_FRONT_DP = 250f
private const val PILE_FRONT_Y_DP = 205f
private const val PILE_ROW0_Y_DP = 480f
private const val PILE_VIEW_TOP_DP = 395f
private const val PILE_VIEW_BOTTOM_DP = 14f
private const val PILE_TAIL_DP = 30f
private const val PILE_LABEL_GAP_DP = 14f
private const val PILE_FOOT_DP = 40f
internal const val PILE_ACTIONS_FOOT_DP = 104f
private const val PILE_UPWARD_TOP_DP = 28f
private const val PILE_UPWARD_GAP_DP = 56f
private const val PILE_NAME_RISE_DP = 40f
private const val PILE_UPWARD_ROW_GAP_DP = 10f
private const val PILE_COLUMNS = 3

internal class PileGrid(val width: Float, val height: Float, private val d: Float, private val upward: Boolean = true, footDp: Float = PILE_FOOT_DP) {
    private val span = min(width / d, PILE_SPAN_DP)
    private val left = (width / d - span) / 2f
    private val cell = (span - 2f * PILE_EDGE_DP - 2f * PILE_GAP_DP) / PILE_COLUMNS
    val cellSide = cell * d
    val frontSide = min(PILE_FRONT_DP, span * 0.64f) * d
    val frontCentre = Offset(width / 2f, if (upward) height - footDp * d - frontSide / 2f else PILE_FRONT_Y_DP * d)
    val front = Rect(frontCentre, frontSide / 2f)
    private val frontTop = front.top
    val viewTop = (if (upward) PILE_UPWARD_TOP_DP else PILE_VIEW_TOP_DP) * d
    val viewBottom = if (upward) frontTop else height - PILE_VIEW_BOTTOM_DP * d
    val actionsY = front.bottom + PILE_LABEL_GAP_DP * d
    val nameY = if (upward) frontTop - PILE_NAME_RISE_DP * d else actionsY

    fun cellCentre(rank: Int): Offset {
        val column = rank % PILE_COLUMNS
        val row = rank / PILE_COLUMNS
        val x = left + PILE_EDGE_DP + cell / 2f + (cell + PILE_GAP_DP) * (if (upward) PILE_COLUMNS - 1 - column else column)
        val y = if (upward) {
            frontTop / d - PILE_UPWARD_GAP_DP - cell / 2f - (cell + PILE_UPWARD_ROW_GAP_DP) * row
        } else {
            PILE_ROW0_Y_DP + (cell + PILE_ROW_GAP_DP) * row
        }
        return Offset(x * d, y * d)
    }

    fun withFoot(footDp: Float) = PileGrid(width, height, d, upward, footDp)

    fun scrollRange(listed: Int): ClosedFloatingPointRange<Float> {
        if (listed <= 0) return 0f..0f
        val last = cellCentre(listed - 1).y
        val reach = (cell / 2f + PILE_TAIL_DP) * d
        return if (upward) (last - reach - viewTop).coerceAtMost(0f)..0f else 0f..(last + reach - viewBottom).coerceAtLeast(0f)
    }

    fun edgeFade(along: Float, band: Float, toFront: Boolean): Float {
        val low = if (toFront && !upward) 1f else ((along - viewTop) / band).coerceIn(0f, 1f)
        val high = if (toFront && upward) 1f else ((viewBottom - along) / band).coerceIn(0f, 1f)
        return low * high
    }

    companion object {
        val None = PileGrid(1f, 1f, 1f)
    }
}
