package app.fresence.ui.media.capture

import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width

private val RoomHeight = 48.dp
private val PageButton = 64.dp

class PageGeometry(camera: CaptureGeometry, private val rooms: Int) {
    private val postsHeight = camera.strip.height
    private val controlsHeight = postsHeight + (if (rooms > 1) Gap + RoomHeight else 0.dp) + Gap + PageButton
    private val left = camera.controls.left
    private val width = camera.controls.width
    private val top = camera.controls.bottom - controlsHeight
    private val beside = camera.frame.right <= camera.controls.left

    val card = camera.card.let {
        val inside = if (beside) controlsHeight.coerceAtLeast(camera.frame.height) else camera.frame.height + Gap + controlsHeight
        DpRect(it.left, it.bottom - Inset * 2 - inside, it.right, it.bottom)
    }
    val frame = box(camera.frame.left, card.top + Inset, camera.frame.width, camera.frame.height)
    val posts = box(left, top, width, postsHeight)
    val roomRow = box(left, posts.bottom + Gap, width, RoomHeight)
    val delete = camera.left.lowered()
    val shutter = camera.shutter.lowered()
    val share = camera.right.lowered()

    fun postCell(rank: Int): DpRect {
        val side = posts.height - Inset * 2
        return box(left + Inset + (side + Gap) * rank, top + Inset, side, side)
    }

    fun room(index: Int): DpRect {
        val each = (width - Gap * (rooms - 1)) / rooms
        return box(left + (each + Gap) * index, roomRow.top, each, RoomHeight)
    }
}

private fun DpRect.lowered() = DpRect(left, bottom - PageButton, right, bottom)
