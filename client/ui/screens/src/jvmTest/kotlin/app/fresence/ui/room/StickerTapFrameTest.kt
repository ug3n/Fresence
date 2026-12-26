package app.fresence.ui.room

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.status.StatusState
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalZone
import app.fresence.uikit.rememberMinute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(InternalComposeTracingApi::class)
private class Frames : CompositionTracer {
    val frames = mutableListOf(mutableMapOf<String, Int>())
    override fun isTraceInProgress() = true
    override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
        if (!info.startsWith("app.fresence.")) return
        frames.last().merge(info.substringBefore(" (").removePrefix("app.fresence.ui."), 1, Int::plus)
    }

    override fun traceEventEnd() {}
}

@OptIn(ExperimentalTestApi::class, InternalComposeTracingApi::class)
class StickerTapFrameTest : MainClockTest() {
    @Test
    fun theTapRecomposesTheViewerAloneAndTheRoomsOnceWhenTheRowHandsOver() = runOnMainClock {
        mainClock.autoAdvance = false
        val clock = DemoClock()
        val agent = SampleAgent(clock, sampleModel(clock.now()))
        val source = object : Agent by agent {}
        lateinit var rooms: RoomsState
        setContent {
            val scope = rememberCoroutineScope()
            MaterialTheme {
                WithRunner {
                    rooms = remember { closing(RoomsState(source, clock, awaitedJoin = AwaitedJoin())).also { it.select(Sample.friends) } }
                    val zone = LocalZone.current
                    val status = remember { closing(StatusState(source, clock, zone)) }
                    val time = remember { mutableStateOf(clock.now()) }
                    TileTime(time, LocalMinute provides rememberMinute(time)) {
                        Box(Modifier.size(360.dp, 760.dp)) {
                            RoomsScreen(rooms, CountingPlatform(), onSettings = {}, onRoomPage = {}, status = status, onEditCard = {}, onUpdate = {})
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(2000)
        val runs = Frames()
        Composer.setTracer(runs)
        try {
            repeat(8) {
                if (it == 0) rooms.openStickers(Sample.friends, Sample.theo, 2, Rect(16f, 120f, 344f, 420f), Rect(236f, 384f, 332f, 448f))
                mainClock.advanceTimeBy(16)
                runs.frames += mutableMapOf()
            }
        } finally {
            Composer.setTracer(null)
        }
        fun ran(name: String, frame: Int) = runs.frames[frame][name] ?: 0
        val pages = "rooms.SwitchedRoomPage.<anonymous>"
        val notesFrame = runs.frames.indexOfFirst { "room.sticker.StickerNote" in it }
        assertTrue(notesFrame in 1..3, "the notes did not mount in the first frames: $notesFrame")
        for (frame in 0..notesFrame) {
            assertEquals(0, ran("rooms.RoomsScreen", frame), "the whole home recomposed in frame $frame: ${runs.frames[frame]}")
            assertEquals(0, ran(pages, frame), "the room pages recomposed in frame $frame: ${runs.frames[frame]}")
            assertEquals(0, ran("rooms.PersonCard", frame), "a card recomposed in frame $frame before the viewer drew its notes: ${runs.frames[frame]}")
        }
        assertEquals(0, runs.frames.indices.sumOf { ran("rooms.RoomsScreen", it) }, "the home recomposed while the viewer opened")
        assertEquals(1, runs.frames.indices.sumOf { ran(pages, it) }, "only the open room hands its row over")
        assertEquals(1, runs.frames.indices.sumOf { ran("rooms.PersonCard", it) }, "only the owner's card hands its row over")
    }
}
