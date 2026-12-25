package app.fresence.client.delivery

import app.fresence.model.tiles.tileBodyFits
import app.fresence.model.tiles.waitingTouches
import fresence.content.v1.Content
import fresence.content.v1.TileSnapshot
import fresence.content.v1.TileTouch
import fresence.content.v1.TileTouches
import fresence.content.v1.TileView
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private class Stage {
    val room = SimRoom()
    val maya = room.device(MAYA, "maya-phone")
    val desk = room.device(MAYA, "maya-desk")
    val sasha = room.device(SASHA, "sasha-phone")
    val laptop = room.device(SASHA, "sasha-laptop")
    val den = room.device(DEN, "den-phone")
    val all = listOf(maya, desk, sasha, laptop, den)

    init {
        maya.publish()
        maya.send()
        meet()
    }

    fun meet() {
        room.pass()
        all.forEach { it.send(readBack = false) }
        all.forEach { it.read() }
    }

    fun SimDevice.feeds(value: String) {
        room.pass()
        assertTrue(touch("feed", value))
    }

    suspend fun fed(): List<String> {
        val views = all.map { it.shown() }
        views.forEach { assertEquals(views.first(), it) }
        return views.first().fed()
    }
}

private fun stage(block: suspend Stage.() -> Unit) = runTest { Stage().block() }

class TileTouchesTest {
    @Test
    fun aTouchCountsAtOnceForItsAuthorAndForTheOwnerWhenItWakes() = stage {
        sasha.feeds("s1")
        assertEquals(listOf("s1"), sasha.shown().fed())
        sasha.send()
        sasha.feeds("s2")
        sasha.send()
        den.read()
        den.feeds("d1")
        den.send()
        sasha.read()

        assertEquals(listOf("s1", "s2", "d1"), sasha.shown().fed())
        assertEquals(listOf("s1", "s2", "d1"), den.shown().fed())
        maya.read()
        assertEquals(listOf("s1", "s2", "d1"), maya.shown().fed())
    }

    @Test
    fun twoTouchesAtTheSameMomentEndTheSameEverywhere() = stage {
        sasha.touch("claim", "sasha")
        den.touch("claim", "den")
        assertEquals("sasha", sasha.shown().cell())
        assertEquals("den", den.shown().cell())

        meet()

        assertEquals(1, all.map { it.shown().cell() }.distinct().size)
    }

    @Test
    fun aDeviceThatSleptThroughRewrittenTouchesShowsWhatTheOthersShow() = stage {
        sasha.touch("claim", "sasha")
        sasha.send()
        den.read()
        den.feeds("d1")
        den.touch("claim", "den")
        den.send()
        sasha.read()
        sasha.feeds("s2")
        sasha.send()
        den.read()

        maya.read()

        assertEquals(den.shown(), maya.shown())
        assertEquals("sasha", maya.shown().cell())
        assertEquals(listOf("d1", "s2"), maya.shown().fed())
    }

    @Test
    fun twoDevicesOfOneFriendAddUp() = stage {
        sasha.feeds("s1")
        sasha.feeds("s2")
        sasha.send(readBack = false)
        laptop.feeds("s3")
        laptop.send()

        meet()

        assertEquals(listOf("s1", "s2", "s3"), fed())
    }

    @Test
    fun aMemberSeesNoTouchItHasNotBeenSent() = stage {
        den.feeds("d1")

        assertEquals(emptyList(), maya.shown().fed())
        den.send()
        maya.read()
        assertEquals(listOf("d1"), maya.shown().fed())
    }

    @Test
    fun aFriendWhoComesBackFeedsAgainWhileAnOldTouchWasStillWaiting() = stage {
        den.feeds("d1")
        den.send()
        val back = room.device(DEN, "den-phone")
        back.joinNow()
        maya.publish()
        maya.send()
        back.read()
        maya.fold()
        maya.send()

        back.feeds("d2")
        back.send()
        maya.read()

        assertEquals(listOf("d1", "d2"), maya.shown().fed())
    }

    @Test
    fun twoDevicesOfTheOwnerCountEveryTouchOnce() = stage {
        sasha.feeds("s1")
        sasha.feeds("s2")
        sasha.feeds("s3")
        meet()
        room.minute()

        maya.fold()
        desk.fold()
        meet()

        assertEquals(listOf("s1", "s2", "s3"), fed())
        assertEquals(emptyList(), waitingTouches(checkNotNull(den.held().snapshot), den.held().touches).run)
    }

    @Test
    fun aDeviceFoldingLateDoesNotUndoANewerState() = stage {
        sasha.feeds("s1")
        meet()
        desk.fold()
        den.feeds("d1")
        meet()
        maya.fold()
        maya.send()
        desk.send()

        meet()

        assertEquals(listOf("s1", "d1"), fed())
    }

    @Test
    fun aResetThrowsAwayATouchMadeWithoutSeeingIt() = stage {
        den.feeds("d0")
        meet()
        maya.reset()
        sasha.feeds("s1")

        maya.send()
        sasha.send()
        meet()

        assertEquals(emptyList(), fed())
        room.minute()
        maya.fold()
        meet()
        assertEquals(emptyList(), fed())
    }

    @Test
    fun aTouchOnTheWayCountsByTheNewVersionWhileItStillOpensTheAct() = stage {
        sasha.feeds("s1")
        maya.publish(rev = 2)
        maya.send()

        meet()

        assertEquals(listOf("s1"), fed())
        assertEquals(emptyList(), maya.shown(standIn(opened = setOf("claim"))).fed())
    }

    @Test
    fun aDeviceDoesNotFoldWithAProgramThatIsNotTheStates() = stage {
        sasha.feeds("s1")
        meet()
        room.minute()
        maya.queue(Content(tile_view = TileView(tile = PET, code = "tile({})", rev = 2)))

        maya.fold()

        assertEquals(0, checkNotNull(maya.held().snapshot).folded.size)
    }

    @Test
    fun aDeviceFoldsAtMostOnceAMinute() = stage {
        val folder = maya.folder()
        suspend fun fold() = folder.fold(app.fresence.model.RoomId(okio.ByteString.EMPTY))
        sasha.feeds("s1")
        meet()
        fold()
        sasha.feeds("s2")
        meet()

        fold()
        assertEquals(listOf("s1"), checkNotNull(maya.held().snapshot).state.orEmpty().fed())

        room.minute()
        fold()
        assertEquals(listOf("s1", "s2"), checkNotNull(maya.held().snapshot).state.orEmpty().fed())
    }

    @Test
    fun theOwnersFreshTapStaysOutOfTheStateAndSoDoesWhatCameAfterIt() = stage {
        sasha.feeds("s1")
        meet()
        maya.touch("claim", "maya")
        maya.send()
        sasha.read()
        room.pass()
        sasha.touch("claim", "sasha")
        sasha.send()

        maya.fold()

        assertEquals(mapOf("fed" to listOf("s1")), checkNotNull(maya.held().snapshot).state)
        assertEquals("maya", maya.shown().cell())
    }

    @Test
    fun undoTakesBackTheOwnersTapAndKeepsTheFriends() = stage {
        maya.feeds("m1")
        maya.send()
        room.pass(2.seconds)
        sasha.read()
        sasha.feeds("s1")
        sasha.send()
        maya.fold()
        maya.send()

        maya.undo(maya.mine().touches.single().n)
        meet()

        assertEquals(listOf("s1"), fed())
    }

    @Test
    fun onlyTheFirstHundredTouchesOfADeviceRunAndTheSameOnesEverywhere() = stage {
        val round = checkNotNull(sasha.held().snapshot).round
        val flood = (1..150).map { TileTouch(n = it.toLong(), at = wire(), round = round, act = "feed", text = "$it") }
        sasha.queue(Content(tile_touches = TileTouches(owner = MAYA.bytes, tile = PET, touches = flood.reversed())))

        meet()

        assertEquals((1..100).map { "$it" }, fed())
        room.minute()
        maya.fold()
        meet()
        assertEquals((1..100).map { "$it" }, fed())
    }

    @Test
    fun anActOfTheOwnerFromAFriendChangesNothing() = stage {
        den.feeds("d1")
        room.pass()
        den.touch("wipe", "now")

        meet()

        assertEquals(listOf("d1"), fed())
    }

    @Test
    fun aDeviceWithAHundredWaitingTouchesTakesNoMoreUntilTheOwnerFolds() = stage {
        repeat(100) { sasha.feeds("$it") }
        assertFalse(sasha.touch("feed", "over"))
        meet()
        room.minute()

        maya.fold()
        meet()

        assertTrue(sasha.touch("feed", "after"))
    }

    @Test
    fun aTouchDatedAheadOfTheServerIsDropped() = stage {
        val round = checkNotNull(sasha.held().snapshot).round
        val late = TileTouch(n = 1, at = wire(1.hours), round = round, act = "feed", text = "2099")
        sasha.queue(Content(tile_touches = TileTouches(owner = MAYA.bytes, tile = PET, touches = listOf(late))))

        meet()

        assertEquals(emptyList(), fed())
    }

    @Test
    fun aBodyOverItsBoundIsNotTaken() {
        val long = "x".repeat(9000)

        assertFalse(tileBodyFits(Content(tile_touches = TileTouches(tile = PET, touches = listOf(TileTouch(act = long))))))
        assertFalse(tileBodyFits(Content(tile_snapshot = TileSnapshot(data_ = mapOf("k" to long)))))
        assertFalse(tileBodyFits(Content(tile_view = TileView(code = "x".repeat(17_000)))))
        assertTrue(tileBodyFits(Content(tile_snapshot = TileSnapshot(state = mapOf("k" to long)))))
    }

    @Test
    fun theStateWithTheHigherRoundAndLogPositionWinsOverALaterOne() = stage {
        fun state(round: Int, upto: Long, mark: String) =
            Content(tile_snapshot = TileSnapshot(tile = PET, rev = 1, round = round, upto = upto, state = mapOf("cell" to mark)))
        val round = checkNotNull(den.held().snapshot).round

        maya.queue(state(round + 1, 5, "newer round"))
        maya.send()
        desk.queue(state(round, 50, "older round"))
        desk.send()
        den.read()
        assertEquals("newer round", den.shown().cell())

        maya.queue(state(round + 1, 9, "further"))
        maya.send()
        desk.queue(state(round + 1, 7, "behind"))
        desk.send()
        den.read()
        assertEquals("further", den.shown().cell())

        desk.queue(state(round + 1, 9, "same, later"))
        desk.send()
        den.read()
        assertEquals("same, later", den.shown().cell())
        assertNotEquals("further", den.shown().cell())
    }

    private fun Stage.wire(ahead: kotlin.time.Duration = 0.seconds) = (room.now + ahead).let { com.squareup.wire.Instant.ofEpochSecond(it.epochSeconds) }
}
