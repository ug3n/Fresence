package app.fresence.media

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class MediaPlayersTest {
    private val file = "a.mp4"

    @Test
    fun aReplayedClipStandsAtItsStartBeforeItsNewRunDraws() {
        val store = MediaStore()
        val player = store.players.share(file, "tile")
        player.shows(ImageBitmap(1, 1), 9.seconds, 9.seconds)
        player.ended = true
        val clip = store.open("a", file)
        clip.on(ClipEvent.PlayerEnded(onLast = true))
        clip.on(ClipEvent.Restarted(Duration.ZERO))
        player.ended = false
        assertEquals(Duration.ZERO, clip.position)
    }

    @Test
    fun aClipOpenedFromAPillGetsItsPlayerWhileItsOwnPlaceSteersTheFile() = runTest {
        val players = MediaPlayers()
        val viewer = PlayerShare(players, file)
        viewer.shared.take(viewer)
        withTimeout(1.seconds) { players.awaitTurn(file, viewer) }
    }

    @Test
    fun ofTwoPlacesSteeringAFileWithNoEngineTheFirstOneGetsItsTurn() = runTest {
        val players = MediaPlayers()
        val first = PlayerShare(players, file)
        val second = PlayerShare(players, file)
        first.shared.take(first)
        second.shared.take(second)
        withTimeout(1.seconds) { players.awaitTurn(file, first) }
    }

    @Test
    fun aSteeringPlaceWaitsForAnotherPlaceToHandTheFileBack() = runTest {
        val players = MediaPlayers()
        val leaving = PlayerShare(players, file)
        val arriving = PlayerShare(players, file)
        leaving.shared.take(leaving)
        arriving.shared.take(arriving)
        val lent = async { players.awaitTurn(file, arriving) }
        runCurrent()
        assertFalse(lent.isCompleted)
        leaving.onForgotten()
        Snapshot.sendApplyNotifications()
        withTimeout(1.seconds) { lent.await() }
    }

    @Test
    fun aSecondViewerOfAFileDoesNotPushTheFirstOffItsLentLoop() {
        val players = MediaPlayers()
        val lent = Any()
        players.share(file, "tile").take(lent)
        val second = PlayerShare(players, file)
        second.shared.take(second)
        assertSame(lent, players[file]!!.taker)
        second.onForgotten()
        assertSame(lent, players[file]!!.taker)
        players.leave(file, lent)
        assertNull(players[file]!!.taker)
    }

    @Test
    fun aWaitingTakerGetsTheFileWhenTheFirstLeaves() {
        val players = MediaPlayers()
        players.share(file, "tile")
        val loud = PlayerShare(players, file)
        val viewer = PlayerShare(players, file)
        loud.shared.take(loud)
        viewer.shared.take(viewer)
        loud.onForgotten()
        assertSame(viewer, players[file]!!.taker)
        viewer.onForgotten()
        assertNull(players[file]!!.taker)
    }

    @Test
    fun aClipOpenedFromAPillIsNotBlackWhenItsPagerStillJoinsAfterThePlayer() {
        val players = MediaPlayers()
        val lent = Any()
        val viewer = PlayerShare(players, file)
        viewer.shared.take(lent)
        viewer.shared.take(viewer)
        val pagerStill = PlayerShare(players, file)
        assertSame(viewer, players[file]!!.shownBy)
        viewer.onForgotten()
        assertSame(pagerStill, players[file]!!.shownBy)
    }

    @Test
    fun aFileNobodySteersIsShownByThePlaceThatJoinedLast() {
        val players = MediaPlayers()
        val tile = PlayerShare(players, file)
        tile.shared.take(Any())
        val opened = PlayerShare(players, file)
        assertSame(opened, players[file]!!.shownBy)
        opened.onForgotten()
        assertSame(tile, players[file]!!.shownBy)
    }

    @Test
    fun aPlaceThatStopsSteeringKeepsTheFileHeld() {
        val players = MediaPlayers()
        val tile = PlayerShare(players, file)
        tile.shared.take(tile)
        tile.shared.untake(tile)
        assertNull(players[file]!!.taker)
        assertTrue(players[file]!!.held)
        tile.onForgotten()
        assertFalse(players[file]?.held == true)
    }

    @Test
    fun aPillKeepsTheClipsLastFrameAfterItsPlayerCloses() {
        val players = MediaPlayers()
        val landed = ImageBitmap(2, 1)
        val viewer = PlayerShare(players, file)
        viewer.shared.shows(landed, 2.seconds)
        viewer.onForgotten()
        players.drop(file)
        assertNull(players[file])
        assertSame(landed, players.frame(file))
    }

    @Test
    fun aNewPlayerStartsWhereTheKeptFrameIsUnlessTheRunEndedOrWasRewound() {
        val players = MediaPlayers()
        fun closedAt(ended: Boolean) {
            players.of(file).shows(ImageBitmap(2, 1), 2.seconds)
            players.of(file).ended = ended
            players.drop(file)
        }
        closedAt(ended = false)
        assertEquals(2.seconds, players.of(file).at)
        players.rewindEnded(file)
        assertEquals(Duration.ZERO, players.of(file).at)
        players.drop(file)
        closedAt(ended = true)
        assertNotNull(players.frame(file))
        assertEquals(Duration.ZERO, players.of(file).at)
        assertNull(players.frame(file))
    }

    @Test
    fun theStillOfAClosedPlayerIsNotABufferItsEngineTookBack() {
        val players = MediaPlayers()
        val lent = ImageBitmap(2, 1)
        val own = ImageBitmap(2, 1)
        val shared = players.of(file)
        shared.engine = FileEngine { shared.shows(own, shared.at) }
        shared.shows(lent, 2.seconds)
        players.drop(file)
        assertSame(own, players.frame(file))
        assertEquals(2.seconds, players.of(file).at)
    }

    @Test
    fun aReplayedClipDoesNotShowItsOldKeptFrameAfterRewind() {
        val players = MediaPlayers()
        players.of(file).shows(ImageBitmap(2, 1), 2.seconds)
        players.drop(file)
        players.of(file)
        players.rewindEnded(file)
        assertNull(players.frame(file))
    }

    @Test
    fun aKeptFrameNeverCoversANewerLiveFrameOfTheSameFile() {
        val players = MediaPlayers()
        players.of(file).shows(ImageBitmap(2, 1), 2.seconds)
        players.drop(file)
        val newer = ImageBitmap(3, 1)
        players.of(file).shows(newer, 1.seconds)
        assertSame(newer, players.frame(file))
        players.drop(file)
        assertSame(newer, players.frame(file))
    }

    @Test
    fun aClosedPlayersFrameOfASidewaysClipIsStillDrawnUpright() {
        val players = MediaPlayers()
        players.of(file).apply {
            rotation = 90
            shows(ImageBitmap(2, 1), 1.seconds)
        }
        players.drop(file)
        assertEquals(90, FileFrame(players, file).rotation)
    }

    @Test
    fun aVideoSizeOfASidewaysClipMapsBackToItsCodedSize() {
        assertEquals(IntSize(1280, 720), codedSize(720, 1280, 90))
        assertEquals(IntSize(1280, 720), codedSize(720, 1280, 270))
        assertEquals(IntSize(1280, 720), codedSize(1280, 720, 180))
        assertEquals(IntSize(1280, 720), codedSize(1280, 720, 0))
    }

    @Test
    fun aPillKeepsTheClipsLastFrameAfterItsIdlePlayerIsEvicted() {
        val players = MediaPlayers()
        val landed = ImageBitmap(2, 1)
        players.of(file).apply {
            onIdle = { players.keepIdle(file, 0) }
            shows(landed, 1.seconds)
        }
        val tile = PlayerShare(players, file)
        tile.onForgotten()
        assertNull(players[file])
        assertSame(landed, players.frame(file))
    }
}
