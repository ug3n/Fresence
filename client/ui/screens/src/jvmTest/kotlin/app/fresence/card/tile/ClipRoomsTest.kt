package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CARD_RESIZE_MS
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.MediaId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.UI_WAIT_MS
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.model.MediaTarget
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.room.CountingPlatform
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.RoomPosts
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.status.StatusState
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.rememberRunner
import fresence.content.v1.Layout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class ClipRoomsTest : MainClockTest() {
    private val now = Instant.parse("2026-10-06T12:00:00Z")

    private inner class Room {
        val clock = DemoClock(now)
        val base = sampleModel(now)
        val first = base.rooms.first()
        val poster = first.members.first { member ->
            base.cards[first.id]?.get(member.account)?.elements?.values?.any { byId -> byId.values.any { it.clip != null } } == true
        }
        val original = base.cards.getValue(first.id).getValue(poster.account)
        val clip = original.elements.values.flatMap { it.values }.first { it.clip != null }.clip!!
        val tile = (original.card.layout!!.row + original.card.layout!!.detail).first { it.photos != null }.let {
            it.copy(place = it.place!!.copy(col = 0, row = 0, rows = GridKind.ROW.rows))
        }
        val card = original.copy(
            card = original.card.copy(layout = Layout(row = listOf(tile))),
            elements = original.elements.mapValues { (_, byId) -> byId.filterValues { it.clip?.media_id == clip.media_id } },
        )
        val model = base.copy(
            rooms = listOf(first.copy(members = listOf(poster))),
            cards = mapOf(first.id to mapOf(poster.account to card)),
        )
        val agent = SampleAgent(clock, model)
        val target = MediaTarget(first.id, poster.account, MediaId(clip.media_id))
        lateinit var home: RoomsState
    }

    private fun ComposeUiTest.show(
        room: Room,
        cards: CardAmbient? = null,
        fullscreenHost: Boolean = false,
        onHostAmbient: (CardAmbient?) -> Unit = {},
        probe: @Composable () -> Unit = {},
    ) {
        setContent {
            MaterialTheme {
                val actions = rememberCoroutineScope()
                val runner = rememberRunner(actions)
                room.home = remember { closing(RoomsState(room.agent, room.clock, awaitedJoin = AwaitedJoin())) }
                val zone = LocalZone.current
                val status = remember { closing(StatusState(room.agent, room.clock, zone)) }
                TileTime(now, LocalRunner provides runner, LocalTileMotion provides false) {
                    CompositionLocalProvider(*LocalCardAmbient providesWithMedia cards) {
                        val rooms = @Composable {
                            RoomsScreen(room.home, CountingPlatform(), {}, {}, status, {}, {}, postLayer = RoomPosts { probe() })
                        }
                        Box(Modifier.fillMaxSize()) {
                            if (fullscreenHost) {
                                MediaScreenLayout {
                                    onHostAmbient(LocalCardAmbient.current)
                                    rooms()
                                }
                            } else {
                                rooms()
                            }
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)
        waitForIdle()
    }

    @Test
    fun theFullScreenRootAndTheRoomUseTheSameDefaultAmbient() = runSkikoOnMainClock(PhoneWindow) {
        var host: CardAmbient? = null
        var rooms: CardAmbient? = null
        show(Room(), fullscreenHost = true, onHostAmbient = { host = it }) { rooms = LocalCardAmbient.current }
        assertNotNull(host)
        assertSame(host, rooms)
    }

    @Test
    fun mutingTheFullScreenViewerInTheRealRoomMutesItsPlayer() = runSkikoOnMainClock(PhoneWindow) {
        val room = Room()
        val decoder = FakeClipDecoder(soundIn = { true }, playhead = 2.seconds, length = 20.seconds)
        val cards = CardAmbient(decoder)
        var provided: CardAmbient? = null
        show(room, cards, fullscreenHost = true) { provided = cardAmbient() }
        assertSame(cards, provided)
        waitUntil(timeoutMillis = UI_WAIT_MS) { room.home.media.file(room.target.media.bytes.hex()) != null }
        runOnIdle { room.home.watch(room.target) {} }
        mainClock.advanceTimeBy(1000)
        waitUntil(timeoutMillis = UI_WAIT_MS) { decoder.starts.isNotEmpty() }
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)
        val file = room.home.media.file(room.target.media.bytes.hex())!!
        onRoot().performKeyInput { pressKey(Key.M) }
        waitForIdle()
        assertEquals(true, decoder.mutes.getValue(file).value)
        onRoot().performKeyInput { pressKey(Key.M) }
        waitForIdle()
        assertEquals(false, decoder.mutes.getValue(file).value)
    }
}
