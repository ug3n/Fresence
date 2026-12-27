package app.fresence.widget

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp

internal enum class FriendsLook(val slotGap: Dp, val stripGap: Dp, val nameSize: Dp) {
    COLOR(slotGap = 6.dp, stripGap = 10.dp, nameSize = 34.dp),
    PLAIN(slotGap = 4.dp, stripGap = 4.dp, nameSize = 30.dp),
}

internal fun friendsLook(saved: String?): FriendsLook = FriendsLook.entries.find { it.name == saved } ?: FriendsLook.COLOR

internal val GroupStripHeight = 44.dp
internal val GroupHeadGap = 8.dp
internal val GroupSlotHeight = 50.dp

private val GroupMinWidth = 280.dp
private val GroupMinHeight = 138.dp
private val MinSlotWidth = 104.dp
private val SlotsGap = 10.dp
private val ComfortableHead = 114.dp
private val MaxFace = 128.dp
private val PlainStripFace = 72.dp
private val PlainFace = 96.dp
private val StatusHeight = 20.dp
private val SmallestName = 18.dp
private const val NAME_LINE_HEIGHT = 1.3f
private const val MAX_FACE_WIDTH_SHARE = 0.36f
private const val MAX_COLUMNS = 4
private const val MAX_ROWS = 4

internal fun isGroupSize(size: DpSize): Boolean = size.width >= GroupMinWidth && size.height >= GroupMinHeight

internal data class GroupPlan(
    val head: Dp,
    val face: Dp,
    val strip: Boolean,
    val gap: Dp,
    val columns: Int,
    val rows: Int,
    val slotWidth: Dp,
    val shown: Int,
    val hidden: Int,
)

internal data class BlockCorners(val topStart: Boolean, val topEnd: Boolean, val bottomStart: Boolean, val bottomEnd: Boolean)

private fun FriendsLook.minHeadWithStrip(): Dp = when (this) {
    FriendsLook.COLOR -> 104.dp
    FriendsLook.PLAIN -> 52.dp + GroupHeadGap + GroupStripHeight
}

private fun FriendsLook.face(head: Dp, width: Dp, strip: Boolean): Dp = when (this) {
    FriendsLook.COLOR -> minOf(head, MaxFace, width * MAX_FACE_WIDTH_SHARE)
    FriendsLook.PLAIN -> if (strip) minOf(head - GroupHeadGap - GroupStripHeight, PlainStripFace) else minOf(head, PlainFace)
}

internal fun groupPlan(look: FriendsLook, size: DpSize, others: Int, live: Boolean): GroupPlan {
    val width = size.width - SurfacePadding * 2
    val height = size.height - SurfacePadding * 2
    val fitting = ((width + look.slotGap) / (MinSlotWidth + look.slotGap)).toInt().coerceIn(1, MAX_COLUMNS)
    val columns = minOf(fitting, others)
    val needed = if (others == 0) 0 else (others + columns - 1) / columns
    val fittingRows = ((height - ComfortableHead - SlotsGap + look.slotGap) / (GroupSlotHeight + look.slotGap)).toInt().coerceIn(1, MAX_ROWS)
    val rows = minOf(needed, fittingRows)
    val slots = rows * columns
    val shown = if (others > slots) slots - 1 else others
    fun head(gap: Dp) = if (rows == 0) height else height - gap - GroupSlotHeight * rows - look.slotGap * (rows - 1)
    val strip = live && head(look.stripGap) >= look.minHeadWithStrip()
    val gap = if (strip) look.stripGap else SlotsGap
    val slotWidth = if (columns == 0) 0.dp else (width - look.slotGap * (columns - 1)) / columns
    return GroupPlan(head(gap), look.face(head(gap), width, strip), strip, gap, columns, rows, slotWidth, shown, others - shown)
}

internal fun GroupPlan.nameSize(look: FriendsLook, fontScale: Float): Dp {
    val room = if (strip && look == FriendsLook.COLOR) face - GroupStripHeight else face
    return ((room - StatusHeight * fontScale) / NAME_LINE_HEIGHT).coerceIn(SmallestName, look.nameSize)
}

internal fun GroupPlan.stripCorners() = BlockCorners(topStart = true, topEnd = true, bottomStart = rows == 0, bottomEnd = rows == 0)

internal fun GroupPlan.slotCorners(row: Int, column: Int): BlockCorners {
    val opens = row == 0 && !strip
    val closes = row == rows - 1
    val starts = column == 0
    val ends = column == columns - 1
    return BlockCorners(opens && starts, opens && ends, closes && starts, closes && ends)
}

internal fun featured(others: List<WidgetMember>, key: String?): WidgetMember? = others.find { it.account.key() == key } ?: others.firstOrNull()
