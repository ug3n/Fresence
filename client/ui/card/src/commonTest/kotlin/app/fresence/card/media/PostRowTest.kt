package app.fresence.card.media

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val ROOM = 310f
private const val NARROW = 224f
private const val SLACK = 0.01f
private const val WITH_PILLS = 366f
private const val PAD = 10f
private const val FILM = 196f
private val Sizes = PreviewSizes(slim = 44f, wide = 54f, gap = 6f)
private val Bare = RowRoom(ROOM)
private val Pills = PillSizes(closed = 44f, readable = 104f, open = 140f, gap = 8f)

class PostRowTest {
    private fun filmIn(width: Float, count: Int) =
        Sizes.filmIn(RowRoom(width, PAD, RowPills(Pills.closed, Pills.readable, Pills.gap), named = 1f), count, asked = FILM)

    @Test
    fun theNextPreviewShowsBesideTheFilmOfTheFirstPostOnEveryPhone() = listOf(240f, 280f, 336f, 366f).forEach { width ->
        val room = between(width = width)
        val next = row(0f, count = 9, filmIn(width, count = 9), room).single { it.at == 1 }
        val shows = width - room.side - next.left
        assertTrue(shows >= Sizes.slim / 2, "only $shows of the next post shows in $width")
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
        assertEquals(54f, cells.single { it.at == 4 }.width, SLACK)
        cells.filter { it.at != 4 }.forEach { assertEquals(44f, it.width, SLACK) }
    }

    @Test
    fun theWidthGoesOverToTheNextPostWithThePage() {
        val cells = cells(4.25f)
        assertEquals(51.5f, cells.single { it.at == 4 }.width, SLACK)
        assertEquals(46.5f, cells.single { it.at == 5 }.width, SLACK)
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
        assertEquals(51.5f, rows[25].single { it.at == 2 }.width, SLACK)
        assertEquals(46.5f, rows[25].single { it.at == 6 }.width, SLACK)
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
        listOf(0f, 0.5f, 1f, 2f).forEach { assertEquals(78f, cells(it, count = 3).first().left, SLACK, "the row moved at $it") }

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
        val clip = previewCells(10, ROOM, 4f, Sizes) { if (it == 4) 196f else Sizes.wide }.single { it.at == 4 }
        assertEquals(196f, clip.width, SLACK)
        assertEquals(ROOM / 2, clip.centre, SLACK)
    }

    @Test
    fun theShownPostIsWholeInTheRowOfANarrowScreen() = (0..9).forEach { at ->
        val shown = cells(at.toFloat(), room = NARROW).single { it.at == at }
        assertTrue(shown.left >= -SLACK && shown.right <= NARROW + SLACK, "post $at is cut at ${shown.left}..${shown.right}")
    }

    private fun row(position: Float, count: Int, film: Float = Sizes.wide, room: RowRoom = Bare) = sharesAt(position, count).let { shares ->
        laidCells(shares, Sizes, { film }) { it.leftAtRest(room) }
    }

    private fun between(film: Float = Sizes.wide, width: Float = WITH_PILLS, named: Float = 0f) = RowRoom(width, PAD, Pills.beside(width, PAD, film), named)

    @Test
    fun theFriendsKeepToTheSidesAndThePanelStandsBetweenThem() = listOf(1, 2, 3, 12).forEach { count ->
        listOf(Sizes.wide, filmIn(WITH_PILLS, count)).forEach { film ->
            listOf(0f, 1f).forEach { named ->
                (0 until count).forEach { at ->
                    val room = between(film, named = named)
                    val panel = room.panel(row(at.toFloat(), count, film, room))!!
                    val told = "$count posts, film $film, post $at, named $named: $panel"
                    assertEquals(RowSpan(0f, Pills.closed), room.previous, told)
                    assertEquals(WITH_PILLS, room.next!!.right, SLACK, told)
                    assertTrue(panel.left >= Pills.closed + Pills.gap - SLACK, told)
                    assertTrue(panel.right <= room.next!!.left - Pills.gap + SLACK, told)
                }
            }
        }
    }

    @Test
    fun theLastPostStaysWholeWhileTheNameOfTheNextFriendOpensBesideIt() = listOf(1, 2, 3, 5, 12).forEach { count ->
        listOf(Sizes.wide, filmIn(WITH_PILLS, count)).forEach { film ->
            val rows = (0..20).map { step ->
                val room = between(film, named = step / 20f)
                room to row(count - 1f, count, film, room).last()
            }
            rows.forEach { (room, last) ->
                val panel = room.side - SLACK..room.width - room.after + SLACK
                assertTrue(last.left in panel && last.right in panel, "$count posts, film $film: $last is cut by $panel")
            }
            rows.zipWithNext { (_, from), (_, to) -> assertTrue(from.left - to.left in 0f..5f, "$count posts: the last one jumped from $from to $to") }
            assertTrue(rows.last().first.next!!.run { right - left } >= Pills.readable, "a name does not fit beside $count posts, film $film")
        }
    }

    @Test
    fun theNextFriendIsAnAvatarUntilTheNameOpens() = assertEquals(Pills.closed, between().next!!.run { right - left }, SLACK)

    @Test
    fun aPillWithNoRoomForANameStaysAnAvatar() {
        val room = between(FILM, width = 280f, named = 1f)
        assertEquals(Pills.closed, room.next!!.run { right - left }, SLACK)
    }

    @Test
    fun noPreviewJumpsBetweenTheFriendsWhileThePageMoves() = listOf(1, 2, 3, 5, 12).forEach { count ->
        listOf(0f, 0.5f, 1f).forEach { named ->
            val room = between(named = named)
            (0..(count - 1) * 100).map { row(it / 100f, count, room = room).first().left }.zipWithNext { from, to ->
                assertTrue(abs(to - from) < 4f, "the row of $count jumped from $from to $to")
            }
        }
    }

    @Test
    fun aRowThatOutgrowsThePanelAsItsLastFilmOpensDoesNotJump() {
        val room = between(FILM, named = 0.5f)
        val lefts = (0..1000).map { step -> row(2f + step / 1000f, count = 4, FILM, room).first().left }
        lefts.zipWithNext { from, to -> assertTrue(abs(to - from) < 1f, "the row jumped from $from to $to") }
    }

    @Test
    fun aScrubToTheEndOfTheRowLeavesThePillInSight() {
        val count = 20
        val room = between()
        var scrub = RowScrub.on(row(5f, count, room = room), finger = 200f, room, Sizes).to(WITH_PILLS - 1f)
        repeat(600) { scrub = scrub.ran(1f / 60, count) }
        val cells = scrub.row(count)
        assertEquals(WITH_PILLS, cells.last().right + PAD + Pills.gap + Pills.closed, SLACK)
        scrub = scrub.to(1f)
        repeat(600) { scrub = scrub.ran(1f / 60, count) }
        assertEquals(Pills.closed + Pills.gap + PAD, scrub.left, SLACK)
    }

    private fun RowScrub.row(count: Int, film: Float = Sizes.wide) = laidCells(sharesAt(position, count), Sizes, { film }, ::startOf)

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
                assertTrue(x.toFloat() in open.left - Sizes.gap / 2..open.right + Sizes.gap / 2, "post ${open.at} is open at ${open.left}, the finger is at $x")
            }
        }
    }

    @Test
    fun aGrabKeepsThePreviewItLandsOnUnderTheFinger() {
        val before = row(0f, count = 6, film = 196f)
        before.drop(1).filter { it.centre < ROOM }.forEach { touched ->
            val scrub = RowScrub.on(before, touched.centre, Bare, Sizes)
            assertEquals(touched.at.toFloat(), scrub.position, SLACK)
            listOf(196f, 130f, Sizes.wide).forEach { film ->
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
