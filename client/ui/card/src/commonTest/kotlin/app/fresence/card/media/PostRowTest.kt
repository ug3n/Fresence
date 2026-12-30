package app.fresence.card.media

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val ROOM = 310f
private const val NARROW = 224f
private const val SLACK = 0.01f
private const val WITH_PILLS = 331f
private val Sizes = PreviewSizes(slim = 44f, wide = 68f, gap = 4f)
private val Bare = RowRoom(ROOM)
private val Pills = PillSizes(closed = 48f, readable = 96f, open = 140f, gap = 12f)

class PostRowTest {
    @Test
    fun theNextPreviewShowsBesideTheFilmOfTheFirstPostOnEveryPhone() = listOf(216f, 267f, 327f).forEach { width ->
        val film = Sizes.roomForAFilm(width, count = 9, Pills).coerceAtMost(196f)
        val row = row(0f, count = 9, film, RowRoom(width, Pills.beside(width, 9, last = 68f)))
        val next = row.single { it.at == 1 }
        assertTrue(width - next.left >= Sizes.slim / 2, "only ${width - next.left} of the next post shows in $width")
    }

    @Test
    fun aTimeInTheCornerOfAFilmGivesWayToTheFigureOverIt() {
        val film = PreviewCell(0, 10f, 206f, 1f)
        val corners = FilmCorners(edge = 24f, freeFrom = 44f, fades = 10f)
        assertEquals(listOf(0f, 1f, 1f), listOf(0f, 0.5f, 1f).map { corners.startClear(film, it) })
        assertEquals(listOf(1f, 1f, 0f), listOf(0f, 0.5f, 1f).map { corners.endClear(film, it) })
    }

    private fun cells(position: Float, count: Int = 10, room: Float = ROOM) = previewCells(count, room, position, Sizes)

    @Test
    fun theShownPostIsWideAndTheOthersSlim() {
        val cells = cells(4f)
        assertEquals(68f, cells.single { it.at == 4 }.width, SLACK)
        cells.filter { it.at != 4 }.forEach { assertEquals(44f, it.width, SLACK) }
    }

    @Test
    fun theWidthGoesOverToTheNextPostWithThePage() {
        val cells = cells(4.25f)
        assertEquals(62f, cells.single { it.at == 4 }.width, SLACK)
        assertEquals(50f, cells.single { it.at == 5 }.width, SLACK)
    }

    @Test
    fun aTapOnAFarPostOpensItAsTheOldOneNarrowsAndTheRowDoesNotJump() {
        val rows = (0..100).map { step ->
            val risen = step / 100f
            val shares = mapOf(2 to 1f - risen, 6 to risen)
            previewCells(List(10) { shares[it] ?: 0f }, ROOM, Sizes)
        }
        assertEquals(cells(2f), rows.first())
        assertEquals(cells(6f), rows.last())
        assertEquals(62f, rows[25].single { it.at == 2 }.width, SLACK)
        assertEquals(50f, rows[25].single { it.at == 6 }.width, SLACK)
        rows.zipWithNext { before, after ->
            after.forEach { cell -> before.find { it.at == cell.at }?.let { assertTrue(abs(cell.left - it.left) < 3f, "post ${cell.at} jumped") } }
        }
    }

    @Test
    fun theShownPostStandsInTheMiddleOfALongRow() = assertEquals(ROOM / 2, cells(5f).single { it.at == 5 }.centre, SLACK)

    @Test
    fun aLongRowStopsAtItsEnds() {
        assertEquals(0f, cells(0f).first().left, SLACK)
        assertEquals(ROOM, cells(9f).last().right, SLACK)
    }

    @Test
    fun aRowThatFitsStandsInTheMiddleAndDoesNotMoveWithThePage() =
        listOf(0f, 0.5f, 1f, 2f).forEach { assertEquals(73f, cells(it, count = 3).first().left, SLACK, "the row moved at $it") }

    @Test
    fun noPreviewJumpsWhileThePageMoves() {
        val lefts = (0..900).map { step -> cells(step / 100f).associate { it.at to it.left } }
        lefts.zipWithNext { before, after ->
            after.forEach { (at, left) -> before[at]?.let { assertTrue(abs(left - it) < 1f, "post $at jumped from $it to $left") } }
        }
    }

    @Test
    fun aRowOfManyPostsHoldsOnlyWhatIsOnScreen() = assertTrue(cells(250f, count = 500).size <= 8)

    @Test
    fun aPageOutOfRangeStandsAtTheEndOfTheRow() {
        assertEquals(cells(0f), cells(-1f))
        assertEquals(cells(9f), cells(10f))
    }

    @Test
    fun noPostsMakeNoRow() = assertTrue(cells(0f, count = 0).isEmpty())

    @Test
    fun anOpenedClipTakesItsOwnWidth() {
        val clip = previewCells(10, ROOM, 4f, Sizes) { if (it == 4) 196f else 68f }.single { it.at == 4 }
        assertEquals(196f, clip.width, SLACK)
        assertEquals(ROOM / 2, clip.centre, SLACK)
    }

    @Test
    fun theShownPostIsWholeInTheRowOfANarrowScreen() = (0..9).forEach { at ->
        val shown = cells(at.toFloat(), room = NARROW).single { it.at == at }
        assertEquals(shown.width, shown.squeezed(NARROW).width, SLACK, "post $at is squeezed")
    }

    @Test
    fun anEdgePreviewIsSqueezedIntoTheRow() {
        val cells = cells(5f)
        assertTrue(cells.first().left < 0f && cells.last().right > ROOM)
        cells.map { it.squeezed(ROOM) }.forEach { assertTrue(it.left >= 0f && it.right <= ROOM && it.width > 0f) }
    }

    private fun row(position: Float, count: Int, film: Float = 68f, room: RowRoom = Bare) = sharesAt(position, count).let { shares ->
        laidCells(shares, Sizes, { film }) { it.leftAtRest(room) }
    }

    private fun between(count: Int, film: Float = 68f, width: Float = WITH_PILLS) = RowRoom(width, Pills.beside(width, count, film))

    @Test
    fun bothPillsAreWholeAndOnlyTheNextFriendIsNamed() = listOf(1, 2, 3, 12).forEach { count ->
        listOf(68f, 196f).forEach { film ->
            val room = between(count, film)
            val first = row(0f, count, film, room)
            val last = row(count - 1f, count, film, room)
            val previous = room.previous(first)!!
            val next = room.next(last)!!
            assertTrue(previous.left >= -SLACK && first.first().right <= room.width + SLACK, "$count posts, film $film: $previous, ${first.first()}")
            assertTrue(next.right <= room.width + SLACK && last.last().left >= -SLACK, "$count posts, film $film: $next, ${last.last()}")
            assertEquals(Pills.gap, first.first().left - previous.right, SLACK)
            assertEquals(Pills.gap, next.left - last.last().right, SLACK)
            assertEquals(Pills.closed, previous.width, SLACK)
            if (film == 68f) assertTrue(next.width >= Pills.readable, "a name does not fit beside $count posts")
        }
    }

    @Test
    fun aPillIsAnAvatarWhileAnotherPostIsShown() {
        val room = between(count = 3)
        val cells = row(1f, count = 3, room = room)
        assertEquals(listOf(48f, 48f), listOf(room.previous(cells)!!.width, room.next(cells)!!.width))
    }

    @Test
    fun aPillWithNoRoomForANameStaysAnAvatar() {
        val room = between(count = 1, film = 196f)
        val next = room.next(row(0f, count = 1, film = 196f, room))!!
        assertEquals(48f to 0f, next.width to next.weight)
    }

    @Test
    fun noPreviewJumpsBetweenThePillsWhileThePageMoves() = listOf(1, 2, 3, 5, 12).forEach { count ->
        val room = between(count)
        (0..(count - 1) * 100).map { row(it / 100f, count, room = room).first().left }.zipWithNext { from, to ->
            assertTrue(abs(to - from) < 4f, "the row of $count jumped from $from to $to")
        }
    }

    @Test
    fun aScrubToTheEndOfTheRowLeavesThePillInSight() {
        val count = 20
        val room = between(count)
        var scrub = RowScrub.on(row(5f, count, room = room), finger = 200f, room, Sizes).to(WITH_PILLS - 1f)
        repeat(600) { scrub = scrub.ran(1f / 60, count) }
        val cells = scrub.row(count)
        assertEquals(WITH_PILLS, cells.last().right + Pills.gap + Pills.closed, SLACK)
        scrub = scrub.to(1f)
        repeat(600) { scrub = scrub.ran(1f / 60, count) }
        assertEquals(Pills.gap + Pills.closed, scrub.left, SLACK)
    }

    private fun RowScrub.row(count: Int, film: Float = 68f) = laidCells(sharesAt(position, count), Sizes, { film }, ::startOf)

    private fun RowScrub.to(x: Float) = copy(finger = x)

    @Test
    fun thePreviewUnderTheFingerIsTheOneThatOpensAndTheRowStandsStill() = listOf(4, 10).forEach { count ->
        val scrub = RowScrub.on(row(1f, count), finger = 150f, Bare, Sizes)
        (0..ROOM.toInt()).forEach { x ->
            val held = scrub.to(x.toFloat())
            val cells = held.row(count)
            assertEquals(scrub.left, cells.first().left, SLACK, "the row of $count moved with the finger at $x")
            val open = cells[scrubbedPost(held.position, count)]
            if (held.position in 0f..count - 1f) {
                assertTrue(x.toFloat() in open.left - 2f..open.right + 2f, "post ${open.at} is open at ${open.left}, the finger is at $x")
            }
        }
    }

    @Test
    fun aGrabKeepsThePreviewItLandsOnUnderTheFinger() {
        val before = row(0f, count = 6, film = 196f)
        before.drop(1).filter { it.centre < ROOM }.forEach { touched ->
            val scrub = RowScrub.on(before, touched.centre, Bare, Sizes)
            assertEquals(touched.at.toFloat(), scrub.position, SLACK)
            listOf(196f, 130f, 68f).forEach { film ->
                val cells = laidCells(sharesAt(0f, 6), Sizes, { film }, scrub::startOf)
                assertEquals(touched.centre, cells[touched.at].centre, SLACK, "post ${touched.at} left the finger with a film of $film")
            }
        }
    }

    @Test
    fun aFingerAtTheEdgeRunsTheRowToItsEndAndNoFurther() {
        val count = 20
        var scrub = RowScrub.on(row(5f, count), finger = 200f, Bare, Sizes).to(ROOM - 1f)
        assertTrue(scrub.runs(count))
        repeat(600) { scrub = scrub.ran(1f / 60, count) }
        assertEquals(ROOM, scrub.row(count).last().right, SLACK)
        assertEquals(19, scrubbedPost(scrub.position, count))
        scrub = scrub.to(1f)
        repeat(600) { scrub = scrub.ran(1f / 60, count) }
        assertEquals(0f, scrub.left, SLACK)
        assertEquals(0, scrubbedPost(scrub.position, count))
    }

    @Test
    fun aGrabAtTheEdgeRunsTheRowOnlyWhenTheFingerGoesOnTowardsTheEdge() {
        val scrub = RowScrub.on(row(5f, 20), finger = ROOM - 20f, Bare, Sizes)
        assertTrue(!scrub.runs(20) && !scrub.to(ROOM - 30f).runs(20))
        assertTrue(scrub.to(ROOM - 10f).runs(20))
    }

    @Test
    fun aRowThatFitsDoesNotRun() = listOf(0f, ROOM).forEach { x ->
        assertTrue(!RowScrub.on(row(1f, 3), finger = 150f, Bare, Sizes).to(x).runs(3))
    }

    @Test
    fun aScrubSettlesOnTheNearestPost() {
        assertEquals(4, scrubbedPost(4.4f, count = 10))
        assertEquals(5, scrubbedPost(4.6f, count = 10))
    }
}
