package app.fresence.ui.media.capture

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.width
import app.fresence.ui.media.MAX_POSTS

private val HighestCardTop = 6.dp
private val RoomHeight = 48.dp
private val LeastCell = 48.dp
private const val COLUMNS_ALONE = 4
private const val COLUMNS_OVER_ROOMS = 5
private const val ROWS = 3
private const val FILM_CELLS = 3

internal val CaptureGeometry.highestRise get() = (card.top - HighestCardTop).coerceAtLeast(0.dp)

// How far the tops of the card and the frame rise for a picture of [shape], its height over its width.
internal fun CaptureGeometry.riseFor(shape: Float): Dp = (frame.width * (shape - 1f)).coerceIn(0.dp, highestRise)

private fun DpRect.risen(by: Dp) = copy(top = top - by)

class PageGeometry(private val camera: CaptureGeometry, private val rooms: Int, private val rise: () -> Dp = { 0.dp }) {
    val card get() = camera.card.risen(rise())
    val frame get() = camera.frame.risen(rise())
    val delete = camera.left
    val shutter = camera.shutter
    val share = camera.right

    private val left = camera.controls.left
    private val width = camera.controls.width
    private val bottom = delete.top - Gap
    val roomRow = box(left, bottom - RoomHeight, width, RoomHeight)
    val posts = DpRect(left, camera.controls.top, left + width, if (rooms > 1) roomRow.top - Gap else bottom)

    val columns = if (rooms > 1) COLUMNS_OVER_ROOMS else COLUMNS_ALONE

    // The third row is spare room; a short window gives it up to keep every cell a finger wide.
    private val rows = if (posts.height >= LeastCell * ROWS + Gap * (ROWS - 1)) ROWS else (MAX_POSTS + columns - 1) / columns
    private val cell = min((width - Gap * (columns - 1)) / columns, (posts.height - Gap * (rows - 1)) / rows)
    private val cellsLeft = left + (width - cell * columns - Gap * (columns - 1)) / 2
    private val cellsTop = posts.top + (posts.height - cell * rows - Gap * (rows - 1)) / 2

    // Column and row, fractions of them while a post is on its way.
    fun slot(rank: Int): Offset = Offset((rank % columns).toFloat(), (rank / columns).toFloat())

    fun cellAt(slot: Offset): DpRect = box(cellsLeft + (cell + Gap) * slot.x, cellsTop + (cell + Gap) * slot.y, cell, cell)

    fun postCell(rank: Int): DpRect = cellAt(slot(rank))

    fun filmFits(count: Int): Boolean = count + FILM_CELLS - 1 <= columns * rows

    fun filmCell(film: Int): DpRect = postCell(filmStart(film)).let { it.copy(right = postCell(filmStart(film) + FILM_CELLS - 1).right) }

    // Slots the post of [rank] moves by while the clip of rank [film] stands as a strip in its row.
    fun besideFilm(rank: Int, film: Int?): Int = when {
        film == null || rank < filmStart(film) -> 0
        rank < film -> FILM_CELLS
        rank == film -> filmStart(film) - film
        else -> FILM_CELLS - 1
    }

    private fun filmStart(film: Int) = film - film % columns + minOf(film % columns, columns - FILM_CELLS)

    fun room(index: Int): DpRect {
        val each = (width - Gap * (rooms - 1)) / rooms
        return box(left + (each + Gap) * index, roomRow.top, each, RoomHeight)
    }
}
